#!/usr/bin/env bash
# Restores the agent CLI sign-ins that cannot live in this repository.
#
# AGENTS.md: credentials are supplied at runtime and must never be committed. The vault
# writes them into $HOME/.vault/<entry>/<field> (mode 0600) and this script rebuilds the
# tool's own profile from that file. Nothing here prints, logs or echoes a token value;
# only paths, byte counts and status lines are reported.
#
# Covered:
#   agy (Antigravity CLI) rebuilds ~/.gemini/antigravity-cli/antigravity-oauth-token from
#   the refresh token held in the vault entry "Antigravity CLI refresh token (agy)".
#   An agent with vault access produces that file with:
#     tools vault write-file --name "Antigravity CLI refresh token (agy)" --key password
#
# Not covered, because no stored secret is involved:
#   opencode runs on its built-in provider and keeps no credential on disk.
#
# Usage:
#   scripts/restore-agent-credentials.sh              restore what is missing
#   scripts/restore-agent-credentials.sh --force      replace an existing agy profile
#   scripts/restore-agent-credentials.sh --verify     also ask agy for a one-line reply
#   scripts/restore-agent-credentials.sh --self-test  exercise the writer in a temp HOME
set -euo pipefail

agy_target() {
  printf '%s/.gemini/antigravity-cli/antigravity-oauth-token' "$1"
}

find_agy_source() {
  local home="$1" candidate
  if [[ -n "${AGY_REFRESH_TOKEN_FILE:-}" ]]; then
    [[ -f "$AGY_REFRESH_TOKEN_FILE" ]] || return 1
    printf '%s' "$AGY_REFRESH_TOKEN_FILE"
    return 0
  fi
  for candidate in "$home"/.vault/antigravity-cli-refresh-token-*/password; do
    if [[ -f "$candidate" ]]; then
      printf '%s' "$candidate"
      return 0
    fi
  done
  return 1
}

restore_agy() {
  local home="$1" force="$2"
  local target source token size

  target="$(agy_target "$home")"
  if ! source="$(find_agy_source "$home")"; then
    printf 'agy: no refresh token in the vault, skipped\n'
    return 0
  fi

  token="$(tr -d '\r\n' < "$source")"
  if [[ ${#token} -lt 20 ]]; then
    printf 'agy: refresh token file is empty or too short, refused\n' >&2
    return 1
  fi
  if [[ ! "$token" =~ ^[A-Za-z0-9._~+/=-]+$ ]]; then
    printf 'agy: refresh token contains unexpected characters, refused\n' >&2
    return 1
  fi

  if [[ -f "$target" && "$force" != "1" ]]; then
    printf 'agy: profile already present, left untouched (use --force to replace)\n'
    return 0
  fi

  mkdir -p "$(dirname "$target")"
  if [[ -f "$target" ]]; then
    cp -p "$target" "$target.bak"
    chmod 600 "$target.bak"
  fi

  if [[ -n "${AGY_ID_TOKEN_EMAIL:-}" ]]; then
    printf '{"token":{"access_token":"","token_type":"Bearer","refresh_token":"%s","expiry":"2000-01-01T00:00:00Z","expires_in":0},"auth_method":"consumer","id_token_email":"%s"}\n' \
      "$token" "$AGY_ID_TOKEN_EMAIL" > "$target"
  else
    printf '{"token":{"access_token":"","token_type":"Bearer","refresh_token":"%s","expiry":"2000-01-01T00:00:00Z","expires_in":0},"auth_method":"consumer"}\n' \
      "$token" > "$target"
  fi
  chmod 600 "$target"

  size="$(wc -c < "$target" | tr -d ' ')"
  printf 'agy: oauth profile restored (%s bytes, source %s)\n' "$size" "$(basename "$(dirname "$source")")"
}

verify_agy() {
  local out
  if ! command -v agy >/dev/null 2>&1; then
    printf 'agy: not on PATH, cannot verify\n' >&2
    return 1
  fi
  out="$(timeout 180 agy -p 'Reply with the single word OK' 2>&1 | tail -c 400 || true)"
  if printf '%s' "$out" | grep -qi 'ok'; then
    printf 'agy: sign-in verified\n'
    return 0
  fi
  printf 'agy: sign-in not verified, last output: %s\n' \
    "$(printf '%s' "$out" | tr '\n' ' ' | cut -c1-200)" >&2
  return 1
}

self_test() {
  local tmp home src target out status
  tmp="$(mktemp -d)"
  home="$tmp/home"
  mkdir -p "$home/.vault/antigravity-cli-refresh-token-selftest-000000"
  src="$home/.vault/antigravity-cli-refresh-token-selftest-000000/password"
  printf 'self-test-refresh-token-1234567890\n' > "$src"
  target="$(agy_target "$home")"

  out="$(AGY_REFRESH_TOKEN_FILE= restore_agy "$home" 0)"
  if [[ ! -f "$target" ]]; then
    printf 'self-test: target profile was not written\n' >&2; rm -rf "$tmp"; return 1
  fi
  if [[ "$(stat -c %a "$target")" != "600" ]]; then
    printf 'self-test: profile mode is not 600\n' >&2; rm -rf "$tmp"; return 1
  fi
  if ! grep -q '"refresh_token":"self-test-refresh-token-1234567890"' "$target"; then
    printf 'self-test: refresh token missing from the profile\n' >&2; rm -rf "$tmp"; return 1
  fi
  if printf '%s' "$out" | grep -q 'self-test-refresh-token'; then
    printf 'self-test: the token value leaked into the status output\n' >&2; rm -rf "$tmp"; return 1
  fi

  # A second run must leave the profile alone unless --force is passed.
  printf 'second-token-value-0987654321\n' > "$src"
  out="$(AGY_REFRESH_TOKEN_FILE= restore_agy "$home" 0)"
  if ! grep -q '"refresh_token":"self-test-refresh-token-1234567890"' "$target"; then
    printf 'self-test: an existing profile was replaced without --force\n' >&2; rm -rf "$tmp"; return 1
  fi
  out="$(AGY_REFRESH_TOKEN_FILE= restore_agy "$home" 1)"
  if ! grep -q '"refresh_token":"second-token-value-0987654321"' "$target"; then
    printf 'self-test: --force did not replace the profile\n' >&2; rm -rf "$tmp"; return 1
  fi
  if [[ ! -f "$target.bak" || "$(stat -c %a "$target.bak")" != "600" ]]; then
    printf 'self-test: the previous profile was not kept as a 0600 backup\n' >&2; rm -rf "$tmp"; return 1
  fi

  # A missing vault entry is reported and is not an error, so bootstrap keeps going.
  status=0
  out="$(AGY_REFRESH_TOKEN_FILE= restore_agy "$tmp/empty-home" 0)" || status=$?
  if [[ "$status" -ne 0 ]] || ! printf '%s' "$out" | grep -q 'no refresh token'; then
    printf 'self-test: a missing vault entry was not handled gracefully\n' >&2; rm -rf "$tmp"; return 1
  fi

  rm -rf "$tmp"
  printf 'self-test: ok\n'
}

main() {
  local force=0 verify=0
  for arg in "$@"; do
    case "$arg" in
      --force) force=1 ;;
      --verify) verify=1 ;;
      --self-test) self_test; return $? ;;
      -h|--help) sed -n '2,26p' "${BASH_SOURCE[0]}"; return 0 ;;
      *) printf 'unknown argument: %s\n' "$arg" >&2; return 2 ;;
    esac
  done

  restore_agy "$HOME" "$force"
  if [[ "$verify" == "1" ]]; then
    verify_agy
  fi
}

main "$@"

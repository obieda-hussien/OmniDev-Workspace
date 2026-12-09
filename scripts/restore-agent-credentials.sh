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
#   codex (Codex CLI) rebuilds ~/.codex/auth.json from the vault entry
#   "Codex CLI auth (ChatGPT device sign-in) v2", which holds the profile as one line of JSON.
#     tools vault write-file --name "Codex CLI auth (ChatGPT device sign-in) v2" --key password
#   The entry name is not matched exactly: any entry whose slug starts with codex-cli-auth-
#   is accepted, so a re-vaulted entry under a new name still restores without an edit here.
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
  local dir staging backup_staging
  dir="$(dirname "$target")"

  # Keep the previous profile, created private from the start.
  if [[ -f "$target" ]]; then
    backup_staging="$(mktemp "$dir/.agy-profile-backup.XXXXXX")"
    cat "$target" > "$backup_staging"
    chmod 600 "$backup_staging"
    mv -f "$backup_staging" "$target.bak"
  fi

  # mktemp creates the file 0600, so the refresh token is never readable by another user
  # and never sits on disk at a permissive mode waiting for a chmod. The rename is atomic.
  staging="$(mktemp "$dir/.agy-profile.XXXXXX")"
  chmod 600 "$staging"
  if [[ -n "${AGY_ID_TOKEN_EMAIL:-}" ]]; then
    printf '{"token":{"access_token":"","token_type":"Bearer","refresh_token":"%s","expiry":"2000-01-01T00:00:00Z","expires_in":0},"auth_method":"consumer","id_token_email":"%s"}\n' \
      "$token" "$AGY_ID_TOKEN_EMAIL" > "$staging"
  else
    printf '{"token":{"access_token":"","token_type":"Bearer","refresh_token":"%s","expiry":"2000-01-01T00:00:00Z","expires_in":0},"auth_method":"consumer"}\n' \
      "$token" > "$staging"
  fi
  chmod 600 "$staging"
  mv -f "$staging" "$target"

  size="$(wc -c < "$target" | tr -d ' ')"
  printf 'agy: oauth profile restored (%s bytes, source %s)\n' "$size" "$(basename "$(dirname "$source")")"
}

codex_target() {
  printf '%s/.codex/auth.json' "$1"
}

find_codex_source() {
  local home="$1" candidate
  if [[ -n "${CODEX_AUTH_FILE:-}" ]]; then
    [[ -f "$CODEX_AUTH_FILE" ]] || return 1
    printf '%s' "$CODEX_AUTH_FILE"
    return 0
  fi
  for candidate in "$home"/.vault/codex-cli-auth-*/password; do
    if [[ -f "$candidate" ]]; then
      printf '%s' "$candidate"
      return 0
    fi
  done
  return 1
}

restore_codex() {
  local home="$1" force="$2"
  local target source content dir staging backup_staging size

  target="$(codex_target "$home")"
  if ! source="$(find_codex_source "$home")"; then
    printf 'codex: no auth profile in the vault, skipped\n'
    return 0
  fi

  content="$(tr -d '\r\n' < "$source")"
  if [[ ${#content} -lt 40 ]]; then
    printf 'codex: vault profile is empty or too short, refused\n' >&2
    return 1
  fi
  if ! command -v python3 >/dev/null 2>&1; then
    printf 'codex: python3 is required to validate the profile, skipped\n' >&2
    return 0
  fi
  if ! printf '%s' "$content" | python3 -c 'import json,sys; d=json.load(sys.stdin); assert isinstance(d, dict) and d' 2>/dev/null; then
    printf 'codex: vault profile is not a JSON object, refused\n' >&2
    return 1
  fi

  if [[ -f "$target" && "$force" != "1" ]]; then
    printf 'codex: profile already present, left untouched (use --force to replace)\n'
    return 0
  fi

  dir="$(dirname "$target")"
  mkdir -p "$dir"
  if [[ -f "$target" ]]; then
    backup_staging="$(mktemp "$dir/.codex-auth-backup.XXXXXX")"
    cat "$target" > "$backup_staging"
    chmod 600 "$backup_staging"
    mv -f "$backup_staging" "$target.bak"
  fi

  # Same rule as the agy profile: private from creation, renamed into place atomically.
  staging="$(mktemp "$dir/.codex-auth.XXXXXX")"
  chmod 600 "$staging"
  printf '%s\n' "$content" > "$staging"
  chmod 600 "$staging"
  mv -f "$staging" "$target"

  size="$(wc -c < "$target" | tr -d ' ')"
  printf 'codex: auth profile restored (%s bytes, source %s)\n' "$size" "$(basename "$(dirname "$source")")"
}

# Accept only a standalone OK reply. A substring test would pass on messages such as
# "invalid refresh token", which contain the letters ok.
reply_is_ok() {
  printf '%s' "$1" | grep -qE '(^|[[:space:]])OK([[:space:]]|$)'
}

verify_agy() {
  local out status last
  if ! command -v agy >/dev/null 2>&1; then
    printf 'agy: not on PATH, cannot verify\n' >&2
    return 1
  fi
  status=0
  out="$(timeout 180 agy -p 'Reply with the single word OK' 2>&1)" || status=$?
  last="$(printf '%s' "$out" | tail -n 3 | tr -d '\r' | tr '\n' ' ' | sed 's/ *$//')"
  if [[ "$status" -ne 0 ]]; then
    printf 'agy: sign-in not verified, agy exited %s: %s\n' "$status" "$(printf '%s' "$last" | cut -c1-200)" >&2
    return 1
  fi
  if reply_is_ok "$last"; then
    printf 'agy: sign-in verified\n'
    return 0
  fi
  printf 'agy: sign-in not verified, unexpected reply: %s\n' "$(printf '%s' "$last" | cut -c1-200)" >&2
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

  # No staging or backup file may be left behind in the profile directory.
  if compgen -G "$(dirname "$target")/.agy-profile*" > /dev/null; then
    printf 'self-test: a staging or backup file was left behind\n' >&2; rm -rf "$tmp"; return 1
  fi

  # The verifier must not accept a failure message that merely contains the letters ok.
  if ! reply_is_ok 'OK'; then
    printf 'self-test: a standalone OK reply was not accepted\n' >&2; rm -rf "$tmp"; return 1
  fi
  if reply_is_ok 'Error: invalid refresh token'; then
    printf 'self-test: an error message was accepted as a verified reply\n' >&2; rm -rf "$tmp"; return 1
  fi
  if reply_is_ok 'ok'; then
    printf 'self-test: a lowercase reply was accepted as the expected response\n' >&2; rm -rf "$tmp"; return 1
  fi

  # codex: same guarantees, plus a JSON check on the stored profile.
  local chome csrc ctarget
  chome="$tmp/home-codex"
  mkdir -p "$chome/.vault/codex-cli-auth-selftest-000000"
  csrc="$chome/.vault/codex-cli-auth-selftest-000000/password"
  ctarget="$(codex_target "$chome")"
  printf '{"auth_mode":"chatgpt","tokens":{"access_token":"codex-self-test-access","refresh_token":"codex-self-test-refresh"}}\n' > "$csrc"

  out="$(CODEX_AUTH_FILE= restore_codex "$chome" 0)"
  [[ -f "$ctarget" ]] || { printf 'self-test: codex profile was not written\n' >&2; rm -rf "$tmp"; return 1; }
  [[ "$(stat -c %a "$ctarget")" == "600" ]] || { printf 'self-test: codex profile mode is not 600\n' >&2; rm -rf "$tmp"; return 1; }
  python3 - "$ctarget" <<'PYCHK' || { printf 'self-test: codex profile is not valid JSON\n' >&2; rm -rf "$tmp"; return 1; }
import json, sys
d = json.load(open(sys.argv[1]))
assert d["tokens"]["refresh_token"] == "codex-self-test-refresh", d
PYCHK
  printf '%s' "$out" | grep -q 'codex-self-test' && { printf 'self-test: the codex value leaked into the output\n' >&2; rm -rf "$tmp"; return 1; }
  printf '{"auth_mode":"chatgpt","tokens":{"refresh_token":"codex-second-value"}}\n' > "$csrc"
  out="$(CODEX_AUTH_FILE= restore_codex "$chome" 0)"
  grep -q 'codex-self-test-refresh' "$ctarget" || { printf 'self-test: an existing codex profile was replaced without --force\n' >&2; rm -rf "$tmp"; return 1; }
  printf 'not-json-at-all-but-long-enough-to-pass-the-length-check-xxxxxxxxxx\n' > "$csrc"
  status=0
  CODEX_AUTH_FILE= restore_codex "$chome" 1 > /dev/null 2>&1 || status=$?
  [[ "$status" -ne 0 ]] || { printf 'self-test: an invalid codex profile was accepted\n' >&2; rm -rf "$tmp"; return 1; }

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
  restore_codex "$HOME" "$force"
  if [[ "$verify" == "1" ]]; then
    verify_agy
  fi
}

main "$@"

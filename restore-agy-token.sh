#!/usr/bin/env bash
# Rebuilds the agy OAuth profile from the vault refresh token (written by `tools vault write-file`).
# Usage: restore-agy-token.sh /home/sandbox/.vault/<entry>/password
set -euo pipefail
python3 - "$1" <<'PY'
import json,os,sys
rt=open(sys.argv[1]).read().strip()
p=os.path.expanduser('~/.gemini/antigravity-cli/antigravity-oauth-token')
os.makedirs(os.path.dirname(p),exist_ok=True)
json.dump({"token":{"access_token":"","token_type":"Bearer","refresh_token":rt,"expiry":"2000-01-01T00:00:00Z","expires_in":0},"auth_method":"consumer","id_token_email":"bodybody15151@gmail.com"},open(p,'w'))
os.chmod(p,0o600)
PY

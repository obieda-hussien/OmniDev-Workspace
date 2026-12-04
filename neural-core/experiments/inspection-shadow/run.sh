#!/usr/bin/env bash
# Explicit offline synthetic-suite opt-in; never invoked by the app.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(git -C "$here" rev-parse --show-toplevel)"
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s "$here" -p test_quotes.py
PYTHONDONTWRITEBYTECODE=1 OPENBLAS_NUM_THREADS=1 python3 "$here/evaluate.py" "$repo" "$@"

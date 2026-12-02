#!/usr/bin/env bash
# Regenerate everything under docs/schema/ in dependency order.
# Needs Python 3.9+ and Docker with the compose plugin.  Writes nothing outside docs/schema/.
set -euo pipefail
cd "$(dirname "$0")"
python3 scripts/scan_as_is.py >/dev/null
python3 scripts/scan_ambiguity.py >/dev/null
python3 scripts/check_mapping.py
validation/validate.sh
python3 scripts/render_readme.py

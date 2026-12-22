#!/usr/bin/env bash
# Runs every repository gate (docs/PROMPT.md 19.3). Used locally before marking a PR ready, and by CI.
# Usage: scripts/gates/run_all.sh [git range for commit messages, e.g. origin/main..HEAD]
set -uo pipefail
cd "$(dirname "$0")"
status=0
python3 name_gate.py ${1:+--commits "$1"} || status=1
python3 palette_gate.py || status=1
python3 strings_gate.py || status=1
python3 no_ai_gate.py || status=1
python3 privacy_gate.py || status=1
# The merged-manifest check (D-141) runs here when a local debug build has made the merged manifest; CI's gates job has
# no build, so there it is skipped (a CI step for it waits for the owner, D-148).
MERGED=../../androidApp/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml
if [ -f "$MERGED" ]; then
  python3 manifest_gate.py --merged-manifest "$MERGED" || status=1
else
  python3 manifest_gate.py || status=1
  echo "Manifest gate: merged-manifest check skipped (no local debug build; run assembleDebug first)"
fi
python3 ci_gate.py || status=1
python3 demo_gate.py || status=1
python3 child_safety_gate.py || status=1
python3 -m unittest -q test_child_safety_gate 2>&1 | tail -n 1 || status=1
python3 osv_gate.py || status=1
python3 -m unittest -q test_osv_gate 2>&1 | tail -n 1 || status=1
exit $status

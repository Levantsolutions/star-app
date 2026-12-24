#!/usr/bin/env bash
# Runs every repository gate (docs/PROMPT.md 19.3). Used locally before marking a PR ready, and by CI.
# Usage: scripts/gates/run_all.sh [git range for commit messages; origin/main..HEAD when none is given (D-270)]
set -uo pipefail
cd "$(dirname "$0")"
status=0
range=${1-origin/main..HEAD}  # an explicit "" (CI on main, the fonts job) checks no commit messages, and says so
python3 name_gate.py ${range:+--commits "$range"} || status=1
[ -n "$range" ] || echo "Name gate: commit messages not checked (an empty range was given)"
python3 palette_gate.py || status=1
python3 -m unittest -q test_palette_gate 2>&1 | tail -n 1 || status=1
python3 strings_gate.py || status=1
python3 -m unittest -q test_strings_gate 2>&1 | tail -n 1 || status=1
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
osv_out=$(python3 osv_gate.py 2>&1) || status=1
echo "$osv_out"
python3 -m unittest -q test_osv_gate 2>&1 | tail -n 1 || status=1
# The gates' reading gaps, closed (D-243): each fix's planted violations and negative controls.
python3 -m unittest -q test_gate_readings 2>&1 | tail -n 1 || status=1
# The summary says plainly when the vulnerability check did not run, so a skipped check is never read as a pass.
if grep -q "SKIPPED" <<<"$osv_out"; then
  echo "Summary: OSV known-vulnerability check SKIPPED; this is not a full check. Before a release or test build run"
  echo "         OSV_STRICT=1 scripts/gates/run_all.sh with OSV-Scanner installed (docs/RUNBOOK.md, D-149)."
fi
if [ $status -eq 0 ]; then echo "Summary: all gates passed"; else echo "Summary: a gate FAILED"; fi
exit $status

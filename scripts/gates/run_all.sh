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
python3 manifest_gate.py || status=1
python3 ci_gate.py || status=1
python3 demo_gate.py || status=1
python3 child_safety_gate.py || status=1
python3 -m unittest -q test_child_safety_gate 2>&1 | tail -n 1 || status=1
exit $status

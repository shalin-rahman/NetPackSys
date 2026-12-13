#!/usr/bin/env bash
# Flips a task's Status in both places the specs/README.md protocol requires it:
# the task's own spec file header, and its row in the README's Task index table.
#
# Usage: tools/spec-status.sh T06 DONE
#   (run from the repo root, or anywhere -- paths are resolved relative to this script)
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "usage: tools/spec-status.sh <TASK_ID> <NEW_STATUS>" >&2
  echo "example: tools/spec-status.sh T06 DONE" >&2
  exit 1
fi

TASK_ID="$1"
NEW_STATUS="$2"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SPECS_DIR="$SCRIPT_DIR/../specs"

SPEC_FILE=$(find "$SPECS_DIR" -maxdepth 1 -iname "${TASK_ID}-*.md" | head -1)
if [[ -z "$SPEC_FILE" ]]; then
  echo "error: no spec file found for $TASK_ID under $SPECS_DIR" >&2
  exit 1
fi

# Spec header line looks like: "Status: TODO | Depends: T00 | RQ: 1,2 | Size: M"
sed -i -E "s/^Status: [A-Z_]+/Status: ${NEW_STATUS}/" "$SPEC_FILE"

# README row looks like: "| T06 | ... | TODO |"  (status is the last cell)
README="$SPECS_DIR/README.md"
sed -i -E "s/^(\| ${TASK_ID} \|.*\| )[A-Z_]+( \|)\$/\1${NEW_STATUS}\2/" "$README"

echo "Updated $SPEC_FILE and $README : $TASK_ID -> $NEW_STATUS"
grep -n "^Status:" "$SPEC_FILE"
grep -nE "^\| ${TASK_ID} \|" "$README"

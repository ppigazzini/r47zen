#!/bin/bash

# Contract: no repo-owned shell script, workflow, or composite action embeds a
# Python program. A program in a heredoc or a multi-line -c string is code that
# ruff and ty never read, that no test imports, and that a reader finds only by
# reading the shell around it. Put it in a .py file beside the script, typed,
# and run that with python3 -I; a test can then feed it a fixture. A one-line
# -c, such as one JSON field read, stays: it is a command, not a program.
#
# Flagged: Python reading its program from stdin, through a - operand, a
# heredoc, or a pipe at the end of a line, and a -c string whose quote ends its
# line. The checker first proves it flags every seeded form and passes the clean
# fixture, then scans the real tree, less this file, whose fixtures are the
# pattern. Pure host test, no SDK needed.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"

# Print "file:line: text" for each embedded Python program in the given files.
find_embedded_python() {
    awk '
        FNR == 1 { carried = 0 }
        /^[[:space:]]*#/ { next }
        {
            line = $0
            # A pipe that ends the previous line feeds the first command here.
            if (carried) {
                line = "| " line
            }
            # python or python3, by any path, then its one-letter options.
            program = "python3?([[:space:]]+-[A-Za-z]+)*"
            head = "(^|[^[:alnum:]_])" program
            if (line ~ (head "[[:space:]]+-([[:space:]]|$)") ||
                line ~ (head "[[:space:]]*<<") ||
                line ~ ("\\|[[:space:]]*([^[:space:]|;&]*/)?" program "[[:space:]]*$") ||
                line ~ (head "[[:space:]]+-c[[:space:]]+[\"\047][[:space:]]*$")) {
                printf "%s:%d: %s\n", FILENAME, FNR, $0
            }
            carried = ($0 ~ /(^|[^|])\|[[:space:]]*$/)
        }
    ' "$@"
}

fixture_dir="$(mktemp -d)"
trap 'rm -rf "$fixture_dir"' EXIT

cat >"$fixture_dir/dash-operand.sh" <<'EOF'
    python3 -I - "$1" "$2" <<'PY'
EOF
cat >"$fixture_dir/bare-heredoc.yml" <<'EOF'
        run: |
          python3 <<'EOF'
EOF
cat >"$fixture_dir/uv-heredoc.sh" <<'EOF'
uv run --locked python - <<'PY'
EOF
cat >"$fixture_dir/multi-line-c.sh" <<'EOF'
    apks="$(python3 -c '
EOF
cat >"$fixture_dir/piped.sh" <<'EOF'
generate_program |
    .venv/bin/python
EOF
cat >"$fixture_dir/clean.sh" <<'EOF'
# python3 - <<'PY' is fine in a comment
python3 -I -c 'import json, sys; print(json.load(open(sys.argv[1]))["commit"])' "$manifest"
python3 -I "$SCRIPT_DIR/release_assets.py" stale "$json" -- "$@"
python3 -I -m zipfile -c "$archive" "$dir/BUILD-METADATA.txt"
.venv/bin/python -m unittest r47_contracts.test_sparse_checkout_contract
printf '%s\n' "$json" | python3 -I -c 'import json, sys; json.load(sys.stdin)'
EOF

for fixture in dash-operand.sh bare-heredoc.yml uv-heredoc.sh multi-line-c.sh piped.sh; do
    report="$(find_embedded_python "$fixture_dir/$fixture")"
    [ -n "$report" ] ||
        contract_fail "the embedded-Python checker missed the seeded program in fixture $fixture."
done
clean_report="$(find_embedded_python "$fixture_dir/clean.sh")"
[ -z "$clean_report" ] ||
    contract_fail "the embedded-Python checker flagged the clean fixture:" "$clean_report"

self="scripts/android/$(basename "${BASH_SOURCE[0]}")"
mapfile -t files < <(
    git -C "$PROJECT_ROOT" ls-files -- 'scripts/*.sh' '.github/workflows/*.yml' '.github/actions/*/action.yml' |
        grep -vxF -- "$self"
)
[ "${#files[@]}" -gt 0 ] || contract_fail "no tracked scripts, workflows, or composite actions found."

violations="$(cd "$PROJECT_ROOT" && find_embedded_python "${files[@]}")"
if [ -n "$violations" ]; then
    contract_fail \
        "a script embeds a Python program; move it to a .py file beside the script and run that with python3 -I:" \
        "$violations"
fi

contract_pass "no script, workflow, or composite action embeds a Python program (${#files[@]} files scanned)."

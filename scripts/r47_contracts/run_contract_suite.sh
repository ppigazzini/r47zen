#!/bin/bash

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

DERIVE_MODULES=(
    r47_contracts.derive_touch_grid
    r47_contracts.derive_shell_geometry
    r47_contracts.derive_key_label_geometry
    r47_contracts.derive_key_visual_policy
    r47_contracts.derive_key_font_policy
    r47_contracts.derive_keyboard_layout_contract
)

TEST_MODULES=(
    r47_contracts.test_shell_geometry_contract
    r47_contracts.test_build_doctor_contract
    r47_contracts.test_build_android_modes_contract
    r47_contracts.test_publish_github_release_contract
    r47_contracts.test_sparse_checkout_contract
    r47_contracts.test_key_label_geometry_contract
    r47_contracts.test_key_visual_policy_contract
    r47_contracts.test_key_font_policy_contract
    r47_contracts.test_keyboard_layout_contract
    r47_contracts.test_alpha_case_export_contract
    r47_contracts.test_lcd_packed_row_contract
    r47_contracts.test_lcd_palette_owner_contract
    r47_contracts.test_settings_default_reads_contract
    r47_contracts.test_launcher_icon_contract
    r47_contracts.test_page_alignment_16k_contract
    r47_contracts.test_spdx_inventory_contract
    r47_contracts.test_robolectric_sdk_owner_contract
    r47_contracts.test_device_test_api_contract
    r47_contracts.test_min_sdk_floor_contract
    r47_contracts.test_defaults_file_contract
    r47_contracts.test_keypad_snapshot_wire_contract
    r47_contracts.test_jni_registration_contract
    r47_contracts.test_physical_keyboard_contract
    r47_contracts.test_upstream_provenance_contract
    r47_contracts.test_kotlin_sources_contract
    r47_contracts.test_kotlin_direction_contract
    r47_contracts.test_workflow_model_contract
    r47_contracts.test_required_jobs_contract
    r47_contracts.test_release_mode_contract
    r47_contracts.test_lane_coverage_contract
    r47_contracts.test_contract_schemas
    r47_contracts.test_deriver_laws_contract
)

cd "$PROJECT_ROOT"

export PYTHONPATH="$PROJECT_ROOT/scripts"

# Run on the requires-python floor, the Python CI's setup-python installs:
# with only a floor to go on, uv picks the newest interpreter on the machine,
# so a host with a newer Python would run the suite on a version CI never does.
python_floor="$(sed -n 's/^requires-python = ">=\([0-9.]*\)".*/\1/p' pyproject.toml)"
[ -n "$python_floor" ] || {
    echo "ERROR: no requires-python floor in pyproject.toml" >&2
    exit 1
}
export UV_PYTHON="${UV_PYTHON:-$python_floor}"

# --locked: run the environment uv.lock records, and fail when pyproject.toml
# has moved without it, rather than resolve a fresh one no commit holds.
uv run --locked --group dev python -V
# No --select here: a CLI selector overrides the config's `select` AND discards
# its `ignore`, which silently re-enabled a rule pyproject.toml deliberately
# turns off. pyproject.toml already sets `select = ["ALL"]`, so let it own the
# rule set and keep this lane identical to the pre-commit hook. Both read every
# Python file under scripts/, so a block moved out of a shell script is checked
# where it lands.
uv run --locked --group dev ruff check --no-cache scripts
uv run --locked --group dev ty check scripts
uv run --locked --group dev python -m r47_contracts.validate_geometry_dataset

for module in "${DERIVE_MODULES[@]}"; do
    uv run --locked --group dev python -m "$module" >/dev/null
done

uv run --locked --group dev python -m r47_contracts._strict_unittest "${TEST_MODULES[@]}"

# Provenance REPORT, not a gate. test_upstream_provenance_contract already fails
# the run when the ledger and the suite disagree about which upstream inputs
# exist. Drift is different: this repo tracks upstream HEAD, so an input moving
# is the normal state and must never fail a lane by itself. Printing it here
# gives whoever reads the log the one thing the goldens cannot say on their own
# - which upstream bytes moved, and therefore which golden to root-cause before
# re-blessing it.
uv run --locked --group dev python -m r47_contracts.upstream_provenance

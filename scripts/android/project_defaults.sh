#!/bin/bash
# Print every key of android/r47-defaults.properties as a step output, one
# name=value line each, the name the key without R47_DEFAULT_, lowercased:
# R47_DEFAULT_ANDROID_NDK_VERSION is android_ndk_version. Each workflow job's
# defaults step appends this to $GITHUB_OUTPUT, so the file is the one list of
# what a job can read and a new key needs no workflow edit. xlsxio_prefix, the
# cache path of the pinned xlsxio build, is the one output that is not a key.
# test_defaults_file_contract.py holds every steps.defaults.outputs read to a
# name this prints.
#
# Exits 2 when the file is missing or holds no key: a projection of nothing
# would leave every read empty.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
DEFAULTS_FILE="$SCRIPT_DIR/../../android/r47-defaults.properties"

[ -f "$DEFAULTS_FILE" ] || {
    echo "project_defaults: no $DEFAULTS_FILE" >&2
    exit 2
}
lines="$(grep -E '^R47_DEFAULT_[A-Z0-9_]+=' "$DEFAULTS_FILE" || true)"
[ -n "$lines" ] || {
    echo "project_defaults: $DEFAULTS_FILE holds no R47_DEFAULT_ key" >&2
    exit 2
}
while IFS='=' read -r key value; do
    name="${key#R47_DEFAULT_}"
    printf '%s=%s\n' "${name,,}" "$value"
done <<<"$lines"
printf 'xlsxio_prefix=%s\n' "$HOME/.cache/r47/xlsxio/$(r47_default R47_DEFAULT_XLSXIO_COMMIT "$DEFAULTS_FILE")"

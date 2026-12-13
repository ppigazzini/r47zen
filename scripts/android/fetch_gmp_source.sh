#!/bin/bash
# Print the path of the pinned GMP source tarball, fetched and verified.
#
# android/r47-defaults.properties pins the release, R47_DEFAULT_GMP_VERSION;
# the SHA-256 of its tarball, R47_DEFAULT_GMP_SHA256; and the directories that
# serve gmp-<version>.tar.xz, R47_DEFAULT_GMP_MIRRORS, tried in order. The
# tarball is kept in ~/.cache/r47/gmp, and only a file whose SHA-256 is the pin
# takes that name: a download lands under a temporary name first, and a cached
# copy that does not match is removed and fetched again, so no build reads a
# tarball the pin does not name. R47_GMP_TARBALL names a local copy to use
# instead, for a host with no network; it is held to the same SHA-256 and
# printed as it is.
#
# Every build checks the SHA-256. GMP's signature is checked by whoever moves
# the pin, as build-and-source-layout.md says.
#
# Exits 1 when R47_GMP_TARBALL does not match, or no mirror serves a tarball
# that does; 2 on an argument, or a defaults key that is missing.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/common.sh
source "$SCRIPT_DIR/../lib/common.sh"
DEFAULTS_FILE="$SCRIPT_DIR/../../android/r47-defaults.properties"

if [ $# -ne 0 ]; then
    echo "Usage: fetch_gmp_source.sh" >&2
    exit 2
fi

version="$(r47_default R47_DEFAULT_GMP_VERSION "$DEFAULTS_FILE")" || exit 2
sha256="$(r47_default R47_DEFAULT_GMP_SHA256 "$DEFAULTS_FILE")" || exit 2
mirrors="$(r47_default R47_DEFAULT_GMP_MIRRORS "$DEFAULTS_FILE")" || exit 2
name="gmp-$version.tar.xz"

sha256_of() {
    sha256sum "$1" | cut -d' ' -f1
}

tarball="${R47_GMP_TARBALL:-}"
if [ -n "$tarball" ]; then
    if [ -f "$tarball" ] && [ "$(sha256_of "$tarball")" = "$sha256" ]; then
        printf '%s\n' "$tarball"
        exit 0
    fi
    echo "R47_GMP_TARBALL=$tarball is not $name with SHA-256 $sha256." >&2
    exit 1
fi

cache_dir="$HOME/.cache/r47/gmp"
cached="$cache_dir/$name"
if [ -f "$cached" ]; then
    if [ "$(sha256_of "$cached")" = "$sha256" ]; then
        printf '%s\n' "$cached"
        exit 0
    fi
    echo "Removing $cached: its SHA-256 is not $sha256." >&2
    rm -f "$cached"
fi

mkdir -p "$cache_dir"
partial="$(mktemp "$cache_dir/.$name.XXXXXX")"
trap 'rm -f "$partial"' EXIT
IFS=',' read -r -a bases <<<"$mirrors"
for base in "${bases[@]}"; do
    url="${base%/}/$name"
    # HTTPS only, redirects included: the SHA-256 holds the bytes, and TLS
    # keeps a mirror's redirect from being rewritten on the way.
    if ! curl --fail --silent --show-error --location \
        --proto '=https' --proto-redir '=https' --tlsv1.2 \
        --connect-timeout 20 --max-time 600 --retry 2 \
        --output "$partial" "$url"; then
        echo "$url: no download." >&2
        continue
    fi
    got="$(sha256_of "$partial")"
    if [ "$got" = "$sha256" ]; then
        mv -f "$partial" "$cached"
        printf '%s\n' "$cached"
        exit 0
    fi
    echo "$url: SHA-256 $got, not $sha256." >&2
done
echo "No mirror in R47_DEFAULT_GMP_MIRRORS served $name with SHA-256 $sha256." >&2
exit 1

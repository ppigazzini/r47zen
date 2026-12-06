#!/bin/bash
# Contract: select_dev_releases_to_prune.sh deletes only aged -dev
# pre-releases, and never the newest few.
#
# Fed a release list out of order, with a production release, a full release
# whose tag ends in -dev, a pre-release that is not -dev, and seven -dev
# pre-releases from 1 to 30 days old, it must:
# 1. keep the newest 3 -dev pre-releases however old, keep the rest published
#    within 7 days, and delete the others, newest first;
# 2. never list a release that is not a -dev pre-release;
# 3. keep every -dev pre-release when each is among the newest or within the TTL,
#    and list nothing for an empty list;
# 4. refuse keep_min 0, a word for a number, and a date jq cannot read.
# Pure host test; needs jq.

set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/lib/ci_contract.sh
source "$SCRIPT_DIR/../lib/ci_contract.sh"
SELECT="$SCRIPT_DIR/select_dev_releases_to_prune.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# 2026-12-31T00:00:00Z
now=1798675200
cat >"$work/releases.json" <<'EOF'
[
  {"tagName": "r47zen-aaaa0005-bbbb0005-dev", "isPrerelease": true, "publishedAt": "2026-12-20T00:00:00Z"},
  {"tagName": "r47zen-v0.5.0", "isPrerelease": false, "publishedAt": "2026-12-01T00:00:00Z"},
  {"tagName": "r47zen-aaaa0001-bbbb0001-dev", "isPrerelease": true, "publishedAt": "2026-12-30T00:00:00Z"},
  {"tagName": "r47zen-aaaa0007-bbbb0007-dev", "isPrerelease": true, "publishedAt": "2026-12-01T00:00:00Z"},
  {"tagName": "r47zen-aaaa0003-bbbb0003-dev", "isPrerelease": true, "publishedAt": "2026-12-27T00:00:00Z"},
  {"tagName": "r47zen-full-dev", "isPrerelease": false, "publishedAt": "2026-11-01T00:00:00Z"},
  {"tagName": "r47zen-aaaa0002-bbbb0002-dev", "isPrerelease": true, "publishedAt": "2026-12-29T00:00:00Z"},
  {"tagName": "r47zen-aaaa0006-bbbb0006-dev", "isPrerelease": true, "publishedAt": "2026-12-10T00:00:00Z"},
  {"tagName": "r47zen-v0.6.0-rc", "isPrerelease": true, "publishedAt": "2026-11-01T00:00:00Z"},
  {"tagName": "r47zen-aaaa0004-bbbb0004-dev", "isPrerelease": true, "publishedAt": "2026-12-22T00:00:00Z"}
]
EOF
select_() { # KEEP_MIN KEEP_DAYS [FILE]
    bash "$SELECT" --releases-json "${3:-$work/releases.json}" --keep-min "$1" --keep-days "$2" --now "$now"
}

# --- 1 and 2 ------------------------------------------------------------------
# Newest 3 by publishedAt: 0001, 0002, 0003. 0004 is 9 days old and 0005 11,
# so a 7-day TTL drops them; 10 days keeps 0004.
expected="keep	r47zen-aaaa0001-bbbb0001-dev	2026-12-30T00:00:00Z
keep	r47zen-aaaa0002-bbbb0002-dev	2026-12-29T00:00:00Z
keep	r47zen-aaaa0003-bbbb0003-dev	2026-12-27T00:00:00Z
delete	r47zen-aaaa0004-bbbb0004-dev	2026-12-22T00:00:00Z
delete	r47zen-aaaa0005-bbbb0005-dev	2026-12-20T00:00:00Z
delete	r47zen-aaaa0006-bbbb0006-dev	2026-12-10T00:00:00Z
delete	r47zen-aaaa0007-bbbb0007-dev	2026-12-01T00:00:00Z"
got="$(select_ 3 7)"
[ "$got" = "$expected" ] ||
    contract_fail "keep 3, 7 days: wrong verdicts:" "$(diff <(echo "$expected") <(echo "$got") || true)"
got="$(select_ 3 10 | grep '^keep' | cut -f2 | paste -sd ' ' -)"
[ "$got" = "r47zen-aaaa0001-bbbb0001-dev r47zen-aaaa0002-bbbb0002-dev r47zen-aaaa0003-bbbb0003-dev r47zen-aaaa0004-bbbb0004-dev" ] ||
    contract_fail "a 10-day TTL did not keep the 9-day-old release: $got"
got="$(select_ 1 0 | grep -c '^keep' || true)"
[ "$got" -eq 1 ] || contract_fail "keep 1 with no TTL kept $got releases, not the newest alone."

# --- 3 ------------------------------------------------------------------------
[ -z "$(select_ 3 60 | grep '^delete' || true)" ] ||
    contract_fail "a 60-day TTL deleted a release published within it."
[ -z "$(select_ 10 0 | grep '^delete' || true)" ] ||
    contract_fail "keep 10 deleted one of 7 -dev releases."
printf '[]\n' >"$work/empty.json"
[ -z "$(select_ 3 7 "$work/empty.json")" ] || contract_fail "an empty list printed a verdict."

# --- 4 ------------------------------------------------------------------------
for bad in "0 7" "three 7" "3 week"; do
    # shellcheck disable=SC2086 # the pair splits into two arguments on purpose
    if select_ $bad >/dev/null 2>&1; then
        contract_fail "keep_min and keep_days '$bad' were taken."
    fi
done
printf '[{"tagName": "x-dev", "isPrerelease": true, "publishedAt": "yesterday"}]\n' >"$work/bad-date.json"
if select_ 1 0 "$work/bad-date.json" >/dev/null 2>&1; then
    contract_fail "a publishedAt jq cannot read was given a verdict."
fi

contract_pass "select_dev_releases_to_prune.sh keeps the newest and the recent -dev pre-releases, deletes the rest, and touches no other release."

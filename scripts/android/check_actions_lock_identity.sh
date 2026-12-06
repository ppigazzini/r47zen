#!/bin/bash
# Refuse a change to .github/workflows/actions.lock that moves a locked action to
# another repository unless the commit names the move.
#
# Each dependency entry records the owner_id and repo_id GitHub gave the
# repository. Those numbers survive a rename and do not survive a delete: a
# repository deleted and its name registered again, by its owner or by anyone,
# gets a new repo_id, and a transfer to another account keeps the repo_id under
# a new owner_id. gh actions-lock re-records whatever it resolves, so a
# regenerated lockfile can carry such a move in a diff that reads as a routine
# bump. Compared by name, a new repo_id is a move; compared by repo_id, a new
# owner_id is one. A move passes only when a commit message has the line
#
#   Action-Identity-Moved: owner/repo
#
# for each repository that moved, after its author checked the new one. An
# action the lockfile did not have before is new, not moved.
#
# Usage:
#   check_actions_lock_identity.sh --staged MESSAGE_FILE
#       the commit-msg hook: HEAD's lockfile against the staged one
#   check_actions_lock_identity.sh --files OLD NEW MESSAGES
#       two lockfiles and the messages that may name a move, as the Actions
#       Lock workflow fetches them for a branch
#
# Exits 0 when nothing moved or every move is named, 1 on an unnamed move, and 2
# when it could not compare: a bad usage, a file it cannot read, or a lockfile
# from which it reads no identity.

set -Eeuo pipefail

LOCK=.github/workflows/actions.lock

usage() {
    echo "usage: $0 --staged MESSAGE_FILE | --files OLD NEW MESSAGES" >&2
    exit 2
}
cannot() {
    echo "actions-lock-identity: $*" >&2
    exit 2
}

# Print one line per move from the OLD lockfile to the NEW one that MESSAGES
# does not name. The three arguments are file paths.
unnamed_moves() {
    python3 - "$1" "$2" "$3" <<'PY'
import re
import sys

entry = re.compile(r"^    '([^'@]+)@[^']+':$")
field = re.compile(r"^        (owner_id|repo_id): (\d+)$")


def identities(path):
    """Return {(name, owner_id, repo_id)} from a lockfile's dependencies."""
    found, name, ids, section = set(), None, {}, None
    with open(path, encoding="utf-8") as lock:
        for line in lock.read().splitlines():
            if not line.startswith(" "):
                section = line.rstrip(":")
                continue
            if section != "dependencies":
                continue
            head = entry.match(line)
            if head:
                name, ids = "/".join(head.group(1).lower().split("/")[:2]), {}
                continue
            value = field.match(line)
            if value and name:
                ids[value.group(1)] = value.group(2)
                if len(ids) == 2:
                    found.add((name, ids["owner_id"], ids["repo_id"]))
    return found


old, new = identities(sys.argv[1]), identities(sys.argv[2])
if not old or not new:
    # A lockfile whose shape this parser no longer reads would compare nothing
    # and pass every move.
    sys.exit("read no owner_id and repo_id from a lockfile's dependencies")
with open(sys.argv[3], encoding="utf-8") as messages:
    named = {
        match.group(1).lower()
        for match in re.finditer(r"(?m)^Action-Identity-Moved: (\S+)\s*$", messages.read())
    }
moves = {}
for name, owner, repo in new - old:
    was = {(o, r) for n, o, r in old if n == name}
    if was and (owner, repo) not in was:
        moves[name] = f"{name}: repo_id {sorted(r for _, r in was)} -> {repo}"
    for n, o, _ in (i for i in old if i[2] == repo and i[1] != owner):
        moves.setdefault(name, f"{name}: repo_id {repo} moved from owner_id {o} ({n}) to {owner}")
for name in sorted(set(moves) - named):
    print(moves[name])
PY
}

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

case "${1:-}" in
    --staged)
        [ "$#" -eq 2 ] || usage
        [ -f "$2" ] || cannot "no message file $2"
        git diff --cached --quiet -- "$LOCK" && exit 0
        git show "HEAD:$LOCK" >"$work/old" 2>/dev/null || exit 0 # a lockfile's first commit moves nothing
        git show ":$LOCK" >"$work/new" 2>/dev/null || exit 0     # a removed lockfile moves nothing
        cp "$2" "$work/messages"
        what="the staged $LOCK"
        ;;
    --files)
        [ "$#" -eq 4 ] || usage
        for file in "$2" "$3" "$4"; do
            [ -f "$file" ] || cannot "no file $file"
        done
        cp "$2" "$work/old"
        cp "$3" "$work/new"
        cp "$4" "$work/messages"
        what="$3"
        ;;
    *) usage ;;
esac

found="$(unnamed_moves "$work/old" "$work/new" "$work/messages")" ||
    cannot "could not compare the lockfiles"
if [ -n "$found" ]; then
    echo "FAIL: $what moves a locked action to another repository:" >&2
    printf '  %s\n' "$found" >&2
    echo "Check the new repository, then name each in the commit message: Action-Identity-Moved: owner/repo" >&2
    exit 1
fi
echo "OK: $what moves no locked action to another repository unnamed."

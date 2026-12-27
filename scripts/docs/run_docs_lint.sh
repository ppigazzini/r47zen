#!/usr/bin/env bash
# scripts/docs/run_docs_lint.sh
#
# Docs rot gate. The tracked docs must not make a claim this repo contradicts.
#
# Tracked docs are accurate when written and rot where the thing under them
# moves -- especially upstream, which moves with no commit here. This settles the
# rot classes a machine can settle; whether a sentence is TRUE still needs a
# reader. It needs no upstream clone, no Android SDK, and no Python: it only reads
# this repo, so it runs in seconds on every push.
#
# Each check is paid for by a real failure mode in this repo:
#
#   * The pages link to each other by file name, and a renumber or a rename
#     rewrites every cross-reference in one pass. A typo in any of them is a dead
#     link the reader hits and the author never does.               -> check 1
#   * Docs name their owner constantly ("build_android.sh", "upstream.sh"). A
#     rename leaves the prose reading perfectly and pointing at nothing.
#                                                                    -> check 2
#   * "ASCII by default" is a non-negotiable that nothing enforced; an em dash or
#     smart quote arrives by paste and survives review.              -> check 3
#   * __DEV/ is gitignored, so a pointer to a file inside it is a dangling
#     reference for every reader who is not its author.              -> check 4
#   * Where a CLAUDE.md exists, Claude Code reads it and not AGENTS.md, so
#     CLAUDE.md's @AGENTS.md import is what loads the contract. AGENTS.md is the
#     short form of the pages, so a rule there with no link to its page is a
#     rule with no reasons and no owner to keep it true.            -> check 5
#   * A link can name a live page and a heading that was retitled; GitHub then
#     lands the reader at the top of the page, silently.             -> check 6
#   * Pages list the glue files, the workflows, and the contracts. A file added
#     with no page edit leaves the list reading as complete while it omits
#     the one file a reader came for.                                -> check 7
#   * American spelling is a writing rule; a British form arrives by habit, in
#     a page, a comment, or an identifier, and reads fine in review. -> check 8
#   * A working note no reader has names its rows, reviewers, and decisions
#     with IDs. Cited in a page or a comment, such an ID reads as a reference
#     and points at content only its author can see.                 -> check 9
#   * "Change hot code, re-read its page" needs the page: a file no page owns
#     sends its author nowhere, and one many pages name sends them everywhere.
#                                                                    -> check 10
#   * A reader starts at the dev README's page index, and the writing page's temperature table
#     says which pages to re-read when. A page added with no row reads as absent
#     there, and a row left for a page removed sends the reader nowhere.
#                                                                    -> check 11
#   * A page or a comment describes this tree as it is; a sentence about what it
#     was reads as a claim about now, and is false the day it lands.
#                                                                    -> check 12
#   * A script takes its optional inputs from the environment. One its header
#     does not name is found only by reading the body, and a test seam reads
#     as a setting.                                                  -> check 13
#
# NOT checked, deliberately: whether a sentence is true. A fluent invented
# rationale parses, links, and names no dead path. Only a reader catches that.
# External links are checked weekly by scripts/docs/check_external_links.sh,
# since an external page moves with no commit here.
#
# Usage:  bash scripts/docs/run_docs_lint.sh     # from anywhere
# Exit:   0 all checks pass, 1 a tracked doc contradicts the repo.

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT" || exit 2

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
fail=0
note() {
    printf 'docs-lint: %s\n' "$*"
    fail=1
}

# The one non-ASCII codepoint tracked docs may carry: U+00B7 MIDDLE DOT, the
# product's visible-space legend placeholder (rendered as the literal glyph in
# the keypad and its contract pages). Any other non-ASCII byte is a paste error.
readonly ALLOWED_NON_ASCII='·'

mapfile -t DOCS < <(git ls-files '*.md')
# A run that finds no tracked markdown (broken .git, exported tarball, wrong cwd)
# would iterate every check over nothing and report PASS. That is a fail-open on
# a gate; exit 2, could not run, which is neither a pass nor a found failure.
if [[ ${#DOCS[@]} -eq 0 ]]; then
    echo "docs rot gate: no tracked markdown found (is this a git checkout?)" >&2
    exit 2
fi
log "docs rot gate over ${#DOCS[@]} tracked markdown files and, for checks 8, 9, and 12, all tracked text"

# Print every link target in markdown FILE: an inline link's target, a title
# after it dropped, and a reference definition's target. A target is read up to
# the first space, so "[x](page.md \"title\")" is read as page.md.
link_targets() {
    grep -oE '\]\([^) ]+( "[^"]*")?\)' "$1" | sed -E 's/^\]\(//; s/ "[^"]*"\)$//; s/\)$//'
    grep -oE '^\[[^]]+\]:[[:space:]]+[^[:space:]]+' "$1" | sed -E 's/^\[[^]]+\]:[[:space:]]+//'
}

# --- 1. every internal link resolves ------------------------------------------
# Resolve relative to the LINKING FILE's directory, not the cwd: README.md links
# to "build-and-source-layout.md", which only exists as
# android/docs/dev/build-and-source-layout.md. Checking these from the repo
# root reports every one of them as broken.
n=0
links=0
for f in "${DOCS[@]}"; do
    dir="$(dirname "$f")"
    while IFS= read -r target; do
        links=$((links + 1))
        case "$target" in http* | mailto* | "") continue ;; esac
        path="${target%%#*}"         # strip the #anchor
        [[ -n "$path" ]] || continue # a bare #anchor is intra-file
        [[ -e "$dir/$path" ]] || {
            note "BROKEN LINK   $f -> $target"
            n=$((n + 1))
        }
    done < <(link_targets "$f")
done
# A check that read no link compared nothing; refuse to pass on it.
if [[ "$links" -eq 0 ]]; then
    note "EMPTY SET     check 1 read no link in ${#DOCS[@]} pages"
    n=$((n + 1))
fi
log "check 1: internal links resolve ($n broken)"

# --- 2. every repo path named in a doc is tracked -----------------------------
# Any path under the directories this repo owns, in prose, a code span, a
# command, or a fenced block, with or without a leading "./". A bare filename
# ("build_android.sh") is not checked -- write the path if you want the gate to
# hold it. Existence is judged against the TRACKED tree, so a file that exists
# only in the local checkout cannot pass here and then fail in CI. Skipped on
# purpose: a git-ignored path (the staged tree, build outputs, local.properties)
# names generated or machine-local content that a clean checkout lacks by
# design; an ellipsis ("scripts/...") marks a placeholder; and a path that runs
# into a glob, brace, or variable names a shape, not a file. A path is matched
# only after whitespace, a backtick, a quote, or "=", so a URL or a link target
# (check 1) is not re-read here.
n=0
mapfile -t TRACKED < <(git ls-files)
declare -A TRACKED_PATH=()
for t in "${TRACKED[@]}"; do
    while [[ -z "${TRACKED_PATH[$t]+set}" ]]; do
        TRACKED_PATH[$t]=1 # the file, then each directory that holds it
        [[ "$t" == */* ]] || break
        t="${t%/*}"
    done
done
while IFS= read -r p; do
    case "$p" in *...*) continue ;; esac
    [[ -n "${TRACKED_PATH[$p]+set}" ]] && continue
    # A directory pattern ("**/build/") matches an absent path only in its
    # directory form, and a clean checkout has none of those directories.
    git check-ignore -q -- "$p" && continue
    git check-ignore -q -- "$p/" && continue
    note "DEAD PATH     $p (named in a tracked doc, not tracked in this repo)"
    n=$((n + 1))
done < <(grep -ohP '(?:^|(?<=[\s`"\x27=(]))(?:\./)?(?:scripts|\.github|android)/[A-Za-z0-9_/.-]++(?![*{<$\[])' "${DOCS[@]}" |
    sed -E 's#^\./##; s#[./]+$##' | sort -u)
# A lowercase name.md in a code span is a page of android/docs/dev: every page is
# named so, and the other Markdown files a doc names, README.md, AGENTS.md, and
# upstream's, are not.
while IFS= read -r name; do
    [[ -n "${TRACKED_PATH["android/docs/dev/$name"]+set}" ]] && continue
    note "DEAD PATH     $name (a page named in a tracked doc, not in android/docs/dev/)"
    n=$((n + 1))
done < <(grep -ohE '`[a-z0-9][a-z0-9-]*\.md`' "${DOCS[@]}" | tr -d '`' | sort -u)
log "check 2: repo paths named in a doc are tracked ($n dead)"

# --- 3. tracked docs are ASCII, bar the documented placeholder ----------------
# Strip the one allowed codepoint, then any remaining non-ASCII is a violation.
n=0
for f in "${DOCS[@]}"; do
    offenders="$(LC_ALL=C.UTF-8 grep -oP '[^\x00-\x7F]' "$f" 2>/dev/null |
        grep -vFx "$ALLOWED_NON_ASCII" | sort -u | tr -d '\n')"
    [[ -z "$offenders" ]] || {
        note "NON-ASCII     $f: $offenders"
        n=$((n + 1))
    }
done
log "check 3: tracked docs are ASCII bar U+00B7 ($n violations)"

# --- 4. no tracked doc points at a file under __DEV/ --------------------------
# __DEV/ is gitignored and maintainer-only. Naming the directory to mark it
# ignored ("__DEV/") is allowed;
# pointing at a specific file inside it -- anything with an extension -- rests a
# claim on content only its author can see. That is what this bans.
n=0
while IFS= read -r hit; do
    note "CITES __DEV/  $hit"
    n=$((n + 1))
done < <(grep -nE '__DEV/[A-Za-z0-9_./-]*\.[A-Za-z0-9]+' "${DOCS[@]}")
log "check 4: no tracked doc points at a file under __DEV/ ($n citations)"

# --- 5. the agent contract is loadable ----------------------------------------
# AGENTS.md is the cross-tool convention. Claude Code reads it directly only
# where no CLAUDE.md exists; this repo keeps one, so CLAUDE.md's `@AGENTS.md`
# import is what makes the contract load. Claude Code's import parser SKIPS
# code spans and fenced blocks, so backticking or fencing that line silently
# loads nothing -- it still renders fine on GitHub, which is what makes it
# worth a gate. Each item of the rule lists in AGENTS_RULE_SECTIONS, a numbered
# or a bulleted one with its continuation lines, must carry a markdown link to
# the page that owns it; a section it reads no item from fails as empty.
n=0
AGENTS_RULE_SECTIONS=("Non-negotiables" "The verification discipline"
    "Facts that surprise people" "Definition of done")
for f in AGENTS.md CLAUDE.md; do
    [[ -f "$f" ]] || {
        note "MISSING       $f (the agent contract)"
        n=$((n + 1))
    }
done
if [[ -f CLAUDE.md ]]; then
    unfenced="$(awk '/^```/{f=!f; next} !f' CLAUDE.md)"
    if ! grep -qE '^[[:space:]]*@AGENTS\.md[[:space:]]*$' <<<"$unfenced"; then
        note "IMPORT DEAD   CLAUDE.md has no bare '@AGENTS.md' line (backticked, fenced or gone: Claude Code would load nothing)"
        n=$((n + 1))
    fi
fi
if [[ -f AGENTS.md ]]; then
    for section in "${AGENTS_RULE_SECTIONS[@]}"; do
        # Print "items<TAB>unlinked<TAB>first line of each unlinked item".
        verdict="$(awk -v want="## $section" '
            /^```/ { f = !f; next }
            f { next }
            /^#+ / { if (item != "") close_item(); inside = ($0 == want); next }
            !inside { next }
            /^([0-9]+\.|-) / { if (item != "") close_item(); item = $0; first = $0; next }
            /^[[:space:]]*$/ { if (item != "") close_item(); next }
            /^[[:space:]]+/ && item != "" { item = item " " $0; next }
            function close_item() {
                items++
                if (item !~ /\]\([^)]+\)/) { bad++; first_bad = first_bad (first_bad == "" ? "" : " | ") first }
                item = ""
            }
            END { if (item != "") close_item(); printf "%d\t%d\t%s\n", items, bad, first_bad }
        ' AGENTS.md)"
        IFS=$'\t' read -r items unlinked first_bad <<<"$verdict"
        if [[ "$items" -eq 0 ]]; then
            note "EMPTY SET     check 5 read no item from AGENTS.md's \"$section\""
            n=$((n + 1))
        elif [[ "$unlinked" -ne 0 ]]; then
            note "RULE UNLINKED AGENTS.md \"$section\": $unlinked item(s) link no page: $first_bad"
            n=$((n + 1))
        fi
    done
fi
log "check 5: the AGENTS.md/CLAUDE.md contract is loadable ($n problems)"

# --- 6. every intra-repo anchor names a heading ------------------------------
# A link "page.md#anchor" or "#anchor" must match a heading of the target page,
# slugged the way GitHub slugs it: lowercase, drop every character but letters,
# digits, space, "-" and "_", turn each space into "-", and suffix a repeat
# "-1", "-2". Headings inside fenced blocks are code, not headings. Only
# tracked markdown targets are checked; a "#L10" into a source file is GitHub's.
n=0
anchored=0
# Print every heading anchor of markdown FILE, one per line.
heading_anchors() {
    awk '
        /^[[:space:]]*(```|~~~)/ { fenced = !fenced; next }
        fenced || !/^#{1,6}[[:space:]]/ { next }
        {
            h = $0
            sub(/^#+[[:space:]]+/, "", h)
            sub(/[[:space:]]+#+[[:space:]]*$/, "", h)
            h = tolower(h)
            gsub(/[^a-z0-9 _-]/, "", h)
            gsub(/ /, "-", h)
            slug = (h in seen) ? h "-" seen[h] : h
            seen[h]++
            print slug
        }
    ' "$1"
}
for f in "${DOCS[@]}"; do
    dir="$(dirname "$f")"
    while IFS= read -r target; do
        case "$target" in http* | mailto*) continue ;; *'#'*) ;; *) continue ;; esac
        anchored=$((anchored + 1))
        path="${target%%#*}"
        anchor="${target#*#}"
        page="$f"
        [[ -z "$path" ]] || page="$dir/$path"
        [[ "$page" == *.md && -f "$page" ]] || continue # check 1 owns the file
        anchors="$(heading_anchors "$page")"
        grep -qxF -- "$anchor" <<<"$anchors" || {
            note "DEAD ANCHOR   $f -> $target (no such heading in $page)"
            n=$((n + 1))
        }
    done < <(link_targets "$f")
done
if [[ "$anchored" -eq 0 ]]; then
    note "EMPTY SET     check 6 read no link with an anchor in ${#DOCS[@]} pages"
    n=$((n + 1))
fi
log "check 6: intra-repo anchors name a heading ($n dead)"

# --- 7. a page that inventories a set names every member ---------------------
# Four pages list a set this repo defines elsewhere: the native page splits the
# glue by responsibility, the CI page describes every workflow and composite
# action, the tests page indexes every host CI contract, Python suite module,
# and Kotlin test source, and the writing page numbers this lint's checks. A list that reads as
# complete and is not sends a reader past the file that matters. Each set is
# read from the file that defines it, never kept here, and a member counts as
# named when its file name (a composite action: its .github/actions/ path)
# appears on the page as a whole word: SettingsWorkDirectoryTest.kt does not
# name WorkDirectoryTest.kt.
n=0
# Print the entries of the bash array NAME=( ... ) in FILE, one per line.
array_entries() {
    awk -v start="^$2=\\\\($" '
        $0 ~ start { inside = 1; next }
        inside && /^\)$/ { exit }
        inside { gsub(/^[[:space:]]+|[[:space:]]+$/, ""); if ($0 != "") print }
    ' "$1"
}
# Print each member (stdin, one per line) that PAGE does not name.
inventory_gaps() {
    local page="$1" member
    while IFS= read -r member; do
        [[ -n "$member" ]] || continue
        grep -qwF -- "$member" "$page" || printf '%s\n' "$member"
    done
}
# Prove the checker fails before trusting its silence.
seeded="$(mktemp)"
printf 'names alpha.c and prebeta.c only\n' >"$seeded"
seeded_gaps="$(printf 'alpha.c\nbeta.c\n' | inventory_gaps "$seeded")"
rm -f "$seeded"
if [[ "$seeded_gaps" != "beta.c" ]]; then
    note "SELF-TEST     check 7 missed a member a seeded page omits"
    n=$((n + 1))
fi
DEV=android/docs/dev
# Report each member of MEMBERS (one per line) that PAGE omits. An empty set
# means its defining file moved or changed shape; refuse it rather than pass on
# it. Called directly, never at the end of a pipe: a pipe runs it in a subshell,
# where its notes would print and never fail the gate.
inventory() {
    local page="$1" what="$2" members="$3" member
    if [[ -z "$members" ]]; then
        note "EMPTY SET     no ${what}s were read for $page; fix check 7"
        n=$((n + 1))
        return
    fi
    while IFS= read -r member; do
        note "UNLISTED      $page omits $what $member"
        n=$((n + 1))
    done < <(inventory_gaps "$page" <<<"$members")
}
inventory "$DEV/native-core-and-jni.md" "glue source" \
    "$(sed -e '/^[[:space:]]*#/d' -e '/^[[:space:]]*$/d' \
        android/app/src/main/cpp/r47zen/glue_sources.txt)"
inventory "$DEV/ci-and-release-workflow.md" "workflow" \
    "$(git ls-files '.github/workflows/*.yml' | sed 's|.*/||')"
inventory "$DEV/ci-and-release-workflow.md" "composite action" \
    "$(git ls-files '.github/actions/*/action.yml' | sed 's|/action\.yml$||')"
inventory "$DEV/tests-and-contracts.md" "host CI contract" \
    "$(array_entries scripts/android/run_workflow_contracts.sh CONTRACTS)"
inventory "$DEV/tests-and-contracts.md" "contract suite module" \
    "$({
        array_entries scripts/r47_contracts/run_contract_suite.sh DERIVE_MODULES
        git ls-files 'scripts/r47_contracts/test_*.py' | sed 's|.*/||; s|\.py$||'
    } | sed 's/^r47_contracts\.//')"
inventory "$DEV/tests-and-contracts.md" "Kotlin test source" \
    "$(git ls-files 'android/app/src/test/*.kt' 'android/app/src/androidTest/*.kt' |
        sed 's|.*/||')"
# The tests page indexes the tests rather than describing them, so the index is
# held the other way too: a `.kt` name in a code span on it must be a tracked
# file, or a
# test renamed or deleted leaves a row that sends the reader nowhere.
while IFS= read -r kt; do
    note "UNLISTED      $DEV/tests-and-contracts.md names $kt, which no tracked file is"
    n=$((n + 1))
done < <(comm -23 \
    <(grep -oE '`[A-Za-z0-9_]+\.kt`' "$DEV/tests-and-contracts.md" | tr -d '`' | LC_ALL=C sort -u) \
    <(git ls-files '*.kt' | sed 's|.*/||' | LC_ALL=C sort -u))
# The writing page gives each check of this lint a numbered item, after the paragraph that
# names the lint: the numbers must run as this file's do, so a check added or
# removed edits the page in the same commit.
lint_checks="$(sed -n 's/^# --- \([0-9]\+\)\. .*/\1/p' "$REPO_ROOT/scripts/docs/run_docs_lint.sh" |
    tr '\n' ' ')"
page_checks="$(awk '
    /^`bash \.\/scripts\/docs\/run_docs_lint\.sh`/ { inside = 1; next }
    inside && /^## / { exit }
    inside && /^[0-9]+\. / { sub(/\..*/, ""); printf "%s ", $0 }
' "$DEV/writing.md")"
if [[ -z "$lint_checks" || "$lint_checks" != "$page_checks" ]]; then
    note "UNLISTED      $DEV/writing.md numbers the docs lint's checks '${page_checks% }', the lint '${lint_checks% }'"
    n=$((n + 1))
fi
log "check 7: pages that inventory a set name every member ($n unlisted)"

# --- 8. tracked text uses American spelling ----------------------------------
# scripts/lib/american_spelling.sh lists the British forms the rule bans. A
# source file is read whole: its identifiers, strings, and comments are this
# repo's own text. In markdown a fenced block, a `code span`, and a "quoted
# span" are skipped: a quotation keeps the spelling of what it quotes. COPYING
# is the license verbatim, and data/schemas/ holds copies of published schemas.
# The list file names every form, so it is skipped too.
n=0
# shellcheck source=scripts/lib/american_spelling.sh
source "$REPO_ROOT/scripts/lib/american_spelling.sh"
british_re="$(british_spelling_re)"
# Print each markdown line of stdin, a fenced line as blank so line numbers hold.
unfence() {
    awk '/^[[:space:]]*(```|~~~)/ { f = !f; print ""; next } f { print ""; next } { print }'
}
# Prove the matcher and the span rule before trusting their silence. A seed is
# built from halves so this file holds no banned form of its own.
seed_bad="$(printf '%s\n' "the col""our" "LCD_COL""OUR_TOLERANCE" "initial""iseCore" "cancel""led")"
seed_good="$(printf '%s\n' color programmer fulfilled analyses cancellation \
    "says \"no gr""ey\"" "calls \`initial""ise\`")"
seed_good_prose="$(strip_cited_spans <<<"$seed_good")"
if [[ "$(grep -cP -- "$british_re" <<<"$seed_bad")" -ne 4 ]] ||
    grep -qP -- "$british_re" <<<"$seed_good_prose"; then
    note "SELF-TEST     check 8 gave a wrong verdict on a seeded line"
    n=$((n + 1))
fi
while IFS= read -r hit; do
    note "BRITISH       $hit"
    n=$((n + 1))
done < <(
    git grep -nIP -- "$british_re" -- . ':!*.md' ':!COPYING' \
        ':!scripts/r47_contracts/data/schemas' ':!scripts/lib/american_spelling.sh'
    for f in "${DOCS[@]}"; do
        unfence <"$f" | strip_cited_spans | grep -nP -- "$british_re" | sed "s|^|$f:|"
    done
)
log "check 8: tracked text uses American spelling ($n British forms)"

# --- 9. tracked text cites no private tracker ID ------------------------------
# scripts/lib/private_tags.sh lists the shapes a private note's IDs take. Every
# tracked text file is read whole, code spans included: an ID in a code span is
# still a citation. The list file names the shapes, so it is skipped.
n=0
# shellcheck source=scripts/lib/private_tags.sh
source "$REPO_ROOT/scripts/lib/private_tags.sh"
tag_re="$(private_tag_re)"
# Prove the matcher before trusting its silence. A seed is built from halves so
# this file holds no ID of its own; the good seeds are this repo's look-alikes.
seed_bad="$(printf '%s\n' "local (NAT""-09)." "BLD""-03 named" "by decis""ion 11" "(P""5)" "as K""-01 found")"
seed_good="$(printf '%s\n' "c47, C17, C23, and C11" "S1=HEAD in a fixture" \
    "junit-bom-5.11.0-M2" "UP-TO-DATE" "the CI lane" "a P5 fixture" "the decision")"
if [[ "$(grep -cP -- "$tag_re" <<<"$seed_bad")" -ne 5 ]] ||
    grep -qP -- "$tag_re" <<<"$seed_good"; then
    note "SELF-TEST     check 9 gave a wrong verdict on a seeded line"
    n=$((n + 1))
fi
while IFS= read -r hit; do
    note "PRIVATE-ID    $hit"
    n=$((n + 1))
done < <(git grep -nIP -- "$tag_re" -- . ':!scripts/lib/private_tags.sh')
log "check 9: tracked text cites no private tracker ID ($n IDs)"

# --- 10. every source file has one owning page --------------------------------
# The "Source zones" table on the project page maps each tracked file under the Kotlin and
# native main trees, scripts/, and .github/ to the one page a change to it must
# re-read. A row names a directory and either "all" of it, at any depth, or a
# list of file names and single-level globs in it. The most specific match owns
# a file: a named file over a glob over a directory, a deeper directory over a
# shallower one. It fails a file no row owns, a file two matches of the same
# rank own, an entry that owns no file (a deleted name, or one every file has
# moved past), a row it cannot read, and a table it reads as empty.
n=0
ZONE_PAGE=android/docs/dev/project-and-upstream.md
ZONE_ROOTS=(android/app/src/main/java android/app/src/main/cpp scripts .github)
# Print one "kind<TAB>path<TAB>page" line per entry of the zone table in FILE;
# kind is dir, glob, or file. A row it cannot read prints "bad<TAB>row".
zone_entries() {
    awk '
        /^## / { inside = ($0 == "## Source zones"); next }
        !inside || !/^\| `/ { next }
        {
            cells = split($0, cell, "|")
            dir = cell[2]; list = cell[3]; page = cell[4]
            gsub(/[ `]/, "", dir)
            if (cells != 5 || dir !~ /\/$/ || !match(page, /\([a-z0-9-]+\.md\)/)) {
                print "bad\t" $0; next
            }
            page = substr(page, RSTART + 1, RLENGTH - 5)
            gsub(/^ +| +$/, "", list)
            if (list == "all") { print "dir\t" dir "\t" page; next }
            count = split(list, item, ",")
            for (i = 1; i <= count; i++) {
                name = item[i]; gsub(/[ `]/, "", name)
                if (name == "" || name ~ /\//) { print "bad\t" $0; next }
                print ((name ~ /\*/) ? "glob" : "file") "\t" dir name "\t" page
            }
        }
    ' "$1"
}
# Print an UNOWNED, TWO, or IDLE line for each problem of the files on stdin
# against the entries in FILE.
zone_verdicts() {
    awk -F'\t' '
        NR == FNR {
            kind[NR] = $1; path[NR] = $2; page[NR] = $3; entries = NR
            if ($1 == "glob") { re = $2; gsub(/\./, "[.]", re); gsub(/\*/, "[^/]*", re); rx[NR] = "^" re "$" }
            next
        }
        {
            f = $0; best = 0; owner = 0; count = 0
            for (e = 1; e <= entries; e++) {
                score = 0
                if (kind[e] == "file" && f == path[e]) score = 2000000
                else if (kind[e] == "glob" && f ~ rx[e]) score = 1000000
                else if (kind[e] == "dir" && index(f, path[e]) == 1) score = length(path[e])
                if (score == 0) continue
                if (score > best) { best = score; owner = e; other = 0; count = 1 }
                else if (score == best) { other = e; count++ }
            }
            if (count == 0) print "UNOWNED\t" f
            else if (count > 1) print "TWO\t" f "\t" path[owner] " (" page[owner] ") and " path[other] " (" page[other] ")"
            else owned[owner] = 1
        }
        END { for (e = 1; e <= entries; e++) if (!(e in owned)) print "IDLE\t" path[e] "\t" page[e] }
    ' "$1" -
}
zone_table="$(mktemp)"
zone_entries "$ZONE_PAGE" >"$zone_table"
while IFS=$'\t' read -r _ row; do
    note "ZONE ROW      $ZONE_PAGE: unreadable row: $row"
    n=$((n + 1))
done < <(grep '^bad' "$zone_table")
if ! grep -qv '^bad' "$zone_table"; then
    note "EMPTY SET     check 10 read no row from the Source zones table of $ZONE_PAGE"
    n=$((n + 1))
else
    while IFS=$'\t' read -r verdict what detail; do
        case "$verdict" in
            UNOWNED) note "UNOWNED       $what (no row of the Source zones table on project-and-upstream.md owns it)" ;;
            TWO) note "TWO OWNERS    $what is owned by both $detail" ;;
            IDLE) note "ZONE IDLE     $what (page $detail) owns no tracked file" ;;
        esac
        n=$((n + 1))
    done < <(git ls-files -- "${ZONE_ROOTS[@]}" | zone_verdicts <(grep -v '^bad' "$zone_table"))
fi
rm -f "$zone_table"
log "check 10: every source file has one owning page ($n problems)"

# --- 11. every dev page is indexed and has a temperature ----------------------
# The "Read In Order" list of the dev README indexes every page but itself, and
# the table under "Hot and cold" on the writing page gives every page under
# android/docs/dev/ a temperature, "this page" standing for that page itself. It fails a page either names
# other than once, a row naming a page that does not exist, a temperature that
# is not hot, warm, or cold, a row it cannot read, and a list it reads as empty.
n=0
DEV_DIR=android/docs/dev
INDEX_PAGE=$DEV_DIR/README.md
HEAT_PAGE=$DEV_DIR/writing.md
# Print the page each item of the README's "Read In Order" list links first,
# across the ### section headings the list comes in; the next # or ## heading
# ends it.
index_rows() {
    awk '
        /^##? / { inside = ($0 == "## Read In Order"); next }
        inside && /^- / {
            if (match($0, /\]\([^)#]+\)/)) print substr($0, RSTART + 2, RLENGTH - 3)
            else print "?"
        }
    ' "$INDEX_PAGE"
}
# Print "page<TAB>temperature" for each row of the table under "Hot and cold".
heat_rows() {
    awk -F'|' '
        /^#+ / { inside = ($0 ~ /^#+ Hot and cold$/); next }
        !inside || !/^\| / || /^\| page \|/ { next }
        {
            page = $2; heat = $4
            if (page ~ /^ *this page *$/) page = "writing.md"
            else if (match(page, /\]\([^)#]+\)/)) page = substr(page, RSTART + 2, RLENGTH - 3)
            else page = "?"
            sub(/^ +/, "", heat); split(heat, word, /[^a-z]/)
            print page "\t" word[1]
        }
    ' "$HEAT_PAGE"
}
dev_pages="$(git ls-files -- ":(glob)$DEV_DIR/*.md" | sed 's|.*/||')"
index="$(index_rows)"
heat="$(heat_rows)"
if [ -z "$index" ] || [ -z "$heat" ]; then
    note "EMPTY SET     check 11 read no row from the page index of $INDEX_PAGE or the temperature table of $HEAT_PAGE"
    n=$((n + 1))
else
    while IFS= read -r page; do
        listed="$(grep -cxF -- "$page" <<<"$index")"
        if [ "$page" != README.md ] && [ "$listed" -ne 1 ]; then
            note "UNINDEXED     $DEV_DIR/$page is in the README's Read In Order list $listed times, not once"
            n=$((n + 1))
        fi
        rated="$(cut -f1 <<<"$heat" | grep -cxF -- "$page")"
        if [ "$rated" -ne 1 ]; then
            note "NO HEAT       $DEV_DIR/$page has $rated rows in the temperature table on writing.md, not one"
            n=$((n + 1))
        fi
    done <<<"$dev_pages"
    while IFS= read -r page; do
        if ! grep -qxF -- "$page" <<<"$dev_pages"; then
            note "INDEX DEAD    the README's Read In Order list names $page, which is no page"
            n=$((n + 1))
        fi
    done <<<"$index"
    while IFS=$'\t' read -r page temperature; do
        if ! grep -qxF -- "$page" <<<"$dev_pages"; then
            note "INDEX DEAD    the temperature table on writing.md names $page, which is no page"
            n=$((n + 1))
        elif [[ ! "$temperature" =~ ^(hot|warm|cold)$ ]]; then
            note "NO HEAT       $DEV_DIR/$page is '$temperature' in the temperature table on writing.md, not hot, warm, or cold"
            n=$((n + 1))
        fi
    done <<<"$heat"
fi
log "check 11: every dev page is indexed and has a temperature ($n problems)"

# --- 12. no page or comment states what this tree was -------------------------
# scripts/lib/history_words.sh lists the words that state what this tree was
# rather than what it is. A source file is read whole, as in check 8: its
# comments, docstrings, and strings are this repo's text. In markdown a fenced
# block, a `code span`, and a "quoted span" are skipped, so a page can quote the
# words it bars. Commit messages are not read. The list file names every word,
# so it is skipped too, and so are the texts no one here may edit: the licenses
# the FSF wrote, COPYING and the two that GMP's release carries, and the copies
# of published schemas in data/schemas/.
n=0
# shellcheck source=scripts/lib/history_words.sh
source "$REPO_ROOT/scripts/lib/history_words.sh"
history_re="$(history_words_re)"
# Prove the matcher and the span rule before trusting their silence. A seed is
# built from halves so this file holds no barred word of its own.
seed_bad="$(printf '%s\n' "the step us""ed to fail" "the for""mer paths" \
    "Previous""ly, the lane" "the paths were"" retired")"
seed_good="$(printf '%s\n' "a transformer" "a key no longer held" \
    "the press that resumes" "says \"us""ed to\"" "calls \`for""mer\`")"
seed_good_prose="$(strip_cited_spans <<<"$seed_good")"
if [[ "$(grep -cP -- "$history_re" <<<"$seed_bad")" -ne 4 ]] ||
    grep -qP -- "$history_re" <<<"$seed_good_prose"; then
    note "SELF-TEST     check 12 gave a wrong verdict on a seeded line"
    n=$((n + 1))
fi
while IFS= read -r hit; do
    note "HISTORY       $hit"
    n=$((n + 1))
done < <(
    git grep -nIP -- "$history_re" -- . ':!*.md' ':!COPYING' \
        ':!android/compliance/repo-notices/source-texts/gpl-2.0.txt' \
        ':!android/compliance/repo-notices/source-texts/lgpl-3.0.txt' \
        ':!scripts/r47_contracts/data/schemas' \
        ':!scripts/lib/history_words.sh'
    for f in "${DOCS[@]}"; do
        unfence <"$f" | strip_cited_spans | grep -nP -- "$history_re" | sed "s|^|$f:|"
    done
)
log "check 12: no page or comment states what this tree was ($n history lines)"

# --- 13. a script's header names every variable it reads ----------------------
# A script under set -u reads an optional variable with a default, as
# ${R47_X:-...} or ${R47_X-}, so that form is how its environment, its settings
# and its test seams, comes in. Its header, the comment block above its first
# command, names each one. A name under R47_DEFAULT_ is read from
# android/r47-defaults.properties, which the build page owns. A variable read bare, with no
# default, is not seen.
n=0
mapfile -t env_scripts < <(git ls-files 'scripts/*.sh')
while IFS= read -r hit; do
    note "UNNAMED ENV   $hit"
    n=$((n + 1))
done < <(
    awk '
        FNR == 1 { header = ""; reading = 1 }
        FNR == 1 && /^#!/ { next }
        reading && header == "" && /^[[:space:]]*$/ { next }
        reading && /^#/ { header = header " " $0 " "; next }
        { reading = 0 }
        /^[[:space:]]*#/ { next }
        {
            line = $0
            while (match(line, /[$][{]R47_[A-Z0-9_]+:?[-=?+]/)) {
                name = substr(line, RSTART + 2, RLENGTH - 2)
                sub(/:?[-=?+]$/, "", name)
                line = substr(line, RSTART + RLENGTH)
                if (name ~ /^R47_DEFAULT_/ || (FILENAME SUBSEP name) in seen) {
                    continue
                }
                seen[FILENAME SUBSEP name] = 1
                if (header !~ ("[^A-Z0-9_]" name "[^A-Z0-9_]")) {
                    printf "%s:%d: reads %s, which its header does not name\n", FILENAME, FNR, name
                }
            }
        }
    ' "${env_scripts[@]}"
)
log "check 13: a script's header names every variable it reads ($n unnamed)"

if [[ "$fail" -ne 0 ]]; then
    log "DOCS GATE FAILED"
    exit 1
fi
log "docs gate PASSED"

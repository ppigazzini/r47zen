#!/bin/bash
# Publish a GitHub release in GitHub's order: a new release is created as a
# draft, its files are uploaded, and only then is it published, so no reader
# ever sees it published without them, and a failed upload leaves an
# unpublished draft. An existing release, a dev rebuild of the same pair or a
# production re-cut, takes the new title, notes, and target, then the files,
# then is published if it was still a draft: a draft a failed run left creates
# its tag at the target when it is published, and GitHub ignores the target of
# a release whose tag exists.
#
# Usage: publish_github_release.sh --repo <owner/name> --tag <tag>
#            --title <title> --target <sha> --notes-file <file>
#            (--prerelease | --release) [--clobber] -- <file>...
#
# --prerelease publishes a prerelease never marked latest; --release a release
# marked latest. --clobber replaces a file of the same name on a published
# release; without it an existing name fails the upload. A draft's files are
# always replaced: no reader saw them, and a rerun of a failed upload finds the
# files it uploaded before the failure. Every file must exist before gh is
# called.
#
# Exit status: 0 published; 1 a missing file or a gh failure; 2 usage.

set -Eeuo pipefail

usage() {
    echo "usage: $0 --repo <owner/name> --tag <tag> --title <title> --target <sha>" \
        "--notes-file <file> (--prerelease | --release) [--clobber] -- <file>..." >&2
    exit 2
}

repo="" tag="" title="" target="" notes="" kind="" clobber=()
while [[ $# -gt 0 ]]; do
    case "$1" in
        --repo | --tag | --title | --target | --notes-file)
            [[ $# -ge 2 ]] || usage
            case "$1" in
                --repo) repo="$2" ;;
                --tag) tag="$2" ;;
                --title) title="$2" ;;
                --target) target="$2" ;;
                --notes-file) notes="$2" ;;
            esac
            shift 2
            ;;
        --prerelease | --release)
            kind="${1#--}"
            shift
            ;;
        --clobber)
            clobber=(--clobber)
            shift
            ;;
        --)
            shift
            break
            ;;
        *) usage ;;
    esac
done
[[ -n "$repo" && -n "$tag" && -n "$title" && -n "$target" && -n "$notes" && -n "$kind" && $# -gt 0 ]] ||
    usage

for file in "$notes" "$@"; do
    [[ -f "$file" ]] || {
        echo "No file at $file; publishing nothing." >&2
        exit 1
    }
done

if [[ "$kind" == prerelease ]]; then
    shape=(--prerelease)
    latest=(--latest=false)
else
    shape=(--prerelease=false)
    latest=(--latest)
fi

if draft="$(gh release view "$tag" --repo "$repo" --json isDraft --jq .isDraft 2>/dev/null)"; then
    gh release edit "$tag" --repo "$repo" --target "$target" --title "$title" \
        --notes-file "$notes" "${shape[@]}"
    if [[ "$draft" == true ]]; then
        clobber=(--clobber)
    fi
else
    gh release create "$tag" --repo "$repo" --draft --target "$target" --title "$title" \
        --notes-file "$notes" "${shape[@]}"
fi
gh release upload "$tag" --repo "$repo" "${clobber[@]}" -- "$@"
# GitHub marks no draft latest, so latest is set as the release is published.
gh release edit "$tag" --repo "$repo" --draft=false "${latest[@]}"

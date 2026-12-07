#!/bin/bash

# The words that state what this tree was rather than what it is, which
# android/docs/dev/10-writing.md bars from pages and comments: the before and
# after belongs in the commit message, which nothing here reads.
# scripts/docs/run_docs_lint.sh (check 12) sources this file.
#
# Narrow on purpose, as valgebra's list is: "no longer" also states a rule a
# reader applies to a run, a key no longer held, and a list that refused it
# would be a list nobody could keep. The rule is wider than the list; a reader
# applies the rest.
#
# Each entry is a PCRE, matched case-insensitively as a whole word or phrase.

HISTORY_WORDS=(
    'previously' 'formerly' 'historically' 'originally' 'used to'
    'at one point' 'in the past' 'back then' 'before this change'
    'this was fixed in' 'the old behaviou?r' 'we had' 'until now' 'was tried'
    'went red' 'former' 'were retired'
)

# Print the one PCRE that matches any entry.
history_words_re() {
    local IFS='|'
    printf '(?i)\\b(?:%s)\\b' "${HISTORY_WORDS[*]}"
}

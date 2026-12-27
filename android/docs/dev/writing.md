# Writing

The rules for everything this repo writes for a reader: the **doc pages**, the
**code comments**, and the **commit messages**. One set of rules first, because
all three fail the same way, then what is specific to each.

Read this before writing any of the three.

## The rules

These hold for a page, a comment, and a commit body alike.

**State the page contract first.** Open with the shortest accurate statement of
what the page covers. "This page explains how the Android build stages the
native core and produces the debug APK" is a contract. "This page was rewritten
from an older template" is archaeology.

**Use authoritative mood.** Say what the repo does, requires, or guarantees.
Prefer short declarative sentences over narration.

**Name the owner and the invariant, not just the mechanism.** Say which file and
symbol owns the behavior and what must stay true about it.
"`resolve_runtime_font_path` finds a font" is accurate and useless. The fact a
reader needs is that it searches `res/fonts` first and that `res/fonts` is
git-ignored, so the font a contract derives from is whatever the last sync
hydrated.

**A contract without a named verification surface is a wish.** Every documented
contract names the test, fixture, script, or CI lane that locks it. Do not leave
a contract documented without saying what proves it.

**Never copy a fact a file already states. Cite the file, or gate the copy.** A
copy of machine-readable state is a claim with a shelf life measured in commits.
Quote the file, or make a gate own the number.

**Never pin a number the repo computes.** Version counts, pass counts, ABI
lists, SDK levels that Gradle already declares. Quote the command and let the
reader run it. Where a number *is* deliberately pinned as a golden, say which
deriver regenerates it.

**A freshness guard is not an oracle.** A golden that re-derives from live
inputs proves only that it is a faithful re-derivation;
[tests-and-contracts.md](tests-and-contracts.md#python-contract-suite)
owns why that is circular and which tests are the correctness oracle. Say so on
any page that describes a freshness guard, name the oracle, and never document a
re-bless as a fix.

**Separate canonical sources from staged sources.** This repo's sharpest
documentation trap. Root `src/c47/`, `dep/`, and the Meson files are canonical;
`android/.staged-native/cpp` is a build-only copy with different paths
([build-and-source-layout.md](build-and-source-layout.md#canonical-versus-staged-native-inputs)).
Never tell a reader to edit the staged tree when the real source is at the
repo root, and never cite a staged path as though it were upstream.

**Separate upstream fact from local decision.** "Upstream hydrates `res/fonts`"
is checkable against a commit. "This lane gates hard because X" is a choice
someone must be able to revisit. Blur them and a reader cannot tell which they
are allowed to change.

**Describe a gap as a gap, never as a design.** Framing a hole as a scope
decision is what keeps it alive: nobody fixes a design. If something is missing,
say missing, and say what it costs.

**State the limit.** Anything that omits its own boundary invites over-trust.
`assembleDebug` and `:app:compileDebugKotlin` do not run lint. Say what the
thing does *not* cover.

**Be explicit about uncertainty.** If something was not built, run, or tested in
the current workspace, say so. Say which claims are measured, which are read
from the source, and which are inferred. Explicit uncertainty beats plausible
filler.

**Verify against the live tree, not memory.** A note, a remembered path, or an
earlier session's summary is a claim to check: read the file, run the command,
or sync. When a local note and upstream disagree, upstream wins.

**No history outside the commit.** "Used to be X", "fixed in Y", and
"previously a stub" are out of date the day after and tell a reader nothing
about what is in front of them. The before and after belongs in the commit
message; check 12 of [the gates](#the-gates) refuses a narrow list of the words.

**Say what a private note's ID stands for.** A working note no reader has, an
audit, a plan, a review, names its rows, reviewers, and decisions with short
IDs. In a page, a comment, or a commit message such an ID points at content
only its author can see, and a newcomer cannot look it up. Write the fact the ID
labels, never the label: not a tag in parentheses after the sentence, but the
sentence.

**Never rationalize a defect into a convention.** When you find yourself
explaining why the odd thing is fine, check whether it is. Written down as
behavior, the mask becomes the spec and the bug underneath it is permanent.

**One example beats three paragraphs**, and **pair every prohibition with an
alternative**. A reader told only "do not" is stuck.

**Cut anything that does not help implement or verify.** Length is not
thoroughness; it is where rot hides.

## Doc pages

`README.md` is the index; GitHub renders it for the folder and the site serves
it as its home page, so it is what a reader lands on either way. Its "Read In
Order" list goes by **reading order**, not importance, in the sections the
site's nav shows, a `###` heading over each: a contributor works down from the
project boundary into the build, through the app, its shell and native core, to
the runtime, then CI and the tests, the maintenance procedures, and the
references. A page goes in the section a reader looking for its subject opens. A
page's file name is its subject, with no ordinal, and the files sit flat in
`android/docs/dev/`, so a page added between two others renames none, and a page
moves to another section without a rename. Prose names a page by its subject,
"the CI page", or links it; renaming a page means updating every inbound link in
the same commit.

The pages are also a site, <https://ppigazzini.github.io/r47zen/docs/>, which
zensical builds from `android/mkdocs.yml`: a nav in the README's sections and
order, and `llms.txt` and `llms-full.txt` for a language model.
`test_docs_site_contract.py` holds the nav and the `llms.txt` sections to the
README's list, section for section, page for page, and description for
description, after an `llms.txt` section "Start here" that holds the README, so
a page or a section added, moved, or renamed edits all three in one commit. The
Docs Lint lane builds the site with `--strict` on every push, which fails a link
or an anchor that leads nowhere, a page the nav leaves out, and a link out of
`android/docs/dev/`, which the site cannot follow: a page links a file elsewhere
in the repository by its GitHub URL, or names its path in a code span.

This repo has two documentation audiences and they do not mix on one page.
`android/docs/dev/` is maintainer-facing. `README.md` and the in-app strings
under `android/app/src/main` are project-facing or user-facing. Keep user-facing
docs free of issue shorthand and internal archaeology.

Each page owns one subject and opens with its contract. Anything a reader could
get from a vendor manual belongs in
[official-references.md](official-references.md) as a link.

Two repositories are in scope and they are not the same thing. The upstream C47
core, hosted at the repository configured in `upstream.source`, is the product;
this repo is the Android shell, build pipeline, and maintainer overlay around
it. That GitLab path still uses the older `c43` repository name. Say which one a
sentence is about.

**ASCII by default.** Use Unicode only where the documented UI or product
surface actually requires it. Do not draw ASCII-art boxes; use a mermaid graph
when a visual helps a pipeline, lane split, or ownership handoff.

**American spelling**, in pages, comments, identifiers, and commit messages
alike: `color`, `behavior`, `center`, `gray`, `license`, `canceled`, `labeled`,
and the `-ize` / `-ization` forms. One spelling gives a reader one form to read
and a search one form to find. A quotation keeps the spelling of what it quotes:
put it in a "quoted span" or a `code span`. Check 8 of the [docs
gate](#the-gates) and `scripts/docs/check_commit_message.sh` hold the rule
against the list in `scripts/lib/american_spelling.sh`; a British form that list
does not name passes both.

**Never send a reader to a maintainer-local file for a fact.** Git-ignored
files are dead for every reader but their author: a fresh clone does not have
them. Never rest a claim on content only its author can see (AGENTS.md
non-negotiable 2).

`../../../AGENTS.md` is the committed agent contract and the short form of these
pages: the commands, the traps, the definition of done, and each rule in a line
or two with a link to the page that owns it, which check 5 of
[the gates](#the-gates) holds. The owning page carries the rule's reasons,
limits, and examples; AGENTS.md carries none of them. When the
two disagree the page is right and AGENTS.md is the bug, so a change to a rule
edits both in one commit.

### Hot and cold

These pages do not age alike, and treating them the same is why they rot. A page
is **hot** when it describes something that moves, **cold** when what it
describes barely moves, and **warm** between: what it describes moves seldom,
but a move makes it wrong at once. How often a page moved,
`git rev-list --count --since=<date> HEAD -- <page>`, is the measure; each row
says what dates the page.

**Change hot code, re-read its page in the same commit.** Not "later": a doc is
wrong from the moment the change lands, and nobody knows which claim broke
better than the person who broke it. A source file's page is the one the
[source zones table](project-and-upstream.md#source-zones) names.

| page | owns | temperature |
|---|---|---|
| [README.md](README.md) | the page index, its sections, and the reading order | cold - only a page added, removed, retitled, or moved to another section edits it, and check 11 holds it to the pages |
| [project-and-upstream.md](project-and-upstream.md) | what this repo owns, what upstream owns, where the overlay boundary sits, where new work goes | warm - tracks upstream; a file added outside a directory row, or moved, edits its zone table |
| [build-and-source-layout.md](build-and-source-layout.md) | build entry points, ownership boundaries, staged inputs, compile flow | hot - each build, staging, and sync script it names |
| [kotlin-shell-architecture.md](kotlin-shell-architecture.md) | lifecycle, helper ownership, storage, settings, and input flow | hot - each controller, screen, setting, and package rule it names |
| [upstream-interface-surfaces.md](upstream-interface-surfaces.md) | the interface from the Android shell into upstream-owned runtime behavior | hot - tracks upstream; each core symbol the glue calls |
| [native-core-and-jni.md](native-core-and-jni.md) | CMake, JNI registration, HAL seams, SAF bridge, native packaging | hot - each glue file, CMake flag, and JNI entry it names |
| [ui-rendering-and-gtk-mapping.md](ui-rendering-and-gtk-mapping.md) | logical canvas, LCD projection, keypad geometry, renderer rules | warm - tracks upstream; its geometry and label rules derive from upstream's fonts, tables, and captions |
| [runtime-hot-paths.md](runtime-hot-paths.md) | the calculator thread and its rule, the main hot loops, redraw paths | warm - a hot path seldom moves, and a moved one makes the page wrong |
| [ci-and-release-workflow.md](ci-and-release-workflow.md) | every workflow and composite action, a table of each one's jobs, the lane split, release gating, the release environments, the Pages site, artifacts, `dependabot.yml`, local reproduction | hot - every job of every workflow, which `test_ci_page_jobs_contract.py` holds to the tables |
| [tests-and-contracts.md](tests-and-contracts.md) | verification surfaces, contract owners, focused suites, rerun lanes | hot - each contract, harness, and test file it names; check 7 fails a contract or test source it leaves out |
| [official-references.md](official-references.md) | external links | warm - tracks pages outside this repo, which move with no commit here |
| this page | the rules, the version rules, and the gates | cold for the rules; hot for [the gates](#the-gates), which track `scripts/docs/run_docs_lint.sh` and `.pre-commit-config.yaml` |
| [reviewing-a-change.md](reviewing-a-change.md) | the four checks for a change that crosses a seam, and where each seam's inventory lives | cold |
| [cutting-a-release.md](cutting-a-release.md) | the ordered release procedure, the refusals and their recovery, re-releasing a past build | warm - tracks `android-release.yml`, whose inputs and refusals it walks |

The rows that track upstream describe a tree **this repo does not control**. No
tracked file pins an upstream commit: CI resolves the newest commit on every
run, so those pages rot when upstream moves and nothing here changed. Re-read
them on an upstream sync, not only on a local change.

Cold does not mean unowned. It means the claim outlives a release, so when it
*is* wrong it has usually been wrong for a long time.

## Code comments

This repo's own code is Kotlin, C, shell, and Python. The rules above hold, plus
these.

**Imperative mood for what code does, declarative for what must hold.** A
comment on what a function or step does leads with a verb: "Resolve the
upstream commit", not "Returns the commit" or "This function resolves...". A
comment on an invariant states it, as the example below does. Either way it
speaks to the reader, not about the author.

**Write only the constraint the code cannot show.** Never restate the next line.
Never say where the code came from, or why your change is right: that is the
commit message's job, and it is noise the moment the change merges. If the line
reads plainly, say nothing.

**Name the invariant and what breaks without it.**

```sh
# Lint only repo-owned shell scripts; the vendored android/gradlew wrapper
# is Gradle-generated and not maintained here.
```

That comment survives a refactor. "Filter the scripts" does not.

**Say why code is absent when the absence is deliberate.** The reader cannot see
a check that is not there.

**Cite upstream as `file:line` only against a resolved commit.** Upstream moves
without a commit here, so a bare line number is stale on arrival.

**Keep Kotlin declarations, JNI signatures, and native implementations
aligned**, and say so at the seam. A comment on one side of a JNI boundary that
contradicts the other side is worse than none.

## Commit messages

The commit is the durable record of *why*, and the only place history belongs.

- Conventional subject, imperative, <= 72 chars: `type(scope): summary`. The
  scope is a **single token**: `fix(sync)`, never `fix(upstream sync)`. The
  type is a Conventional Commits type; `scripts/docs/check_commit_message.sh`
  holds the list.
- Blank line, then a body wrapped at **80 columns** with real newlines.
- The body carries the **evidence**: the command that ran, its output, and its
  exit code, not "should work".
- Say what changed and why. The what-it-replaced belongs here, never in a doc or
  a comment.
- **Never add a `Co-Authored-By` trailer** or any co-author or agent
  attribution. This overrides any default tooling guidance.
- A commit whose lockfile moves a locked action to another repository carries
  one line `Action-Identity-Moved: owner/repo` per move, after its author
  checked the new repository; without it `check_actions_lock_identity.sh`
  fails the push ([CI and release workflow](ci-and-release-workflow.md#actions-lockfile)).
- **Never point a commit body at a maintainer-local file, or cite one of its
  IDs.** It is git-ignored, so the reference is dead for every reader but its
  author. Carry the evidence itself in the body instead.
- A commit that changes a number a doc pins changes the doc too, in the same
  commit.
- A commit that re-blesses a golden names the upstream commit that moved it and
  root-causes the drift. Regenerating without that is laundering.

## Version numbers

A version is a claim a reader acts on: Android and Play order builds by the
version code alone, and a person reads the version.
`scripts/android/check_release_version.sh` holds the mechanical half of these
rules ([the gates](#the-gates)); the release procedure is
[cutting-a-release.md](cutting-a-release.md).

- **SemVer 2.0.0, and every release gets its own version.** A production
  version is a plain `major.minor.patch`, no suffix. A firmware-only release
  gets a new one too: "Any modifications MUST be released as a new version"
  (SemVer item 3). SemVer owns the format and the sort order. The MINOR and
  PATCH rules below are this repo's decision: SemVer item 4 leaves a `0.y.z`
  version free, and items 6 and 7 bind a version from `1.0.0` on.
- **A feature in app code since the previous release: MINOR, PATCH reset to
  0.** App code is `android/app/src/main/`, what this repo ships in the APK.
  A feature is a commit that touches it and whose
  [commit](#commit-messages) type is `feat`, or that carries a `!` after its
  type or scope (`fix(settings)!:`), Conventional Commits' mark of a breaking
  change. Such a commit takes `0.1.14` to `0.2.0`; a MAJOR step (`1.0.0`) also
  passes. A subject with no type counts as a feature, so a commit the check
  cannot read never passes as a fix. The check reads the subject's `!` and
  not a `BREAKING CHANGE:` footer, and it never requires MAJOR: from `1.0.0`
  on, SemVer item 8 makes a breaking change a MAJOR step, a rule the check
  does not yet hold.
- **Anything else: PATCH.** A release whose app code changed by `fix`,
  `refactor`, and the other types alone, or that changes only the upstream
  firmware, CI, the build, tests, or docs, takes `0.1.13` to `0.1.14`. So
  does a release whose feature was reverted before it: the net change to app
  code decides whether it changed at all.
- **From a pre-release, drop the suffix.** SemVer sorts
  `0.1.13-signed.2026102901` before the plain `0.1.13`, so the PATCH step from
  it is `0.1.13` and the MINOR step `0.2.0`, as npm semver's `inc()` steps.
- **`android/r47-defaults.properties` names the next release**, not the last
  one: `R47_DEFAULT_ANDROID_VERSION_CODE`, the previous code plus one, and
  `R47_DEFAULT_ANDROID_VERSION_NAME`. Right after a release, a commit opens
  the next numbers (`chore(release): open 0.1.14 (11)` after 0.1.13 with code
  10), and a feature in app code moves a pending PATCH step to the MINOR
  step. The release form confirms both numbers; it never invents them.
- **A dev build is a pre-release of the next version**,
  `<version>-<run>.<attempt>`: `0.1.14-53.1` sorts after `0.1.13` and before
  `0.1.14`. The `-` already makes it a pre-release, so it carries no label.
- **A published file name puts the version first**,
  `r47zen_<version>_<upstream8>_<android8>.<ext>`. `_` separates the fields:
  SemVer identifiers allow only `[0-9A-Za-z-]`, so a reader takes the version
  field exactly, where `r47zen-0.1.13-d8f0c932` would read as a pre-release.
  [ci-and-release-workflow.md](ci-and-release-workflow.md#artifacts-and-logs)
  lists every name.

## The gates

The mechanical checks:

- `pre-commit` runs the hooks `.pre-commit-config.yaml` declares; that file is
  the list. Besides formatting and linting it runs
  `scripts/android/run_workflow_contracts.sh`, the host CI contracts that
  `android-ci.yml` also runs in `python-contracts`, whose result `ci-required`
  checks, and `linux-ci.yml` in `host-workload-regressions`. A run whose release
  gate skips the test lane skips them in `android-ci.yml`.
- `scripts/upstream-sync/upstream.sh verify-source-policy` fails when the
  tracked `upstream.source` regains an `upstream_commit` pin. `pre-commit` runs
  it on any change to that file.
- `scripts/upstream-sync/upstream.sh verify-restore-boundary` fails when a
  tracked root entry is missing from the restore set, or when the set would
  re-own an upstream root surface, and when git cannot list the tracked files.
  `pre-commit` runs it on every commit, and `run_upstream_sync_contract.sh`
  proves each refusal.
- `bash ./scripts/r47_contracts/run_contract_suite.sh` runs `ruff`, `ty`, and
  the Python contract suite that locks the derived geometry, layout, and font
  goldens.
- `uv run --locked --only-group docs zensical build --strict -f
  android/mkdocs.yml` builds the pages as the site and fails a link or an
  anchor that leads nowhere, a page the nav leaves out, and a link out of
  `android/docs/dev/`; the Docs Lint lane runs it on every push.
- `cd android && ./gradlew lint` is mandatory when Kotlin, manifest, resource,
  or Android Gradle surfaces change.
- `bash scripts/android/check_native_format.sh` holds the native glue and the
  host C under `scripts/` to the glue's `.clang-format`; `--fix` formats them. `bash
  scripts/android/run_native_clang_tidy.sh` fails on any finding of the
  checks `.clang-tidy` enables, the clang static analyzer, most of bugprone,
  `cert-err33-c`'s unchecked returns, and
  `readability-suspicious-call-argument`'s swapped arguments, after a native
  build, with the program-load test bridge compiled in. Both need the Android
  SDK and run in CI's Android build job. The format check is also the
  `native-format` pre-commit hook, on a commit that touches either; with no NDK
  on the machine the hook skips with a message. clang-tidy needs a build, so it
  stays out of pre-commit.
- `bash scripts/android/run_detekt.sh` holds the Kotlin sources to detekt's
  default rule set (function and class size, complexity, magic numbers, unused
  code, and the rest) and to the reflection ban `android/app/detekt.yml` adds,
  with type resolution, so the rules that need types run,
  against per-variant baselines that only shrink: a new finding fails, and so
  does a baseline entry the code no longer has, so a fix removes its entry in
  the same commit. Adding an entry by hand is a decision a reviewer sees in
  the diff, never a way to pass.
- `scripts/android/check_release_version.sh` holds the
  [version rules](#version-numbers) against the previous production release:
  the release lane's `resolve-release-inputs` refuses a version that breaks
  them, and `android-ci`'s `upstream-release-gate` warns on every run.
  `scripts/android/run_version_naming_contract.sh` proves it on a seeded
  repository. It reads the paths a commit touches and the type its subject
  claims, not what the change does: a feature committed as `fix` takes the
  PATCH step, and only review catches it.
- `scripts/docs/check_commit_message.sh` holds the mechanical half of the
  [commit rules](#commit-messages): the subject shape and length, the blank
  second line, the body width, no co-author or agent attribution, no British
  spelling outside a code or quoted span, and no private tracker ID that
  `scripts/lib/private_tags.sh` lists. It is an opt-in `commit-msg`
  hook that a plain `pre-commit install` leaves off;
  `pre-commit install --hook-type commit-msg` turns it on, and
  `--range origin/main..HEAD` checks commits already made, and exits 2, could
  not check, on a range git cannot read or one with no commit in it. The Docs
  Lint workflow runs it on every commit a push or pull request adds, skipping
  those Dependabot wrote; its header says how a push's range is read.
  `scripts/android/run_commit_message_contract.sh` proves it on seeded
  messages. It cannot tell whether a subject is imperative or a body carries
  evidence, and it knows agent attribution only as a `Co-authored-by:` line,
  `noreply@anthropic.com`, or `Generated with [Claude Code]`; another tool's
  footer passes.

`bash ./scripts/docs/run_docs_lint.sh` (pre-commit hook `docs-lint`, CI lane
`Docs Lint`) gates the prose. It needs no upstream clone and no toolchain, so it
runs in seconds on every pull request and on every push to `main` or
`github_ci`, and it settles these mechanical rot classes:

1. a dead internal link, resolved relative to the linking file's own directory,
   an inline link with or without a title and a reference definition alike, and
   a run that read no link at all,
2. a `scripts/...`, `.github/...`, or `android/...` path, in prose, a code span,
   a command, or a fenced block, that the tracked tree does not hold - a bare
   filename is **not** checked, so write the path if you want the gate to hold
   it; a git-ignored path (the staged tree, build outputs) is skipped because a
   clean checkout lacks it by design; and an ellipsis (`scripts/...`), a glob,
   or a variable marks a shape, not a file. A path inside parentheses counts,
   and so does a lowercase page name in a code span, `tests-and-contracts.md`,
   resolved against this directory,
3. a non-ASCII byte in a tracked doc, save the one documented placeholder
   codepoint U+00B7 that the keypad legend pages carry on purpose,
4. a pointer to a file with an extension in the maintainer-local tree that
   AGENTS.md names - citing a file inside it rests a claim on content no other
   reader has; a name with no extension passes,
5. a missing `AGENTS.md` or `CLAUDE.md`, or a `CLAUDE.md` whose `@AGENTS.md`
   import is backticked, fenced, or gone - that one line carries the whole
   contract, for the reason
   [official references](official-references.md#agent-instructions) gives; and an item of an `AGENTS.md` rule list, its non-negotiables,
   verification discipline, surprising facts, and definition of done, that
   links no page, or such a list it reads as empty,
6. a `page.md#anchor` or `#anchor` link whose anchor matches no heading of the
   target page, slugged as GitHub slugs it - a retitled heading otherwise lands
   the reader at the top of the page with no error; a run that read no anchored
   link fails,
7. a member of a set a page inventories that the page does not name: a file in
   `r47zen/glue_sources.txt` on
   [native-core-and-jni.md](native-core-and-jni.md), a workflow or
   composite action on
   [ci-and-release-workflow.md](ci-and-release-workflow.md), a host CI
   contract, a contract suite module, or a Kotlin test source on
   [tests-and-contracts.md](tests-and-contracts.md), a `.kt` name the
   tests page gives that no tracked file has, and a check of this lint the list below does
   not number in order. It reads each set from the
   file that defines it, and it checks that the page names the member as a
   whole word, so a longer name that contains it does not count, not that the
   page says anything true about it,
8. a British spelling that `scripts/lib/american_spelling.sh` lists, in any
   tracked text file. A source file is read whole. In markdown a fenced block,
   a code span, and a quoted span are skipped, since a quotation keeps the
   spelling of what it quotes. `COPYING` is skipped as the license verbatim,
   `scripts/r47_contracts/data/schemas/` as copies of published schemas, and
   `scripts/lib/american_spelling.sh` because it names every banned form. A
   span is read one line at a time, so keep a quoted British form
   and its quotation marks on one line. A self-test proves the matcher on
   seeded lines first,
9. a private tracker ID that `scripts/lib/private_tags.sh` lists, in any
   tracked text file read whole: an ID in a code span is still a citation.
   `scripts/lib/private_tags.sh` is skipped because it names every shape. It
   knows the shapes, not the content: an ID of another shape passes. A
   self-test proves the matcher on seeded lines first, this repo's look-alikes
   (`c47`, `C17`, a fixture's `S1`, a version's `M2`) included,
10. a source file the
   [source zones table](project-and-upstream.md#source-zones) does not give
   exactly one page: a tracked file under the Kotlin or native main tree,
   `scripts/`, or `.github/` that no row owns, one two rows own at the same
   rank, an entry that owns no file, a row it cannot read, and a table it reads
   as empty. It checks which page owns a file, not that the page describes it.
11. a page under `android/docs/dev/` that the dev README's "Read In Order" list,
   for every page but the README, or the [temperature table](#hot-and-cold),
   for every page, names other than once; a row of either that names no page; a
   temperature that is not hot, warm, or cold; and a list it reads as empty. It
   checks that a page has a temperature, not that the temperature is right.
12. a word that states what this tree was, from the narrow list in
   `scripts/lib/history_words.sh`, in any tracked text file but the license
   texts, `COPYING` and the `gpl-2.0.txt` and `lgpl-3.0.txt` GMP's release
   carries, the schema copies check 8 skips, and the list itself, and in
   markdown outside fenced blocks, code spans, and quoted spans. Commit messages
   are not read: the before and after belongs there. The list leaves out "no
   longer", which also states rules, so a reader applies the rest of the rule. A
   self-test proves the matcher on seeded lines first.
13. an `R47_*` variable a script under `scripts/` reads with a default, as
   `${R47_X:-...}` or `${R47_X-}`, that the script's header, the comment block
   above its first command, does not name. A name under `R47_DEFAULT_` is read
   from `android/r47-defaults.properties`, which
   [build and source layout](build-and-source-layout.md#checked-in-defaults) owns. A variable read
   bare, with no default, is not seen.

It exits 1 on any of these and 2 when it could not run, as in a directory that
is not a git checkout, where it reads no markdown.
`scripts/android/run_docs_lint_contract.sh` seeds one failure per check into a
copy of the tracked tree and requires each to fail with its own report, the
clean copy to pass, and a copy without git to exit 2.

External links are not in it: a page outside this repo moves with no commit
here, so `scripts/docs/check_external_links.sh` checks every one weekly in the
`Docs Lint` workflow. It fails only on a 404, a 410, or a host that does not
resolve, on a first try and again a minute after the pass; any other
non-success, a link dead on the first try only included, prints as unjudged
and passes, so another site's outage does not turn it red. A URI a doc quotes
as a value a tool reads, such as an attestation predicate type, serves no
page: add it to the script's `NOT_A_PAGE` list. The check skips each entry,
and fails on one that no tracked markdown quotes any more. It cannot tell
whether the page still says what the doc cites it for.

**No gate can tell you a sentence is false.** A fluent, technical, invented
rationale parses, links, and pins nothing, and survives review precisely because
it reads like someone checked. No grep finds that; only reading does. The gate
buys the mechanical half so review can spend its attention on the half that
needs a reader.

That is the failure mode to write against: prose here is accurate when written
and rots where the thing under it moves, especially upstream, which moves
without asking. Every sentence is a claim with a shelf life, so prefer the claim
that stays true: name the owner and the invariant, cite the file, and point at
the command for the number.

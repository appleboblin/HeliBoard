# AGENTS.md: appleboblin/HeliBoard

This is the owner's fork of [HeliBoard](https://github.com/HeliBorg/HeliBoard): one keyboard app for English and Zhuyin. The Zhuyin engine is `appleboblin/zhuyin-engine` (`~/github/zhuyin-engine`), checked out as the `zhuyin-engine` submodule. The fork's own code is in `app/src/main/java/helium314/keyboard/latin/zhuyin/`.

The plans, and the issues that span both code repos, live in the owner's planning repo, `appleboblin/zhuyin-keyboard` (`~/github/zhuyin-keyboard`). Before design work, read `docs/heliboard/PLAN.md` and `SPEC.md` there, along with its `GLOSSARY.md` for the words to use and its `docs/adr/`. ADR-0003 says how Zhuyin code reaches upstream's `InputLogic`: through the field port and named lifecycle events, not new hooks. Day-to-day bugs and tasks for the keyboard are issues in this repo.

## Upstream

- Never open PRs, issues or comments on `HeliBorg/HeliBoard`. Its `AI_USAGE.md` prohibits AI-generated PRs and issues. Anything offered upstream is written by the owner.
- **Stay mergeable.** Upstream changes often, and every edit to an upstream file can conflict on each merge. Put new code in new files, keep edits to upstream files to a few lines in a few places, and leave upstream's own files (`AI_USAGE.md`, `CONTRIBUTING.md`, `fastlane/`) as they are. The workflows are the exception: they're set up for the fork's CI (below).
- New source files carry an SPDX header like upstream's: `// SPDX-License-Identifier: GPL-3.0-only`. Code brought in from zhuyin-engine keeps its Apache-2.0 header.

### Branches

- `zhuyin`: the default branch. All work lands here through PRs.
- `main`: an exact copy of upstream's `main`. It only moves by syncing with upstream.

### Merging upstream

At each upstream release tag (`git tag --sort=-creatordate`), roughly every one or two months:

1. `gh repo sync appleboblin/HeliBoard --branch main`, then `git fetch --all --tags`. The sync fast-forwards only, so it fails loudly if `main` ever gained a commit of its own.
2. Branch `upstream-<tag>` from `zhuyin` and `git merge <tag>`. Resolve conflicts in favour of upstream's code with our changes reapplied on top.
3. Build and run the tests (below), then open a PR into `zhuyin` that lists each conflict and how it was resolved.
4. The owner merges it with **"Create a merge commit"**. This is the one kind of PR that isn't squash-merged: squashing drops upstream's history, and the next merge then conflicts on everything again.

The `upstream` remote (`HeliBorg/HeliBoard`) is fetch-only; its push URL is set to `DISABLED`.

## Building and testing

- After cloning, run `git submodule update --init` so the engine is there; the build won't find it otherwise.
- `nix develop` gives the toolchain:
  - JDK 17 as `JAVA_HOME`, for the build;
  - JDK 21 as `JAVA21_HOME`, for the unit tests;
  - the Android SDK with platform 37, build-tools and NDK 28.
- `./gradlew assembleDebug` puts the APK in `app/build/outputs/apk/debug/`. Its package is `helium314.keyboard.debug`, so it installs alongside the official HeliBoard.
- `./gradlew -Dorg.gradle.java.home=$JAVA21_HOME :app:testDebugUnitTest` runs the unit tests. They need Java 21 because Robolectric is pinned to Android SDK 36. Add `--tests "helium314.keyboard.latin.zhuyin.*" --tests "*Zhuyin*"` to run only the Zhuyin tests.
- Keyboard changes are also run on the emulator or the phone before review, not only unit-tested.
- CI runs on every PR into `zhuyin` (`.github/workflows/build-test-auto.yml`): it checks out the engine submodule and runs `:app:testRunTestsUnitTest`, which skips the tests upstream marks as known to fail, and leaves out `XLinkTest`, which only checks upstream's web links. A PR needs it green. The engine's own tests run in the zhuyin-engine repo's CI.

## Working agreement

- Don't assume how something should look or work: ask.
- Before a design or architecture change, propose 2–3 options with trade-offs and a recommendation. Nothing is final until the owner approves.
- Never run `adb` commands that change the owner's phone (install, push, settings) unless the owner asks for that run. Reading logs is fine when asked.

## Git workflow

- Never commit or push to `main` or `zhuyin` directly. Every change goes through a pull request into `zhuyin`, on a branch named for it in kebab case, e.g. `zhuyin-layout`: `gh pr create --repo appleboblin/HeliBoard --base zhuyin`. Pushing the branch is fine when asked.
- Never run force pushes or history rewrites (`reset --hard`, `rebase`, `commit --amend`, `filter-*`), or commands that throw away uncommitted work (`clean -f`, `checkout -f`/`--`, `restore`). Print the exact command for the owner to run and say why it's needed.

## Commit and PR style

Write for someone who knows the keyboard but hasn't read the plans or the code.

- PRs are squash-merged (except upstream merges, above). The PR title and description become the commit message, and GitHub adds "(#N)" to the title, so the owner can merge on GitHub without editing anything.
- PR title: a short, plain summary of what changed, e.g. "Add the Zhuyin layout".
- PR description: a few short bullets, one per change, saying what changed and why in plain words. Say what was tested and what wasn't. No headings, no diff blocks: GitHub already shows the changes.
- When more than one model built or fixed a PR, one bullet in its description says so in plain words, followed by what each one changed, e.g. "Built by DeepSeek V4.1 Flash from issue #2; reviewed and fixed by Claude Opus 5.5". Add your own bullets; another model's bullets stay as it wrote them, apart from facts that have gone stale.
- Commits on the branch follow the same style: a short summary line and an optional bullet body, then the credit lines below.

## Credit lines

Every model that worked on a PR signs it with its own credit line, using its own model name and the address of the tool running it:

| Tool        | Address                 |
| ----------- | ----------------------- |
| Claude Code | `noreply@anthropic.com` |
| OpenCode    | `noreply@opencode.ai`   |

Running in a tool that isn't listed? Ask the owner for its address and add a row here in the same PR.

| You…                                                                   | Your line, at the end of…                        |
| ---------------------------------------------------------------------- | ------------------------------------------------ |
| wrote or changed files in a commit, including fixes a review asked for | that commit: `Co-Authored-By: <model> <address>` |
| posted a comment on a PR or issue: a review, a follow-up, a reply      | that comment: `Reviewed-by: <model> <address>`   |

e.g. `Co-Authored-By: DeepSeek V4.1 Flash 1017 <noreply@opencode.ai>`, `Reviewed-by: Claude Opus 5.5 <noreply@anthropic.com>`. When several models wrote a commit, it ends with one `Co-Authored-By:` line per model. A credit line belongs to the model it names: you write and change your own, and other models' lines and comments stay exactly as they wrote them.

`Reviewed-by:` is how the owner tells which model said what in a PR's conversation, so it lives on comments only. The PR description carries no credit lines at all: it becomes the squash commit's message and ends with its last bullet, and GitHub adds the commits' `Co-Authored-By:` lines when it squashes. Naming the models in a bullet, as above, is plain text, not a credit line. A squash message written by hand (`gh pr merge --squash --subject … --body …`) ends with every `Co-Authored-By:` line from the branch's commits, because GitHub doesn't add them to a message passed this way.

Credit lines are the only sign-off: no "Generated with Claude Code" line and no `Claude-Session:` line.

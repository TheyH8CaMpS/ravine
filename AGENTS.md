# Ravine: rules for builders

Ravine is a personal Android TV home screen (a Kotlin and Jetpack Compose fork of Veil). `PROJECT.md` is the
source of truth: read its decisions log (section 3) and design language before changing anything.

## Project map

- `source/app/src/main/java/dev/veil/launcher/`: `data/` (feeds, network sources, caches), `state/` (screen state),
  `ui/` (Compose screens), `HomeButtonService.kt` (the Home-button helper)
- `source/app/src/test/java/dev/veil/launcher/`: unit tests; `preview/PreviewShots.kt` renders screens to PNGs
- `tools/`: the release-order script and its test, PowerShell helpers
- `docs/previews/`: reference images of the design

## How to work

- One issue, one branch, one PR, then stop. Branches: `feat/<issue>-<slug>`, `fix/<issue>-<slug>`,
  `chore/<issue>-<slug>`, from the latest `main`. Never merge.
- Make the smallest change that passes the issue's check. List anything else you notice in the PR.
- If the issue contradicts itself or needs a choice, add the `needs-owner` label, ask in a comment and stop.
- When a change sets lasting behaviour, add a decision row to `PROJECT.md` section 3, as that file asks.

## Checks

From `source/`:

- `./gradlew --no-daemon assembleRelease testReleaseUnitTest`
- Anything on screen: `./gradlew testDebugUnitTest --tests dev.veil.launcher.preview.PreviewShots -Ppreviews`

From the repository root: `python3 tools/test_release_order.py`

Report what you ran and what you could not run.

## Releases

A merge to `main` only builds. A release is published only by CI, from a commit whose message contains
`[release]` or a manual workflow run with the release box ticked. Builders never trigger a release.

## Devices

Never install a build on the reviewer's Android TV emulator or on the Shield, and never uninstall Ravine
from either. The reviewer runs the emulator check before merge for anything that changes what is on screen.

## Data and secrets

- No secrets in files, commits, PRs or logs. This repository is public.
- Courtside is reached only through its token-protected TV routes. Never print the token.
- AI-written notes are display only. They never decide scores, schedules, cards or wallpaper choice.

## PR report

What changed, checks run, device verification, then one line each:
New table / Migration / Secret / Dependency / Scheduled job (or "none").

# Contributing to the Freedom Offline AI SDK

Thank you for helping. The Freedom Offline AI SDK is built for people who need software that
works offline and respects their privacy; contributions that make it more
reliable on low-end phones and bad networks are especially welcome.

## Ways to help

- Report bugs and request features with the issue templates.
- Improve documentation and examples.
- Send pull requests: bug fixes, tests, performance, accessibility,
  translations.
- Security problems: **do not open an issue**; follow [SECURITY.md](SECURITY.md).

## Before you start

For anything bigger than a small fix, open an issue first so we can agree on
the approach. Keep pull requests focused on one change.

## Development setup

Requirements: JDK 21 (Gradle provisions it if missing), the Android SDK
(`ANDROID_HOME` or `local.properties` with `sdk.dir`), and macOS with Xcode 16+
for the iOS targets.

```bash
git clone https://github.com/NeoMambiOrg/freedom-offline-ai.git
cd freedom-offline-ai
./gradlew :offline-ai:allTests
```

To try a change inside an app, add `includeBuild("../freedom-offline-ai")` to
the app's `settings.gradle.kts` (IA Chat: build with
`-PfreedomOfflineAi.local=true`). Running models needs a real device: the
emulator and simulator are too slow for most of them.

## Pull request checklist

- The build and tests pass locally (`./gradlew :offline-ai:allTests`).
- New behaviour has tests where practical.
- Public API changes are documented (KDoc and README) and noted in
  `CHANGELOG.md` under **Unreleased**.
- Code comments and documentation are in English.
- No secrets, personal data, signing files or service configuration files
  (`google-services.json`, keystores, `.env`) are included.
- New source files start with the licence header:

  ```kotlin
  // SPDX-License-Identifier: Apache-2.0
  // Copyright 2025-2026 Neo Mambi, LLC and contributors
  ```

- Code ported from an upstream project keeps its copyright notice and says so
  in a header, and the commit message names the upstream commit or tag.

Follow the [Kotlin coding conventions](https://kotlinlang.org/docs/coding-conventions.html)
(`kotlin.code.style=official`).

## Developer Certificate of Origin

We use the [Developer Certificate of Origin](https://developercertificate.org/)
(DCO) instead of a contributor licence agreement. By signing off a commit you
certify that you wrote it or otherwise have the right to submit it under the
project's licence (Apache-2.0). Add a `Signed-off-by` line to every commit:

```bash
git commit -s -m "Fix resume of interrupted downloads"
```

which appends `Signed-off-by: Your Name <you@example.com>` using your Git
identity. Pull requests with unsigned commits cannot be merged.

## Code of Conduct

Everyone taking part follows our [Code of Conduct](CODE_OF_CONDUCT.md).

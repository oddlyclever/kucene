# Contributing to Kucene

Thanks for your interest in Kucene. This guide covers what you need to know before you open a pull request.

## Before you start

For anything larger than a small fix, please open an issue first, so we can agree on the approach before you spend time on it. Bugs, missing Lucene behaviour and documentation gaps are all welcome as issues.

## Setting up

You need JDK 21. The Gradle wrapper fetches everything else.

```bash
./gradlew build
```

Enable the repository's git hooks once per clone. They stop a commit that would publish private data, such as an email address, a home path or a secret. The same check runs in CI on every push and pull request.

```bash
git config core.hooksPath .githooks
```

Commits must use your GitHub noreply email address. [.githooks/README.md](.githooks/README.md) explains the check and how to set this up.

## How the code is organised

- **Kotlin Multiplatform first.** Production code lives in `commonMain` and stays pure Kotlin, with no JVM-only dependencies in common code. Platform code goes in the matching platform source set, behind `expect`/`actual`.
- **Never wire source sets by hand.** Don't call `dependsOn(...)` in a build file. Use the default hierarchy template.
- **Public API is explicit.** Modules use explicit API mode, so every public declaration needs a visibility modifier and KDoc.
- **Enums** use PascalCase members, and their ordinal is never used for persistence, serialization or comparison.
- **Serialization:** every `@Serializable` property has an explicit `@SerialName`.

## Lucene parity is tested, not assumed

When code claims to behave like Apache Lucene, a test has to prove it. Each module's `jvmTest` source set has differential tests that run the same input through Apache Lucene (the version pinned in `gradle/libs.versions.toml`) and Kucene, then compare the results.

- For query, scoring and analysis behaviour, compare the results and scores directly.
- For file formats, test both directions: Lucene writes and Kucene reads, and Kucene writes and Lucene reads. Use data large enough to cross block boundaries. A format that only carries Lucene's name without matching its bytes is not accepted.
- Add common tests in `commonTest` as well, so behaviour is checked on every target.

## Documentation

Update the KDoc of anything you change in the same pull request, along with `README.md`, [docs/modules.md](docs/modules.md) and `CHANGELOG.md` where they are affected. Markdown is soft-wrapped: a paragraph or list item is one line.

Significant design decisions are recorded as ADRs and research as RADs in [docs/knowledge](docs/README.md).

## Releasing

Releases follow gitflow, and maintainers make them. A push to `master` publishes `versionName` from `gradle/libs.versions.toml` to Maven Central, and then creates the GitHub release with the version's CHANGELOG section as its notes. It stops before publishing if that section is missing. A version that is already tagged on another commit or already on Maven Central is skipped.

1. On the release branch, bump `versionName`, the `version` in each module's `SKILL.md`, the README status and installation example, and cut the CHANGELOG section.
2. Check the publications with `./gradlew publishToMavenLocal`. This never signs or uploads anything.
3. Finish the release into `master` and push it with its `v<version>` tag.

A version published to Maven Central can't be changed or removed, so a mistake needs a new version. The workflow reads these GitHub Actions secrets, set on the repository or shared with it by the organization: `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY_ID`, `SIGNING_PASSWORD` and `GPG_KEY_CONTENTS`.

## Commit messages

A commit message is a subject line, a blank line, then one short line per distinct change:

```text
Add lucene-core index and codecs parity

- Add index reader, commit and deletion-policy APIs
- Add differential parity tests for index and codecs
- Update README and CHANGELOG
```

Please don't include paragraphs of explanation (that belongs in the issue or pull request) or tool attribution lines.

## Pull requests

- Keep each pull request focused on one change.
- Make sure `./gradlew build` passes, or at least `./gradlew jvmTest` plus the tests for the targets you touched.
- Describe what changed and how you tested it.

By contributing, you agree that your contributions are licensed under the Apache License 2.0, the same as the rest of the project.

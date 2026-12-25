# Publish under com.oddlyclever.kucene as Kotlin Archives

ADR-0018 · 2026-12-25 · Status: accepted
Keywords: Maven Central, publishing, coordinates, group, Kotlin Archive, .kar, signing, gitflow, release

## Context

Kucene has 21 modules on 10 targets and one shared version. Two things about publishing it are hard to change later: coordinates, because a published version is permanent and moving a library means relocation POMs, and the publication format, because it decides who can consume the library.

Maven Central also limits what an organization may publish in a month, by file count, release size and release count. In the classic multiplatform layout every target of every module is a separate component, each with its own signatures and checksums, so the number of files grows with modules times targets.

## Decision

- **Coordinates:** `com.oddlyclever.kucene:kucene-<module>`. A group holds what is released together at one version. The `kucene-` prefix stays, because jar names and error messages often leave the group out.
- **Format:** `kotlin.publicationFormat=KOTLIN_ARCHIVE`. The native, JS and Wasm klibs of a module are published in one compressed archive on the root component. JVM and Android stay separate components.
- **Signing and upload** are enabled only when the project's signing key is passed as `signingInMemoryKey`, so a key or token that a developer keeps for other projects is never used for Kucene.
- **Trigger:** a push to `master` with a new version, which under gitflow is a finished release. The GitHub release is created after the upload succeeds.

## Alternatives

- **A flat `com.oddlyclever` group** needs no extra level, but mixes unrelated libraries and version numbers.
- **The classic publication layout** is stable and readable by older Kotlin versions, but publishes several times as many files, and klibs built by Kotlin 2.5 can't be read by older compilers anyway.
- **Publishing on a tag** makes the tag the only trigger, but the merge to `master` is already the release step in gitflow.

## Consequences

- Publishing Kotlin Archives is experimental in Kotlin 2.5, so the format or its settings may change. Removing one line in `gradle.properties` returns to the classic layout for later versions.
- Native, JS and Wasm consumers need Kotlin 2.5 or later.
- One release is still large: a local publish of 0.1.0 measured 336 files and 87 MB, or about 1,340 files once signatures and checksums are added. Sonatype's published 90th percentile, where its free monthly limits begin, is 1,167 files and 78 MB. A month over the limit starts a grace period rather than a block, and a community project can ask Sonatype for a higher limit.
- The javadoc jars are empty placeholders, which Maven Central accepts. The sources jars carry the KDoc.

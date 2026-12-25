# Reference files

`SKILL.md` is the page every consumer reads. A file in `references/` holds what only some of them need, and **most libraries need none**: ship one only when its material would crowd `SKILL.md`. A few paragraphs about a platform stay in `SKILL.md`.

## Which split

**A Kotlin Multiplatform library splits by platform.** Most of its callers write Kotlin, and what differs between them is where the code runs:

| file | what goes there |
|---|---|
| `references/android.md` | Android's own setup and API: permissions, manifest entries, lifecycle |
| `references/apple.md` | iOS, macOS, tvOS and watchOS: `Info.plist` entries, entitlements, API in the Apple source sets |
| `references/jvm.md` | desktop and server JVM |
| `references/web.md` | Kotlin compiled to JS or Wasm |
| `references/native.md` | Linux and Windows |

There is no `kotlin.md`, because `SKILL.md` is the Kotlin page. The skill lives in `commonMain` only: never put a second copy, or a platform's version of it, in another source set.

**Any library adds a language file for callers who write something else**, and one that is not multiplatform splits by language only:

| file | for consumers writing |
|---|---|
| `references/swift.md` | Swift, through the Objective-C export or a shim |
| `references/objc.md` | Objective-C directly |
| `references/java.md` | Java, where the Kotlin-facing API differs meaningfully |
| `references/javascript.md` | JavaScript and TypeScript |
| `references/kotlin.md` | Kotlin, and only in a library that is not multiplatform and whose `SKILL.md` is not already written for Kotlin callers |

`apple.md` is for someone writing Kotlin in `iosMain`, or setting up the app; `swift.md` is for someone calling the library from Swift. `web.md` and `javascript.md` differ the same way.

## What stays in `SKILL.md`

- **Every platform difference that affects code written in `commonMain`.** That code runs on every platform at once, so its author would otherwise have to open every file. That includes API common code cannot see: say which source sets declare it, and that calling it from `commonMain` does not compile.
- **The worst platform traps, with their fix.** Small models often never open a second file. Repeating a trap in `SKILL.md` helps them only if it says what to write instead; a line that just names the trap does nothing.
- **A link to each file, saying when to read it**, by relative path: "Working in `androidMain`, or on the Android app? Read [Android](references/android.md)."

## Which platforms need a file

Look at the platform source sets (`androidMain`, `iosMain`, `appleMain`, `jvmMain`, `jsMain`, `wasmJsMain`) for public declarations with no counterpart in `commonMain`, and at the README and sample apps for setup a caller must do: a permission, a manifest or `Info.plist` entry, an initializer. Those are the candidates, and **size decides**: a platform whose material fits in a few paragraphs keeps them in `SKILL.md`, and one with neither needs nothing. A target in the build is not a reason to write a file.

Where two platforms share an API, as Apple and Linux often do, put it in both files, because a reader opens only their own.

## Which languages consume this library

Read it from the build rather than guessing:

- **An Apple framework or XCFramework** (`binaries.framework`, an XCFramework task, a Swift package or podspec) means Swift consumers, and usually `swift.md`.
- **A JavaScript target that produces a library** (`binaries.library()`, `generateTypeScriptDefinitions()`, a published npm package) means JavaScript consumers, and `javascript.md`. A JS target that only builds an executable or a demo does not.
- **JVM and Android targets** are Kotlin or Java consumers. `SKILL.md` covers Kotlin; add `java.md` only where the Java-facing API differs.

**A target in the build proves the code compiles for it, not that anything is exported to its callers.** JavaScript callers need `@JsExport`; Swift callers need a published XCFramework, Swift package or pod, not only a framework task a test app uses. A Compose module's framework is usually for apps, not a Swift API.

Ship only the languages the library is actually consumed in. When unsure whether a target is published for outside callers, ask the maintainer.

**Whatever you conclude, say it in `SKILL.md`.** "Written for Kotlin callers; there is no Swift or JavaScript surface" tells an agent as much as a reference file would, and without it an agent writing Swift will assume there is one.

## What goes in a language reference

What a consumer in that language **cannot discover from the API surface**. For a Kotlin Multiplatform library called from Swift: **which calls throw** — a Kotlin exception crossing into Swift without `@Throws` terminates the process instead of becoming a Swift `Error`, so list every entry point that can throw and its non-throwing alternative; which suspend functions arrived as completion handlers and which as `async`; what the synthetic class wrapping top-level functions is called; which default arguments did not survive the export; where generics eroded; which parts are effectively unusable from Swift and what to use instead.

Interop behaviour changes between toolchain releases. A reference that asserts specifics should say what it was measured against, in `metadata.measured-against` or in the reference itself.

## A Swift consumer who never sees the sources jar

A Swift developer who gets the library as an XCFramework never receives the sources jar, so never receives this skill or its references. What does reach them is **the doc comment on each exported declaration**: Kotlin writes it into the framework's Objective-C header. Put the traps a Swift caller must know in those doc comments too — tell the maintainer which ones, since changing the code is outside the skill's directory.

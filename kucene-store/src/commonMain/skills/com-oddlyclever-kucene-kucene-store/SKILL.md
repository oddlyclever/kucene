---
name: com-oddlyclever-kucene-kucene-store
description: >-
  Low-level storage for a Kotlin Multiplatform search index: read and write
  index files on the JVM, Android, iOS, macOS, Linux, Windows and in the browser
  (OPFS), or entirely in memory. Use when you need an Apache Lucene®-style
  Directory, IndexInput/IndexOutput, file locks, memory-mapped files, checksums,
  VInt encoding, bit sets, priority queues, sorters, primitive collections or
  finite-state automata (regular expressions, Levenshtein automata) without
  pulling in a search engine. The dependency-free base the other Kucene modules
  build on; most applications use com.oddlyclever.kucene:kucene-core instead and
  only pick a Directory from here.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene store

## What it solves

Where an index's bytes live, and the low-level building blocks every index needs: a file-system directory that works on each platform, an in-memory directory for tests and the browser, random-access inputs and outputs, locks so two writers cannot corrupt an index, CRC checksums, and Lucene's utility structures (bit sets, heaps, sorters, primitive hash maps, automata). It has no dependencies.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Pick a `Directory` and hand it to an index reader or writer, such as `IndexWriter` in `com.oddlyclever.kucene:kucene-compat-lucene10`:

```kotlin
val onDisk: Directory = openFileSystemDirectory("/path/to/index")   // JVM, Android, Apple, Linux and Windows
val inMemory: Directory = ByteArrayDirectory()                      // any target, including the browser
```

`openFileSystemDirectory` is common code and picks the platform's implementation. The other choices are per platform:

| Target | Directory on disk | Memory-mapped |
| --- | --- | --- |
| JVM | `openFileSystemDirectory(path)` | `openMMapDirectory(path)` |
| Apple, Linux | `openFileSystemDirectory(path)` | `openMMapDirectory(path)` |
| Android, Windows | `openFileSystemDirectory(path)` | none |
| JavaScript, WebAssembly | `OpfsSyncDirectory(handle)` in a Web Worker | none |

**In the browser**, `OpfsSyncDirectory` keeps a whole index inside one OPFS file, through a `FileSystemSyncAccessHandle` that you obtain and pass in. Browsers offer that handle only in a dedicated Web Worker. On the main thread, use `ByteArrayDirectory`.

**To read or write a file in a directory**, use `openInput(name)` and `createOutput(name)`. `IndexInput` is seekable and can be sliced; `CodecUtil`-style headers and footers are in `com.oddlyclever.kucene:kucene-compat-lucene`.

**As a utility library**, start from `FixedBitSet` for a dense set of integers, `PriorityQueue` for a bounded top-N heap, and `RegExp(pattern).toAutomaton()` or `LevenshteinAutomata` to match strings against a pattern or within an edit distance.

## Invariants and traps

**`openFileSystemDirectory` throws on JavaScript and WebAssembly.** The browser has no synchronous path-based file system, so the `js` and `wasmJs` versions throw `UnsupportedOperationException`. The call compiles in common code and fails only when it runs.

**`openMMapDirectory` does not resolve in `commonMain`.** It is declared only in the JVM, Apple and Linux source sets, so call it from platform code and pass the `Directory` to common code.

**Close what you open.** Directories, inputs and outputs are `AutoCloseable`. A writer's `write.lock` is held until the writer is closed, so a second writer on the same directory throws `LockObtainFailedException`.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is `org.apache.lucene.store`, and Kucene differs from it:

- The package is `com.oddlyclever.kucene.store`. Index-level contracts that Lucene keeps in `org.apache.lucene.index` (`IndexReader`, `LeafReader`, `Terms`, `PostingsEnum`) are in `com.oddlyclever.kucene.store.index`, and automata are in `com.oddlyclever.kucene.store.automaton`.
- Paths are strings, not `java.nio.file.Path`: `FSDirectory.open(Path)` is `openFileSystemDirectory(String)` or `FSDirectory.open(String)`.
- `openInput(name)` and `createOutput(name)` need no `IOContext`. An overload accepts one, and by default ignores it.
- `NumericUtils` works on `ByteArray` instead of `BigInteger`, `IOUtils` on a `Directory` instead of paths, `RamUsageEstimator` does not measure objects by reflection, and `NamedSPILoader` takes explicit registrations because there is no `ServiceLoader`. Kotlin iterators have no `remove()`.

## What it is not for

It does not search or analyze text. Queries, scoring and documents are in `com.oddlyclever.kucene:kucene-core`.

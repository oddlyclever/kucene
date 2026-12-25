---
name: com-oddlyclever-kucene-store
description: >-
  Low-level storage for a Kotlin Multiplatform search index: read and write
  index files on the JVM, Android, iOS, macOS, Linux, Windows and in the
  browser (OPFS), or entirely in memory. Use when you need an Apache
  Lucene®-style Directory, IndexInput/IndexOutput, file locks, memory-mapped
  files, checksums, VInt encoding, bit sets, priority queues, sorters,
  primitive collections or finite-state automata (regular expressions,
  Levenshtein automata) without pulling in a search engine. The
  dependency-free base the other Kucene modules build on; most applications
  use com.oddlyclever.kucene:kucene-core instead and only pick a Directory from here.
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

Pick a `Directory` and hand it to an index reader or writer, such as `Lucene10IndexWriter` in `com.oddlyclever.kucene:kucene-compat-lucene10`:

```kotlin
val onDisk: Directory = openFileSystemDirectory("/path/to/index")   // JVM, Android, native targets
val inMemory: Directory = ByteArrayDirectory()                      // any target, including the browser
```

`FSDirectory` and `NIOFSDirectory` keep Lucene's names and work wherever `openFileSystemDirectory` does. `MMapDirectory` is JVM-only. Utility building blocks include `CorruptIndexException`/`CorruptSegmentInfoException` (`getResourceDescription`, `getOriginalMessage`), `FieldInfo`/`FieldInfos` (`IndexOptions.subsumes`, aggregate capability flags, `getMergedFieldInfos`, `getIndexedFields`), `FixedBitSet` / `SparseFixedBitSet` (`nextClearBit`, `or`, `andNotRange`, `FixedBitSet.orMask`), `BitSetIterator` (`docIDRunEnd`, `intoBitSet`, bitset unwrapping helpers), `DocIdSetBuilder` (`expectMore`), `PriorityQueue` (`remove`), `CollectionUtil`, `Unwrappable.unwrapAll`, `IOUtils` (`closeWhileSuppressingExceptions`, `deleteFilesIfExist`), `IndexInput` (`skipBytes`, `randomAccessSlice`, `prefetch`, `updateIOContext`, `isEfficientFor`, `isLoaded`), `ByteBuffersIndexInput.randomAccessSlice`, `BufferedIndexInput.wrap`, and `Operations` automaton prefix/suffix helpers.

## Invariants and traps

**Pure-Kotlin KMP omits JVM reflection and `java.nio.file.Path` helpers.** `NumericUtils` uses `ByteArray` instead of `BigInteger`, `RamUsageEstimator` exposes constants and array helpers instead of reflection-based object sizing, `IOUtils` operates on `Directory` rather than `Path`/`Charset`, `NamedSPILoader` uses explicit registration rather than `ServiceLoader`, and Kotlin `Iterator` implementations are read-only (no `remove()`).

**`openFileSystemDirectory` throws on JavaScript and WebAssembly.** There is no synchronous path-based file system in the browser, so the `js` and `wasmJs` versions throw `UnsupportedOperationException`. Use `ByteArrayDirectory`, or `OpfsSyncDirectory` inside a Web Worker that holds an OPFS `FileSystemSyncAccessHandle`.

**Close what you open.** Directories, inputs and outputs are `AutoCloseable`. A writer's `write.lock` is held until it is closed, so a second writer on the same directory fails to obtain the lock.

## What moved, and what it used to be called

This is the first release. The package is `com.oddlyclever.kucene.store`, not `org.apache.lucene.store`. Index-level contracts that Lucene keeps in `org.apache.lucene.index` (such as `IndexReader`, `LeafReader`, `Terms` and `PostingsEnum`) are in `com.oddlyclever.kucene.store.index`, and automata are in `com.oddlyclever.kucene.store.automaton`.

## What it is not for

It does not search or analyze text. Queries, scoring and documents are in `com.oddlyclever.kucene:kucene-core`.

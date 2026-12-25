---
name: com-oddlyclever-kucene-compat-lucene9
description: >-
  Open and search Apache Lucene® 9 indexes (9.0 to 9.12) from Kotlin
  Multiplatform, and write Lucene 9.12 indexes that Lucene 9 can open. Use to
  read search indexes produced by Lucene 9-based applications on the JVM,
  Android, iOS, native or the browser without running Java Lucene, or to
  produce Lucene 9.12 index files for systems that have not moved to Lucene
  10. For Lucene 10 indexes use com.oddlyclever.kucene:kucene-compat-lucene10.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene compatibility: Apache Lucene® 9

## What it solves

Reading and writing Apache Lucene® 9.x index files from Kotlin, for systems still on Lucene 9.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
val reader: IndexReader = Lucene9IndexReader.open(directory)   // latest commit, Lucene 9.0 to 9.12
val searcher = IndexSearcher(reader)                            // from com.oddlyclever.kucene:kucene-core
val hits = searcher.search(TermQuery("body", "brown"), topN = 10)
```

`Lucene9IndexWriter.writeIndex` writes complete Lucene 9.12 commits with `Lucene912Codec`.

## Invariants and traps

**Pick the module by the index's major version.** Lucene 10 indexes belong to `com.oddlyclever.kucene:kucene-compat-lucene10`. That module can also read and append to Lucene 9.9 and later segments, but it writes Lucene 10 files, which Lucene 9 cannot open.

**Writing is whole-commit.** `Lucene9IndexWriter` writes a full commit of the segments you give it. It is not an incremental writer with merges; for that, use the Lucene 10 writer.

## What moved, and what it used to be called

This is the first release. `Lucene9IndexReader` and `Lucene9IndexWriter` are objects with `open` and `writeIndex` functions, not Lucene's `DirectoryReader` and `IndexWriter` classes.

## What it is not for

It does not read Lucene 8 or older indexes, because `lucene-backward-codecs` is not ported.

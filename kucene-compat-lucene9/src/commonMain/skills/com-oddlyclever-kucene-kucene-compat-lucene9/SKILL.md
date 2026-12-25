---
name: com-oddlyclever-kucene-kucene-compat-lucene9
description: >-
  Write Apache Lucene® 9.12 index files that Lucene 9 can open, from Kotlin
  Multiplatform, and search, sort and filter Lucene 9.0 to 9.12 indexes. Use to
  produce a prebuilt search index for a Java application or server that has not
  moved to Lucene 10, on the JVM, Android, iOS, native or the browser, without
  running Java Lucene. To append to or upgrade an existing Lucene 9 index, use
  com.oddlyclever.kucene:kucene-compat-lucene10, which also reads every 9.x
  release; it writes Lucene 10 files, which Lucene 9 cannot open.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene compatibility: Apache Lucene® 9

## What it solves

Reading and writing Apache Lucene® 9.x index files from Kotlin, for systems still on Lucene 9. Writing is what only this module does: Lucene 9 cannot open the files the Lucene 10 module writes.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

**Read** a Lucene 9 index, with its stored fields, doc values, points, term vectors and embedding vectors, so that sorting, range filters and highlighting work on it:

```kotlin
val reader: IndexReader = Lucene9IndexReader.open(directory)   // latest commit, Lucene 9.0 to 9.12
val searcher = IndexSearcher(reader)                            // from com.oddlyclever.kucene:kucene-core
val hits = searcher.search(TermQuery("body", "brown"), topN = 10)
```

**Write** a Lucene 9.12 commit with `Lucene9IndexWriter.writeIndex(directory, segments)`. Each segment is a `SegmentWriteData` that already holds its terms and positions, norms, stored documents and vectors, so analyze the text first. `Lucene9SegmentCodec`, the default codec, has options for compound files and quantized vectors.

## Invariants and traps

**Vector search here is exact, not approximate.** `Lucene9IndexReader` compares the query with every vector instead of walking Lucene's graph, so results are exact but slow on a large index. `Lucene10IndexReader` from `com.oddlyclever.kucene:kucene-compat-lucene10` opens the same index and searches its graph.

**Writing is whole-commit.** `Lucene9IndexWriter` writes a full commit of the segments you give it. It is not an incremental writer with merges. `SegmentWriteData` has no place for doc values, points or term vectors, so an index written here cannot be sorted or filtered by number. A field that declares doc values or term vectors is refused with `IllegalArgumentException`.

**Choose by who opens the result.** `com.oddlyclever.kucene:kucene-compat-lucene10` can append to any Lucene 9 index, but it writes Lucene 10 files, and Lucene 9 cannot open the index afterwards.

## What moved, and what it used to be called

This is the first published release. `Lucene9IndexReader` and `Lucene9IndexWriter` are objects with `open` and `writeIndex` functions, not Lucene's `DirectoryReader` and `IndexWriter` classes, and there is no `addDocument` here.

## What it is not for

It does not read Lucene 8 or older indexes. `com.oddlyclever.kucene:kucene-compat-lucene10` reads Lucene 8.

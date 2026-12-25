---
name: com-oddlyclever-kucene-kucene-compat-lucene
description: >-
  Read and write Apache Lucene®'s on-disk index file formats byte-for-byte from
  Kotlin Multiplatform: codec headers and footers, segment info, field infos,
  postings, stored fields, doc values, points (BKD), norms, term vectors and
  vector (HNSW) formats shared by Lucene 9 and 10, plus Lucene's alternate
  codecs (SimpleText, BlockTreeOrds, BlockTerms, FST50, Direct and Bloom filter
  postings), finite-state transducers (FST) and packed integers. The codec layer
  underneath com.oddlyclever.kucene:kucene-compat-lucene10 and
  com.oddlyclever.kucene:kucene-compat-lucene9. Applications that just want to
  open or write a Lucene index use those modules, and come here only to
  implement or customize a codec or postings format, or to inspect index files.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene compatibility: Apache Lucene® file formats

## What it solves

The byte-level Lucene file formats, implemented in pure Kotlin so that index files written by Apache Lucene® can be read by Kucene and the other way round, on every Kotlin target. It also has the SPI-style contracts (`PostingsFormat`, `DocValuesFormat`, `Codec` and so on) for plugging in a different format.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Most code should not use this module directly. To open or write a Lucene index, use `Lucene10IndexReader` and `IndexWriter` from `com.oddlyclever.kucene:kucene-compat-lucene10`, which read every Lucene 9 and 10 release.

Use this module when you write, select or inspect a format:

- **See what is in an index directory** without opening the index: `SegmentInfos.readLatestCommit(directory, segmentInfoReader)` reads the latest `segments_N`, and each `SegmentCommitInfo` in it gives its segment's files, size and deletions. The codec supplies the `segmentInfoReader`; for Lucene 10 it is `Lucene104Codec.segmentInfoReader` in `com.oddlyclever.kucene:kucene-compat-lucene10`. `IndexFileNames` parses file names.
- **Write a file Lucene can check**, or check one: `CodecUtil` writes and verifies the header, footer and checksum every Lucene file carries. A file outside the supported versions throws `IndexFormatTooOldException` or `IndexFormatTooNewException`.
- **Implement a postings format**: extend `PostingsFormat`, giving it a name of its own.
- **Use one of Lucene's alternate formats**: `BloomFilteringPostingsFormat` for primary-key lookups, `DirectPostingsFormat` for all-in-memory terms, `SimpleTextCodec` for files a person can read. They write the same files as their Lucene namesakes, and are tested in both directions against Lucene.
- **Build a compact sorted map or set** from keys to outputs: start from `FstCompiler`. For arrays of small integers, start from `PackedInts`.

## Invariants and traps

**Alternate postings formats need the Lucene 10.4 postings registered.** Formats that delegate to the default postings look up `"Lucene104"` by name. `Lucene104PostingsCodec.register()` in `com.oddlyclever.kucene:kucene-compat-lucene10` registers it. Without it, opening such a format fails to find the `Lucene104` postings format.

**Formats are identified by name in the files.** A format's name and version are written into every file header, so a format you implement must not reuse a Lucene name unless it writes Lucene's exact bytes.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is `org.apache.lucene.codecs`, and Kucene differs from it:

- Packages are `com.oddlyclever.kucene.compat.lucene` and `com.oddlyclever.kucene.compat.lucene.codecs.*`.
- Formats are registered explicitly, because there is no `ServiceLoader` to find them.
- The UniformSplit postings formats (`UniformSplitPostingsFormat` and the shared-terms `STUniformSplitPostingsFormat`) live in `com.oddlyclever.kucene:kucene-compat-lucene10`, package `com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit`, because they are built on the Lucene 10.4 postings.
- What Lucene keeps in `lucene-backward-codecs` is not here either: `com.oddlyclever.kucene:kucene-compat-lucene10` reads the older formats, Lucene 8 included.

## What it is not for

It is not a search API. Queries and searching are in `com.oddlyclever.kucene:kucene-core`.

---
name: com-oddlyclever-kucene-kucene-native
description: >-
  A compact, single-file search index format for Kotlin Multiplatform apps:
  store each index segment as one checksummed .kseg file that is easy to ship,
  download, memory-map or keep in browser storage, with pluggable codecs and
  vector sections. Use when you want to write your own codec for that container,
  or read and write .kseg files directly. The container and codec framework
  only; to build and search a portable on-device index file that does not depend
  on any Apache Lucene® version, start from the v1 codec in
  com.oddlyclever.kucene:kucene-native-v1.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene native format

## What it solves

A Lucene index is a directory of many files whose format changes with each Lucene release. Kucene's native format packs a segment into one `.kseg` file with 64-byte-aligned sections and CRC-32 checksums per section and for the table of contents, so an index is one file per segment, independent of Lucene versions.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

To write and read indexes, use the `NativeV1Index` helpers in `com.oddlyclever.kucene:kucene-native-v1`, which configure this module's writer and reader with the v1 codec.

Come here to define a codec of your own. Implement `NativeSegmentCodec`, register it in a `NativeCodecRegistry`, and pass both to `NativeIndexWriter` through its `NativeIndexWriterConfig`; `NativeIndexReader.open(directory, registry)` opens the result as an `IndexReader` for `IndexSearcher`. `KsegWriter` and `KsegReader` write and read the container's sections by themselves.

## Invariants and traps

**A codec must be registered to read its files.** A reader opens only segments whose codec is in its `NativeCodecRegistry`. Any other codec throws `CorruptIndexException` with "Unsupported native codec".

**The writer stores every field or refuses the document.** `NativeIndexWriter.addDocument` throws `IllegalArgumentException`, and does not add the document, when a field has two values for a single-valued doc-values type, or a doc-values type, point shape, or vector dimension or encoding that differs from what the index already holds for that field. A field keeps one shape for the life of the index.

**A codec receives points and doc values separately.** `writeNativeSegment` gets them as a `NativeSegmentValues` beside the `SegmentWriteData`. Store everything you are given, or throw `IllegalArgumentException` before writing: a codec that ignores that argument produces range queries that match nothing and sorts that do not order.

**Nothing is saved until `commit`.** `NativeIndexWriter.close()` discards documents added since the last commit.

**Section checksums are checked on demand.** The table of contents carries its own CRC-32. Each section's CRC-32 is verified when you call `verifySection`, or on first read when the reader was opened with `verifySectionsOnFirstRead`. A mismatch throws `CorruptIndexException`.

## What moved, and what it used to be called

This is the first published release, and the `.kseg` format is new. It is not a Lucene format, and Apache Lucene® cannot open it.

## What it is not for

It is not for exchanging indexes with Apache Lucene. Use `com.oddlyclever.kucene:kucene-compat-lucene10` for that.

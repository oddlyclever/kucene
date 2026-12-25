---
name: com-oddlyclever-kucene-native
description: >-
  A compact, single-file search index format for Kotlin Multiplatform apps:
  store each index segment as one checksummed .kseg file that is easy to ship,
  download, memory-map or keep in browser storage, with pluggable codecs and
  vector sections. Use when you want a portable on-device search index file
  that does not depend on any Apache Lucene® version, instead of a directory
  of many Lucene files. The container and codec framework; the actual v1 codec
  is com.oddlyclever.kucene:kucene-native-v1.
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

This module is the container (`KsegWriter`, `KsegReader`) and the codec framework (`NativeIndexWriter`, `NativeIndexReader`, `NativeCodecRegistry`, `NativeVectorSectionCodec`). To actually write and read indexes, use the v1 codec's helpers in `com.oddlyclever.kucene:kucene-native-v1`, which configure a writer and reader with that codec.

## Invariants and traps

**A codec must be registered to read its files.** A reader opens only segments whose codec is in its `NativeCodecRegistry`. Any other codec throws `CorruptIndexException` with "Unsupported native codec".

**Section checksums are checked on demand.** The table of contents carries its own CRC-32. Each section's CRC-32 is verified when you call `verifySection`, or on first read when the reader was opened with `verifySectionsOnFirstRead`. A mismatch throws `CorruptIndexException`.

## What moved, and what it used to be called

This is the first release, and the `.kseg` format is new. It is not a Lucene format, and Apache Lucene® cannot open it.

## What it is not for

It is not for exchanging indexes with Apache Lucene. Use `com.oddlyclever.kucene:kucene-compat-lucene10` for that.

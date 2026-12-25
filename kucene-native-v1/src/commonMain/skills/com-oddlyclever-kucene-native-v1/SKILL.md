---
name: com-oddlyclever-kucene-native-v1
description: >-
  Write and read Kucene's native single-file (.kseg) search indexes in Kotlin
  Multiplatform with the v1 codec: postings, norms, stored fields and optional
  vectors packed into one file per segment, readable on any Kotlin target
  without Apache Lucene®. Use to build a portable on-device or downloadable
  search index, through NativeV1Index.openWriter and its reader helpers. The
  concrete codec for the container format in com.oddlyclever.kucene:kucene-native.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene native format v1

## What it solves

The first concrete codec for Kucene's `.kseg` single-file segments. It stores Lucene 10-style block-tree terms and postings, norms, stored fields and, optionally, vectors inside the container from `com.oddlyclever.kucene:kucene-native`.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

`NativeV1Index` has the helpers. `NativeV1Index.openWriter(...)` returns a `NativeIndexWriter` configured with `KuceneNativeV1Codec`, and `NativeV1Index.openReader(directory, ...)` opens what it wrote. Pass a `NativeVectorSectionCodec` to store vectors.

## Invariants and traps

**Read with the codec you wrote with.** A reader that is not configured with `KuceneNativeV1Codec` cannot open v1 segments. Use the `NativeV1Index` helpers on both sides.

## What moved, and what it used to be called

This is the first release, and v1 is the first native codec.

## What it is not for

It does not produce Lucene-compatible files. Use `com.oddlyclever.kucene:kucene-compat-lucene10` for that.

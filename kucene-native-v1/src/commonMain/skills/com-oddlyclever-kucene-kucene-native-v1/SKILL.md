---
name: com-oddlyclever-kucene-kucene-native-v1
description: >-
  Build a portable full-text search index for a Kotlin Multiplatform app as
  single-file segments (.kseg): add, update and delete documents, commit, and
  search, sort and filter them by number, date or location on any Kotlin target,
  with optional embedding vectors, and without Apache Lucene®. Use to ship or download a prebuilt on-device search index, or
  to keep one in browser storage, through NativeV1Index.openWriter and
  NativeV1Index.openReader. For files Apache Lucene can open, use
  com.oddlyclever.kucene:kucene-compat-lucene10 instead.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene native format v1

## What it solves

The first concrete codec for Kucene's `.kseg` single-file segments. It stores Lucene 10-style block-tree terms and postings, norms, stored fields, points, doc values and, optionally, vectors inside the container from `com.oddlyclever.kucene:kucene-native`.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

`NativeV1Index` opens both sides, configured with the v1 codec. The directory comes from `com.oddlyclever.kucene:kucene-store`:

```kotlin
NativeV1Index.openWriter(directory).use { writer ->
    writer.addDocument(Document.of(StringField("id", "1"), TextField("body", "quick brown fox", stored = true)))
    writer.updateDocument("id", "1", Document.of(StringField("id", "1"), TextField("body", "slow brown fox", stored = true)))
    writer.commit()
}

NativeV1Index.openReader(directory).use { reader ->
    val hits = IndexSearcher(reader).search(TermQuery("body", "brown"), topN = 10)
}
```

`openWriter` takes the analyzer. Add a `LongPointField` to filter by range and a `NumericDocValuesField` to sort, as with any Kucene index. Embeddings go in the document as a `KnnFloatVectorField` or `KnnByteVectorField`, or beside it as `vectors = mapOf("embedding" to floats)`.

## Invariants and traps

**A field keeps one shape for the life of the index.** The writer stores every field of a document or throws `IllegalArgumentException` and does not add the document. It refuses a second value for a single-valued doc-values field, and a doc-values type, point shape, or vector dimension or encoding that differs from what the index already holds for that field. For several numbers per document use `SortedNumericDocValuesField`.

**The first sort loads a segment's doc values into memory.** All of a segment's doc-values fields are decoded together the first time any of them is used. Text search alone does not read them.

**Nothing is saved until `commit`.** Closing the writer discards documents added since the last commit.

**Read with the codec you wrote with.** A reader that is not configured with `KuceneNativeV1Codec` cannot open v1 segments. Use the `NativeV1Index` helpers on both sides, and pass the same `vectorCodec` to both if you change it.

## What moved, and what it used to be called

This is the first published release, and v1 is the first native codec.

## What it is not for

It does not produce Lucene-compatible files. Use `com.oddlyclever.kucene:kucene-compat-lucene10` for that.

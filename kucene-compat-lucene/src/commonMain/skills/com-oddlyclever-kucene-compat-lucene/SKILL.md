---
name: com-oddlyclever-kucene-compat-lucene
description: >-
  Read and write Apache Lucene®'s on-disk index file formats byte-for-byte
  from Kotlin Multiplatform: codec headers and footers, segment info, field
  infos, postings, stored fields, doc values, points (BKD), norms, term
  vectors and vector (HNSW) formats shared by Lucene 9 and 10, plus Lucene's
  alternate codecs (SimpleText, BlockTreeOrds, BlockTerms, FST50, Direct and
  Bloom filter postings). The codec layer underneath
  com.oddlyclever.kucene:kucene-compat-lucene10 and
  com.oddlyclever.kucene:kucene-compat-lucene9. Applications that just want to open
  or write a Lucene index use those modules, and come here only to implement
  or customize a codec or postings format.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene compatibility: Apache Lucene® file formats

## What it solves

The byte-level Lucene file formats, implemented in pure Kotlin so that index files written by Apache Lucene® can be read by Kucene and the other way round, on every Kotlin target. It also has the SPI-style contracts (`PostingsFormat`, `DocValuesFormat`, `Codec` and so on) for plugging in a different format.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Most code should not use this module directly. To open or write a Lucene 10 index, use `Lucene10IndexReader` and `Lucene10IndexWriter` from `com.oddlyclever.kucene:kucene-compat-lucene10`, and for Lucene 9.12 use `com.oddlyclever.kucene:kucene-compat-lucene9`.

Use this module when you write or select a format. It provides `CodecUtil` BE/header/footer verification (`readIndexHeader`, `readFooter`, `verifyAndCopyIndexHeader`, `checkHeaderNoMagic`) with `IndexFormatTooOldException`/`IndexFormatTooNewException` resource/version metadata, `IndexFileNames` parsing/extension helpers (`matchesExtension`, `stripSegmentName`, `stripExtension`, `getExtension`, `parseGeneration`), `SegmentInfo` mutators/codec/attributes, `SegmentCommitInfo` (`hasDeletions`, `hasFieldUpdates`, `getNext*Gen`, `files`, `sizeInBytes`), `SegmentInfos` (`Iterable<SegmentCommitInfo>`, `getCommitLuceneVersion`, `getMinSegmentLuceneVersion`, `getLastGeneration`, `setNextWriteGeneration`, `updateGeneration`), `FieldInfo`/`FieldInfos` (`IndexOptions.subsumes`, aggregate flags), `CompoundDirectory` (`FileEntry`, `checkIntegrity`), segment readers with `checkIntegrity()` / `getMergeInstance()` / `finishMerge()`, `DocValuesConsumer` (`isSingleValued`, `singletonView`, merge helpers), `KnnVectorsReader`/`KnnVectorsWriter` (`search`, `getVectorCount`, `getOffHeapByteSize`, `mergeOffHeapByteSizeMaps`, `DenseOffHeapVectorValues`, `Lucene99`/`Lucene104` vector readers/scorers, and `KnnVectorsWriter.MergedVectorValues` helpers `hasVectorValues`/`mergeFloatVectorValues`/`mergeByteVectorValues`), `PerFieldKnnVectorsFormat.FieldsReader` (`getFieldReader`), plus pure-Kotlin FST (`FstCompiler.Builder`, `Fst.fromFSTReader`, outputs `getSingleton()`, `IntsRefBuilder.copyUTF8Bytes`), `PackedInts` (`Format`, `Encoder`/`Decoder`, `Writer`/`ReaderIterator`, `fastestFormatAndBits`), and `BkdConfig`/`BkdWriter`/`BytesRefBlockPool`/`UnicodeUtil.foldCase` utilities. The alternate postings formats (`BloomFilteringPostingsFormat`, `DirectPostingsFormat`, `FSTPostingsFormat`, `BlockTreeOrdsPostingsFormat`, `BlockTermsReader`/`BlockTermsWriter`, `SimpleTextCodec` including `SimpleTextKnnVectorsReader.search` and `getOffHeapByteSize`) write the same files as their Lucene namesakes, and are tested in both directions against Lucene.

## Invariants and traps

**Alternate postings formats need the Lucene 10.4 postings registered.** Formats that delegate to the default postings look up `"Lucene104"` by name. `Lucene104PostingsCodec.register()` in `com.oddlyclever.kucene:kucene-compat-lucene10` registers it. Without it, opening such a format fails to find the `Lucene104` postings format.

**Formats are identified by name in the files.** A format's name and version are written into every file header, so a format you implement must not reuse a Lucene name unless it writes Lucene's exact bytes.

## What moved, and what it used to be called

This is the first release. Packages are `com.oddlyclever.kucene.compat.lucene` and `com.oddlyclever.kucene.compat.lucene.codecs.*`, not `org.apache.lucene.codecs`. The UniformSplit postings formats (`UniformSplitPostingsFormat` and the shared-terms `STUniformSplitPostingsFormat`) live in `com.oddlyclever.kucene:kucene-compat-lucene10`, package `com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit`, because they are built on the Lucene 10.4 postings. `lucene-backward-codecs` (formats older than Lucene 9) is not ported in this release.

## What it is not for

It is not a search API. Queries and searching are in `com.oddlyclever.kucene:kucene-core`.

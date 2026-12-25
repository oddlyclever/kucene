---
name: com-oddlyclever-kucene-compat-lucene10
description: >-
  Open, search and write Apache Lucene® 10 indexes from Kotlin Multiplatform:
  read an index that a Java application using Lucene wrote, search it with
  Lucene-identical BM25 scores, and write Lucene 10.6 indexes that Lucene can
  open: add, update and delete documents, commit, merge segments, index
  sorting, facets and taxonomy, and vectors. Use instead of running a JVM
  Lucene just to read or produce index files, for example to ship a prebuilt
  search index inside a mobile or web app. Reads, appends to, merges and
  upgrades indexes written by every Lucene 9.x and 10.x release (including
  quantized KNN vector scoring for `Lucene99HnswScalarQuantizedVectorsFormat`,
  `Lucene102HnswBinaryQuantizedVectorsFormat`, and
  `Lucene104HnswScalarQuantizedVectorsFormat`), and reads Lucene 8.x indexes
  read-only, as Lucene 10.6's backward codecs do.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene compatibility: Apache Lucene® 10

## What it solves

Interoperability with Apache Lucene® 10 indexes on disk: build an index with Java Lucene and search it from Kotlin on a phone or in a browser, or build one in Kotlin that a Lucene-based service can open.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

**Read and search** a Lucene index through `com.oddlyclever.kucene:kucene-core`'s `IndexSearcher`:

```kotlin
Lucene10IndexReader.open(directory).asStoreReader().use { reader ->
    val searcher = IndexSearcher(reader)
    val hits = searcher.search(TermQuery("body", "brown"), topN = 10)
}
```

**Write** an index from core documents, as with Lucene's `IndexWriter`: set the analyzer on the config and add `com.oddlyclever.kucene.Document`s, or a column-oriented `ColumnBatch` with `addBatch`. The writer inverts text with the analyzer, separates repeated values of a field by its position and offset gaps, and encodes points, doc values and stored values as Lucene does, so the segments match what Lucene writes for the same documents (ADR-0008):

```kotlin
IndexWriter(directory, IndexWriterConfig().apply { setAnalyzer(StandardAnalyzer) }).use { writer ->
    writer.addDocument(Document.of(StringField("id", "1"), TextField("body", "quick brown fox", stored = true)))
    writer.commit()
}
```

**Write** at the lower level with `Lucene10IndexWriter`, which takes already-tokenized fields, so analyze text yourself (for example with an analyzer from `com.oddlyclever.kucene:kucene-core` or `com.oddlyclever.kucene:kucene-analysis`) and pass the tokens with their positions:

```kotlin
Lucene10IndexWriter(directory).use { writer ->
    val tokens = analyzer.tokenize("body", text).map { t -> TokenOccurrence(t.term.encodeToByteArray(), t.position) }
    writer.addDocument(Lucene10Document(listOf(
        IndexableField.Indexed.keyword("id", "doc-1"),
        IndexableField.Indexed("body", tokens),
        IndexableField.Stored("body", StoredValue.Text(text)),
    )))
    writer.commit()
}
```

`deleteDocuments(Term("id", "doc-1"))`, `updateDocuments`, `softUpdateDocument`/`softUpdateDocuments`, `updateDocValues`, `forceMergeDeletes`, and `deleteUnusedFiles` manage updates and deletions; `IndexWriter`/`IndexWriterConfig`/`LiveIndexWriterConfig`, `MergePolicy`/`TieredMergePolicy`/`LogMergePolicy`/`NoMergePolicy`/`SoftDeletesRetentionMergePolicy`, and `CheckIndex` (`Level`, `Options`, `Status`, `VerifyPointsVisitor`, `doCheck`, `exorciseIndex`) mirror Lucene's writer, merge policy, and integrity check APIs (`Analyzer` and `Similarity` remain in `com.oddlyclever.kucene:kucene-core`, and `MergeScheduler` omits JVM `Executor` hooks).

`Lucene10IndexWriter` merges with Lucene's default `TieredMergePolicy` (8 segments per tier, 16 MB floor, 5 GB maximum merged segment) and merges small segments on commit, as Lucene's `IndexWriter` does, so the same flushed segments merge the same way. Tune it with `Lucene10IndexWriterConfig(mergePolicy = TieredMergePolicy().setSegmentsPerTier(...))`, or pass `NoMergePolicy.INSTANCE` to keep every flushed segment. It flushes as Lucene's does, when buffered documents reach `ramBufferSizeMB` (16 by default) or, if set, `maxBufferedDocs` (disabled by default); its memory estimate is the same on every platform but not Lucene's JVM figure, so tests that need Lucene's exact segment boundaries set `maxBufferedDocs` on both sides.

The module also exposes `Lucene103BlockTreeTermsReader` (`iterator`, `size`, `checkIntegrity`), `Lucene103BlockTreeTermsWriter.validateSettings` (`DEFAULT_MIN_BLOCK_SIZE`/`DEFAULT_MAX_BLOCK_SIZE`), `FieldReader.intersect(CompiledAutomaton, ...)`, `Lucene104PostingsReader` (`newTermState`, `checkIntegrity`, `impacts`) / `Lucene104PostingsWriter.newTermState`, and Lucene's UniformSplit postings formats, `UniformSplitPostingsFormat` (with `RamUsageUtil`) and `STUniformSplitPostingsFormat` (with single-pass shared-terms merging via `STUniformSplitTermsWriter.merge` and `STMergingTermsEnum`) in package `com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit`. They write and read the same `.ustb`/`.ustd` files as Lucene, and Kucene registers the Lucene 10.4 postings they build on when you construct one.

For taxonomy faceting, `DirectoryTaxonomyWriter` (with `DiskOrdinalMap`, `WriterCache`/`LruWriterCache`, `defaultTaxonomyWriterCache`, `getCache`, `setCacheMissesUntilFill`), `DirectoryTaxonomyReader` (`getBulkOrdinals`, `getBulkPath`, `getChildren`, `getCommitUserData`, ref-counting, `setCacheSize`, `openIfChanged`), `FastTaxonomyFacetCounts`/`TaxonomyFacetIntAssociations`/`TaxonomyFacetFloatAssociations` (`getTopDims`, `childrenLoaded`, `siblingsLoaded`), `PrintTaxonomyStats.printStats`, and `SearcherTaxonomyManager` (`SearcherAndTaxonomy`) work over Lucene-compatible sidecar taxonomy indexes.

## Invariants and traps

**Nothing is visible until `commit`.** Readers see only the last commit. `close()` without a commit discards everything since the previous commit, just as `rollback()` does. The symptom is an index that is empty, or missing recent documents, when it is reopened.

**`Lucene10IndexWriter` does not analyze text.** (`IndexWriter` with core documents does.) `IndexableField.Indexed` takes `TokenOccurrence`s with explicit positions. Passing a whole sentence as one token produces a field that only matches the entire sentence.

**Stored and indexed are separate fields.** To both search a field and read it back, add an `Indexed` field and a `Stored` field with the same name.

**One writer at a time.** The writer holds `write.lock` in the directory until it is closed, and a second writer fails to obtain it.

**A reader is a snapshot.** Open a new reader after a commit to see new documents.

**Lucene 8.x indexes open only on request, and only for reading.** `Lucene10IndexReader.open(dir)` refuses an index with segments written by Lucene 8 with `IndexFormatTooOldException`, as Lucene's `DirectoryReader.open` does. Pass the minimum major version to accept, `Lucene10IndexReader.open(dir, 8)` or `open(commit, 8)`, to read it as Lucene's `DirectoryReader.open(commit, 8, null)` does. Segments written by Lucene 7 or earlier cannot be read at all. A writer cannot append to such an index; reindex it to write.

## What moved, and what it used to be called

This is the first release. Lucene's `IndexWriter(dir, IndexWriterConfig(analyzer))` with `Document`/`TextField` becomes `Lucene10IndexWriter(dir, Lucene10IndexWriterConfig())` with `Lucene10Document` and pre-tokenized `IndexableField`s. Lucene's `DirectoryReader.open(dir)` becomes `Lucene10IndexReader.open(dir)`, and `asStoreReader()` gives the `IndexReader` that `IndexSearcher` takes. Lucene 9.x indexes older than 9.9 are read through `com.oddlyclever.kucene:kucene-compat-lucene9`.

## What it is not for

It is not a replacement for a Lucene-based server. It reads and writes the files; replication, distribution and HTTP APIs are out of scope.

## Coming from Lucene

Where this module names or shapes an API differently from Apache Lucene, `docs/lucene-migration.md` in the repository names the Lucene class or method each Kucene API replaces, and `com.oddlyclever.kucene:kucene-lucene-api` offers Lucene-named aliases (`Term`, `BytesRef`, `SortField.Type`, `IOContext`). ADR-0017 lists what Kucene cannot do.

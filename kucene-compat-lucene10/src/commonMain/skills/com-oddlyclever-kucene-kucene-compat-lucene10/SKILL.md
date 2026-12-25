---
name: com-oddlyclever-kucene-kucene-compat-lucene10
description: >-
  Open, search and write Apache Lucene® 10 indexes from Kotlin Multiplatform:
  read an index that a Java application using Lucene wrote, search it with
  Lucene-identical BM25 scores, and write Lucene 10.6 indexes that Lucene can
  open. Add, update and delete documents with IndexWriter, commit, merge
  segments, search near real time, sort the index, count facets with a taxonomy,
  store vectors, and check an index for corruption. Use instead of running a JVM
  Lucene just to read or produce index files, for example to ship a prebuilt
  search index inside a mobile or web app, or to keep a search index on disk.
  Reads, appends to, merges and upgrades indexes written by every Lucene 9.x and
  10.x release, including quantized vectors, and reads Lucene 8.x indexes
  read-only. To write files that Lucene 9 can open, use
  com.oddlyclever.kucene:kucene-compat-lucene9.
license: Apache-2.0
metadata:
  version: "0.1.1"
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

`asStoreReader()` is an extension function, so import it from `com.oddlyclever.kucene.compat.lucene10` with the reader.

**Write with `IndexWriter`,** as in Lucene: set the analyzer on the config and add `com.oddlyclever.kucene.Document`s. The writer analyzes the text and encodes points, doc values and stored values as Lucene does, so the segments match what Lucene writes for the same documents:

```kotlin
IndexWriter(directory, IndexWriterConfig().apply { setAnalyzer(StandardAnalyzer) }).use { writer ->
    writer.addDocument(Document.of(StringField("id", "1"), TextField("body", "quick brown fox", stored = true)))
    writer.commit()
}
```

It updates and deletes by term (`Term("id", "1")` from this module's package), soft-deletes, updates doc values in place, merges, and copies other indexes in, under Lucene's method names.

**Write already-tokenized text with `Lucene10IndexWriter`,** the lower-level writer. You analyze the text and pass tokens with their positions:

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

`StoredValue` here is `com.oddlyclever.kucene.compat.lucene.StoredValue`. The type of the same name in `com.oddlyclever.kucene.store.index` does not compile here.

**Search what is not committed yet.** `DirectoryReader.open(writer)` opens a near-real-time reader over an `IndexWriter`, and `DirectoryReader.openIfChanged` refreshes it. `SearcherManager(writer)` does both for searches that run while indexing continues. These are functions in this module's package, so import them from `com.oddlyclever.kucene.compat.lucene10`.

**Tune merging and flushing** on the config. The defaults are Lucene's: `TieredMergePolicy`, and a flush when buffered documents reach 16 MB. `NoMergePolicy.INSTANCE` keeps every flushed segment.

**Count facets by category** with `DirectoryTaxonomyWriter`, which keeps the categories in a second directory beside the index, and `FastTaxonomyFacetCounts` over a `DirectoryTaxonomyReader`. **Check an index for corruption** with `CheckIndex(directory)`.

## Invariants and traps

**`close()` commits on one writer and discards on the other.** `IndexWriter.close()` commits first, as Lucene's does; `setCommitOnClose(false)` on its config or `rollback()` discards instead. `Lucene10IndexWriter.close()` always discards everything since the last commit. The symptom is an index that is empty, has no `segments_N` file, or is missing recent documents when it is reopened. Call `commit()` yourself on either.

**A reader is a snapshot.** A reader opened on a directory sees only the last commit, and never changes. Open a new one after a commit to see new documents.

**`Lucene10IndexWriter` does not analyze text.** `IndexableField.Indexed` takes `TokenOccurrence`s with explicit positions. Passing a whole sentence as one token produces a field that only matches the entire sentence. With it, stored and indexed are also separate: to search a field and read it back, add an `Indexed` and a `Stored` field with the same name.

**One writer at a time.** The writer holds `write.lock` in the directory until it is closed, and a second writer throws `LockObtainFailedException`.

**Appending to a Lucene 9 index makes it a Lucene 10 index.** New and merged segments are written in the Lucene 10.6 format, and Lucene 9 cannot open the index afterwards.

**Lucene 8.x indexes open only on request, and only for reading.** `Lucene10IndexReader.open(dir)` refuses an index with segments written by Lucene 8 with `IndexFormatTooOldException`, as Lucene's `DirectoryReader.open` does. Pass the minimum major version to accept, `Lucene10IndexReader.open(dir, 8)`, to read it as Lucene's `DirectoryReader.open(commit, 8, null)` does. Segments written by Lucene 7 or earlier cannot be read at all. A writer cannot append to such an index; reindex it to write.

**Segment boundaries can differ from Java's.** Kucene estimates buffered memory the same way on every platform, but not with Lucene's JVM figure. A test that compares segments with Lucene's sets `maxBufferedDocs` on both sides.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is `org.apache.lucene.index`, and Kucene differs from it:

- Lucene's `new IndexWriter(dir, new IndexWriterConfig(analyzer))` is `IndexWriter(dir, IndexWriterConfig().apply { setAnalyzer(analyzer) })`. `Lucene10IndexWriter` is not its replacement; it is the lower-level writer for tokens you made yourself.
- Lucene's `DirectoryReader.open(dir)` is `DirectoryReader.open(dir)` with this module's import, or `Lucene10IndexReader.open(dir)`, whose `asStoreReader()` gives the `IndexReader` that `IndexSearcher` takes.
- `Term` for the writer is `com.oddlyclever.kucene.compat.lucene10.Term`. Queries take the field and text as two strings instead.
- There is no `lucene-backward-codecs` to add: the older formats are read by this module.
- `addIndexes(Directory...)` rewrites older segments in the Lucene 10.6 format where Lucene copies their files unchanged. `addIndexes(CodecReader...)` takes readers over Lucene 10 segments only.
- Merge schedulers have no `Executor` hooks.

`com.oddlyclever.kucene:kucene-lucene-api` has Lucene-named aliases (`Term`, `BytesRef`, `SortField.Type`, `IOContext`) for code being ported.

## What it is not for

It is not a replacement for a Lucene-based server. It reads and writes the files; distribution and HTTP APIs are out of scope. Copying a live index to other nodes is `com.oddlyclever.kucene:kucene-replicator`.

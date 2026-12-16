# The Lucene-format writer takes core documents and column batches

ADR-0008 · 2026-12-16 · Status: accepted
Keywords: IndexWriter, IndexWriterConfig, Analyzer, Document, ColumnBatch, addBatch, kucene-compat-lucene10, kucene-core, module layering

## Context

Lucene's `IndexWriter` takes documents made of `Field`s, analyzes their text with the `Analyzer` from its `IndexWriterConfig`, and since 10.6 also takes column-oriented `ColumnBatch`es (`addBatch`). Kucene splits these across two modules. The document model, analyzers and column API live in `kucene-core`; the writer that produces Lucene-format segments lives in `kucene-compat-lucene10`, which until now depended only on the storage modules below core. Its own `Lucene10Document` takes fields already analyzed into tokens.

That layering left the Lucene writer unable to accept a core `Document`, an `Analyzer` or a `ColumnBatch`, so `IndexWriterConfig.getAnalyzer`, `IndexWriter.addDocument(Document)` and `IndexWriter.addBatch` had no counterpart, and code ported from Lucene could not write a Lucene index from its documents.

## Decision

**`kucene-compat-lucene10` depends on `kucene-core` (`api`), and its writer accepts core documents and column batches.**

- `IndexWriterConfig` carries an `Analyzer`, as Lucene's does.
- The writer converts a core `Document` into its own field model as Lucene's indexing chain would: text analyzed with the configured analyzer, multiple values of a field separated by the analyzer's position and offset gaps, keyword fields indexed as single terms, and points, doc values and stored values encoded as Lucene encodes them.
- `addBatch` and `updateDocuments(term, ColumnBatch)` index a column batch through the same conversion, document by document, which gives the segment Lucene's column path produces.
- `Lucene10Document` stays as the low-level, pre-analyzed entry point.

## Consequences

- Code ported from Lucene writes Lucene-format indexes from its own documents and batches.
- Depending on `kucene-compat-lucene10` now brings in `kucene-core`. Both are pure common Kotlin, and every module that used the writer outside tests already depended on core.
- `kucene-core` must never depend on a format module, or the graph would cycle; the in-memory index stays core's own writer.

## Alternatives rejected

- **A separate bridge module:** one more artifact for users to find, for a dependency nearly every writer user already has.
- **A second document and column API at the format level:** two models of the same thing, and Lucene code would still not compile against the writer.

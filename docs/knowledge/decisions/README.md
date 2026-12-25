# Architecture Decision Records

One hard-to-reverse choice per record, with the forces behind it and the alternatives that lost. The decision is append-only: reversing it takes a new record that supersedes this one. Facts that turn out wrong are corrected in place under `## Corrections`. An investigation that has not landed on a decision belongs in Research instead.

| ID | Decision | Status |
|---|---|---|
| [ADR-0001](ADR-0001-split-storage-lucene-and-native.md) | Split index storage into a Lucene-format module and a Kucene-native module behind one interface | superseded by ADR-0002 |
| [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md) | Read and write Lucene format, with one storage module per Lucene major version plus the native format | accepted |
| [ADR-0003](ADR-0003-browser-opfs-commit-durability.md) | Browser OPFS commit durability via dual-superblock container | accepted |
| [ADR-0004](ADR-0004-one-query-execution-model.md) | One query execution model for built-in and custom queries | accepted, implemented |
| [ADR-0005](ADR-0005-ordinal-sorted-doc-values.md) | Ordinal-based sorted doc values | accepted |
| [ADR-0006](ADR-0006-locale-dates-in-query-parsers.md) | Locale-aware date ranges in the query parsers | accepted |
| [ADR-0007](ADR-0007-lucene-api-left-out.md) | Lucene API that Kucene leaves out | accepted |
| [ADR-0008](ADR-0008-lucene-writer-takes-core-documents.md) | The Lucene-format writer takes core documents and column batches | accepted |
| [ADR-0009](ADR-0009-spatial-extras-shape-model.md) | Spatial shape model and prefix-tree indexing for kucene-spatial-extras | accepted |
| [ADR-0010](ADR-0010-opennlp-analysis-architecture.md) | Pure-Kotlin OpenNLP model inference and pipeline architecture for kucene-analysis-opennlp | accepted |
| [ADR-0011](ADR-0011-near-real-time-replication.md) | Near-real-time replication in kucene-replicator | accepted |
| [ADR-0012](ADR-0012-read-lucene-8-indexes.md) | Read Lucene 8.x indexes in kucene-compat-lucene10 | accepted |
| [ADR-0013](ADR-0013-icu-analysis-on-unicode-16-data.md) | ICU analysis on Kucene's own Unicode 16 data | accepted |
| [ADR-0014](ADR-0014-backward-codecs-by-behaviour.md) | Cover lucene-backward-codecs by behaviour, tested on Lucene's own indexes | accepted |
| [ADR-0015](ADR-0015-lucene-tiered-merge-policy-by-default.md) | Merge with Lucene's TieredMergePolicy by default | accepted |
| [ADR-0016](ADR-0016-flush-by-ram-like-lucene.md) | Flush by a platform-independent RAM estimate, with Lucene's defaults | accepted |
| [ADR-0017](ADR-0017-kotlin-api-shapes-with-lucene-behaviour.md) | Keep Kotlin API shapes where they differ from Lucene's, and test the behaviour | accepted |
| [ADR-0018](ADR-0018-publish-as-kotlin-archives.md) | Publish under com.oddlyclever.kucene as Kotlin Archives | accepted |
| [ADR-0019](ADR-0019-points-and-doc-values-in-native-v1.md) | Store points and doc values in the native v1 format, in Lucene's encoding | accepted |

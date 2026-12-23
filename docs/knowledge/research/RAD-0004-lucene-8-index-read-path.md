# RAD-0004: Reading Lucene 8.x indexes

RAD-0004 · 2026-12-16 · Status: concluded, see [ADR-0012](../decisions/ADR-0012-read-lucene-8-indexes.md)

## Question

Should Kucene read indexes written by Lucene 8.x, and if so, which parts of `lucene-backward-codecs` does that take?

## What Lucene 10.6 does

`DirectoryReader.open` refuses an index whose segments were written before the previous major version (`Version.MIN_SUPPORTED_MAJOR`, 9 for Lucene 10). The overloads `DirectoryReader.open(Directory, int minSupportedMajorVersion, Comparator<LeafReader>)` and `DirectoryReader.open(IndexCommit, int minSupportedMajorVersion, Comparator<LeafReader>)` lower that floor for reading. `SegmentInfos.readCommit` then accepts `segments_N` files from format `VERSION_74` (Lucene 7.4) onward, and refuses any segment whose minimum version is below the floor with `IndexFormatTooOldException`. The index stays read-only: an `IndexWriter` still refuses it.

Lucene 10.6's `lucene-backward-codecs` registers the Lucene 8.x codecs `Lucene80`, `Lucene84`, `Lucene86` and `Lucene87`. It has no 7.x codec, so a segment written by Lucene 7 cannot be read even with a lower floor; in practice the read path covers segments written by Lucene 8.0 to 8.11.

## How often it is needed

Lucene 8 is the format written by Elasticsearch 7.x, OpenSearch 1.x and Solr 8.x, all widely deployed and, for Elasticsearch 7.17, still in extended support. Elasticsearch 9 keeps a read-only "archive indices" mode for old snapshots, which shows demand for searching old data without reindexing; OpenSearch 3 instead requires reindexing anything created before 2.x. An application moving to Kucene with existing Lucene 8 data either reads it in place or reindexes from source, and the source is not always kept.

## What it takes

61 source files in Lucene 10.6's `backward_codecs` packages, none of which Kucene has today:

- **Commit and segment metadata:** `segments_N` formats `VERSION_74` and `VERSION_86`; `Lucene70SegmentInfoFormat`, `Lucene86SegmentInfoFormat`; `Lucene60FieldInfosFormat`.
- **Files and deletes:** `Lucene50CompoundFormat` / `Lucene50CompoundReader`, `Lucene50LiveDocsFormat`.
- **Stored fields and term vectors:** `Lucene50StoredFieldsFormat` and `Lucene50CompressingStoredFieldsReader` (with `FieldsIndexReader` and `LegacyFieldsIndexReader`), `Lucene87StoredFieldsFormat` with its LZ4 and Deflate preset-dictionary modes, `Lucene50TermVectorsFormat` / `Lucene50CompressingTermVectorsReader`.
- **Terms and postings:** `Lucene40BlockTreeTermsReader` (and its enums), `Lucene50PostingsFormat` (Lucene 8.0) and `Lucene84PostingsFormat` with `ForUtil`, `ForDeltaUtil`, `PForUtil` and the skip readers.
- **Doc values and norms:** `Lucene80DocValuesFormat` / `Lucene80DocValuesProducer`, `Lucene80NormsFormat`, `IndexedDISI`.
- **Points:** `Lucene60PointsFormat`, `Lucene86PointsFormat`.
- **Codecs:** `Lucene80Codec`, `Lucene84Codec`, `Lucene86Codec`, `Lucene87Codec`, wired into the codec lookup the segment reader uses.

Only readers are needed: Lucene 10.6 ships no 8.x writers outside its test framework.

## Testing

Differential tests need indexes written by Lucene 8.x. Lucene 8 and Lucene 10.6 cannot share a classpath, so the fixtures are prebuilt: either Lucene's own backward-compatibility indexes (`index.8.*.zip` in the Lucene repository's `backward-codecs` tests, Apache-2.0), or indexes written once by a separate Lucene 8.11 build. Each fixture is opened by Lucene 10.6 with `minSupportedMajorVersion = 8` and by Kucene, and every document, term, posting, doc value, point and stored field is compared.

## Recommendation

Build it, inside `kucene-compat-lucene10` next to the 9.x and 10.0–10.3 readers it already has, because the read path is `Lucene10IndexReader`'s and the 8.x codecs are only ever reached through it. Port the two `DirectoryReader.open` overloads with Lucene's validation and errors, then the formats above. The work splits cleanly into metadata, files, stored fields and term vectors on one side, and terms, postings, doc values, norms and points on the other.

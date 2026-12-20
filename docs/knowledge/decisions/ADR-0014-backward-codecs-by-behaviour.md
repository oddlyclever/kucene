# Cover lucene-backward-codecs by behaviour, tested on Lucene's own indexes

ADR-0014 · 2026-12-17 · Status: accepted
Keywords: backward codecs, Lucene90, Lucene91, Lucene92, Lucene94, Lucene95, HNSW, IndexUpgrader, backward_index, IndexFormatTooOldException

## Context

Lucene 10.6's `lucene-backward-codecs` is what lets it open indexes written by older releases: the Lucene 8.x codecs (ADR-0012), the Lucene 9.x and 10.0-10.5 codecs, their postings, field infos and vector formats, and the codec-name check that refuses anything older. Most of its classes are package-private codecs and formats reached only through Lucene's SPI, and the rest are writers that only Lucene's tests use to produce old formats. A class-by-class port would reproduce that plumbing; what users depend on is which indexes open, what they contain, and what happens when they are merged or upgraded.

Lucene ships the evidence: `lucene/backward-codecs/src/test/org/apache/lucene/backward_index/` holds indexes written by every release, plain and compound, index-sorted, with doc-values updates, empty, with many terms, and with int7 HNSW vectors, plus indexes from Lucene 2 to 7 that must be refused.

## Decision

**Kucene covers `lucene-backward-codecs` by behaviour: every index Lucene 10.6 opens, Kucene opens with identical contents, merges and upgrades identically, and every index Lucene refuses, Kucene refuses; the proof is Lucene's own backward-compatibility indexes.**

- `kucene-compat-lucene10` reads segments of every 9.x codec: `Lucene90` to `Lucene95` through the `Lucene90` segment info, field infos (up to `Lucene92`) and postings formats, and their HNSW vector formats (`Lucene90HnswVectorsFormat` to `Lucene95HnswVectorsFormat`, in `Lucene9xHnswVectorsFormats`), alongside the `Lucene99`, `Lucene912` and 10.x codecs it already read.
- Postings are opened per field from the `PerFieldPostingsFormat` attributes, as Lucene's per-field codec does, so a segment mixing postings formats reads correctly.
- The writer appends to, merges and upgrades 9.0+ indexes. `upgrade()` and `IndexUpgrader` follow Lucene's `IndexUpgrader` with its default `TieredMergePolicy`: several old segments merge into one, largest first.
- An unknown `Lucene*` codec is refused with `IndexFormatTooOldException`, as Lucene's `SegmentInfos.readCodec` does.
- Parity is tested on every backward-compatibility index Lucene 10.6 ships for 8.x, 9.x and 10.0-10.5 (field infos, stored fields, terms, postings, norms, doc values, points, vectors and term vectors, and KNN results), on force-merged and upgraded copies compared with Lucene's own merge and upgrade, and on the first release of each of Lucene 2 to 7 (plus the 7.0 sorted, doc-values-update, empty and many-terms indexes and the invalid sorted 7.5 index), which both refuse.
- Writers for old formats are not ported: Lucene 10.6 never writes them, and its own tests are their only users.

## Consequences

- The README's claim of class-by-class coverage has a documented exception: backward codecs are covered by these tests rather than by same-named classes.
- Indexes written with Lucene's test-only `Asserting` codec (some 10.4+ int7 HNSW samples) are refused, as Lucene 10.6 without its test framework refuses them.
- Merges outside upgrades use the writer's default `TieredMergePolicy`, Lucene's own since ADR-0015, so the force-merge tests run both writers with their defaults.

## Alternatives rejected

- **Porting every backward-codecs class by name:** reproduces SPI codecs and test-only writers whose behaviour the reader already delivers, and tests nothing a name scan does not.
- **Supporting only the formats seen in the wild:** Lucene 10.6 opens every 9.x index, so anything less is a parity gap a user meets only when their old index fails to open.

# Merge with Lucene's TieredMergePolicy by default

ADR-0015 · 2026-12-18 · Status: accepted
Keywords: TieredMergePolicy, MergePolicy, MergeContext, merge-on-commit, findFullFlushMerges, noCFSRatio, forceMerge, segment order

## Context

`Lucene10IndexWriter` chose merges with its own tiered policy, `TieredSegmentMergePolicy`, which counted segments by document count and was configured through `segmentsPerTier`, `maxMergeAtOnce` and `floorSegmentDocs` on the writer config. Lucene's `IndexWriter` uses `TieredMergePolicy`, which sizes segments in bytes after deletes, merges small segments on commit, and decides after a merge whether the merged segment is a compound file. The two picked different segments, so the same documents written through both writers ended in different segments in a different order. Search results agreed, but document ids, tie-breaking order, and scores on indexes with deletes drifted, and `forceMerge` on an old index produced a different segment from Lucene's.

Kucene is unreleased, so changing the default and removing the old knobs breaks no published user.

## Decision

**`Lucene10IndexWriter` uses a port of Lucene 10.6's `TieredMergePolicy` as its default, and calls every merge policy the way Lucene's `IndexWriter` does.**

- `TieredMergePolicy` is ported with its defaults, setters and selection logic: natural merges, forced merges, forced-deletes merges and the full-flush size limit.
- `MergePolicy` gains Lucene's `MergeContext` overloads, `size`, `isMerged` and `useCompoundFile(infos, mergedInfo, mergeContext)` with `noCFSRatio` and `maxCFSSegmentSize`.
- The writer passes a `MergeContext` (byte sizes from the directory, delete counts), runs every merge in a returned specification, merges small segments on commit through `findFullFlushMerges`, tells `findForcedMerges` which segments are originals, puts a merged segment where the first segment it replaces stood, and asks the policy whether a merged segment becomes a compound file after writing it.
- `TieredSegmentMergePolicy` and the writer config's `segmentsPerTier`, `maxMergeAtOnce` and `floorSegmentDocs` are removed; `TieredMergePolicy` is configured instead.
- The taxonomy writer uses `LogByteSizeMergePolicy` and `IndexRearranger` uses `NoMergePolicy`, as their Lucene counterparts do.
- Parity is tested by comparing every policy call with Lucene's on randomized segment sets across five settings, and end to end by force-merging every Lucene sample index with both writers' defaults and comparing the results document by document.

## Consequences

- Given the same flushed segments, Kucene merges them as Lucene does, so document order and scores on indexes with deletes match.
- Flush points still differ: Lucene flushes by RAM (16 MB by default) and Kucene by `maxBufferedDocs`, so an identical document stream can still produce different segments before any merge. That is a separate gap.
- Tests that relied on small tiers or document-count floors now configure `TieredMergePolicy` or `NoMergePolicy` explicitly.

## Alternatives rejected

- **Keep the built-in policy and document the difference:** leaves document ids and scores differing from Lucene on any index that merges, which is most of them.
- **Port the policy but keep it opt-in:** users who never configure a policy, the common case, would keep diverging from Lucene.

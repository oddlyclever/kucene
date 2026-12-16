# Read Lucene 8.x indexes in kucene-compat-lucene10

ADR-0012 · 2026-12-16 · Status: accepted
Keywords: backward codecs, Lucene80, Lucene84, Lucene86, Lucene87, minSupportedMajorVersion, IndexFormatTooOldException, read-only

## Context

Lucene 10.6 opens an index only if its segments derive from Lucene 9 or later, but `DirectoryReader.open(commit, minSupportedMajorVersion, sorter)` lowers that floor for reading, and its `lucene-backward-codecs` module carries the Lucene 8.x codecs that make segments written by Lucene 8.0 to 8.11 readable. Lucene 8 is the format of Elasticsearch 7.x, OpenSearch 1.x and Solr 8.x, so a great deal of existing data is in it. RAD-0004 has the inventory and the evidence.

## Decision

**`kucene-compat-lucene10` reads Lucene 8.x indexes read-only, through the same minimum-version API Lucene uses, with every format of Lucene 10.6's 8.x codecs ported in common Kotlin.**

- `Lucene10IndexReader.open(dir)` keeps Lucene's floor of 9 and refuses older segments with `IndexFormatTooOldException`. `open(dir, minSupportedMajorVersion)` and `open(commit, minSupportedMajorVersion)` lower it, as Lucene's overloads do.
- The `Lucene80`, `Lucene84`, `Lucene86` and `Lucene87` codecs are read with ports of the formats they use: segment infos (`Lucene70`, `Lucene86`), field infos (`Lucene60`), compound files and live docs (`Lucene50`), stored fields (`Lucene50` and `Lucene87` modes), term vectors (`Lucene50`), block-tree terms (`Lucene40`), postings (`Lucene50`, `Lucene84`), doc values and norms (`Lucene80`), and points (`Lucene60`, `Lucene86`), with the big-endian file reading and legacy packed integers they depend on. They live under `codecs.lucene8x`, beside the 9.x and 10.x readers the module already has, and feed the same segment reader.
- Only readers are ported. Lucene 10.6 has no 8.x writers, and a writer refuses such an index.
- Parity is tested on Lucene's own backward-compatibility indexes for 8.0, 8.4, 8.5, 8.6, 8.7 and 8.11, compound and not, opened by Lucene 10.6 and by Kucene and compared field by field.

## Consequences

- Applications moving to Kucene can search existing Lucene 8 data in place, or read it to reindex.
- Segments written by Lucene 7 or earlier stay unreadable, as in Lucene 10.6, which ships no 7.x codec.
- The module carries about sixty more source files that only ever read.

## Alternatives rejected

- **A separate module for the 8.x formats:** the read path is `Lucene10IndexReader`'s and the 8.x codecs are only ever reached through it, so a separate module would need a plug-in point Lucene itself does not have, for no gain in what users depend on.
- **Leaving Lucene 8 to a reindex outside Kucene:** that is the opposite of Lucene parity, since Lucene 10.6 reads these indexes.

# Read and write Lucene format, with one storage module per Lucene major version

ADR-0002 · 2026-12-05 · Status: accepted · Supersedes ADR-0001
Keywords: write Lucene index, read Lucene index, Lucene 9, Lucene 10, Lucene912Codec, Lucene104Codec, backward codecs, codec per version, storage modules, module per version, common storage interface, native format, read-only vs read-write, YAGNI vs cohesion

## Context

ADR-0001 split storage into a shared interface, one Lucene-format module and a native module, built together. It left two things open: whether Kucene ever **writes** Lucene's format, and which **Lucene versions** it reads. The research in RAD-0001 recommended read-only first. Both are now decided, and the decision changes ADR-0001's single Lucene module, so this record supersedes it.

The deciding principle is cohesion over early limits. When the end product is already known, building toward it from the start is cheaper than building a smaller thing and changing paths later. YAGNI still applies to work nobody intends to do; it does not justify designing an interface against half of a known requirement. Reading and writing stress an interface differently: read-only code can lean on Lucene's file layout, while a writer forces the interface to express everything a segment contains. Designing for only one of them now would mean reworking the interface later.

How different are Lucene 9.x and 10.x on disk? Comparing the `lucene-core` 10.6.0 jar (current, read-write formats) with the 10.x `lucene-backward-codecs` API listing (legacy formats):

| Format | Lucene 9.12 codec (`Lucene912Codec`) | Lucene 10.6 codec (`Lucene104Codec`) |
|---|---|---|
| Postings | `Lucene912PostingsFormat` | `Lucene104PostingsFormat` (after 101 and 103 in between) |
| Terms dictionary | `lucene90.blocktree`, FST terms index | `lucene103.blocktree`, prefix-trie terms index |
| Quantized vectors | `Lucene99ScalarQuantizedVectorsFormat` | `Lucene104ScalarQuantizedVectorsFormat` and the HNSW variant |
| Stored fields, norms, doc values, points, live docs, compound files, term vectors | `Lucene90*` | same `Lucene90*` |
| Field infos / segment info / HNSW graph | `Lucene94` / `Lucene99` / `Lucene99Hnsw` | same |

So the two majors differ in **postings, the terms index and quantized vectors**, which are the hardest formats to implement, and share everything else. Even within 10.x, the default codec changed four times (`Lucene100`, `Lucene101`, `Lucene103`, `Lucene104`). Lucene itself handles this by assembling each codec from versioned per-format implementations and keeping retired ones as read-only backward codecs.

## Decision

We read **and** write Lucene's format from the start, with one storage module per Lucene major version, alongside the native format, all behind one common storage interface:

1. **Storage interface module.** The random-access directory and `IndexInput`/`IndexOutput` layer, and the read and write contracts for segments, terms, postings, norms, stored fields, doc values, points and vectors. Query and indexing code depend only on this.
2. **`kucene-compat-lucene`: the shared Lucene base.** The per-format implementations that Lucene 9.x and 10.x have in common: the `Lucene90*` stored fields, norms, doc values, points, live docs, compound and term vector formats, plus field infos, segment info, the HNSW graph, `segments_N` handling, codec headers and footers, LZ4, and the building blocks both terms dictionaries need (the FST used by 9.x and the prefix trie used by 10.3+). Each version module depends on it, so shared formats exist exactly once.
3. **Lucene 10 module**, on `kucene-compat-lucene`. Reads and writes `Lucene104Codec`, producing indexes real Lucene 10.x opens. It also reads the earlier 10.x codecs (`Lucene100`, `Lucene101`, `Lucene103`), as Lucene's backward codecs do.
4. **Lucene 9 module**, on `kucene-compat-lucene`. Reads and writes `Lucene912Codec`, producing indexes real Lucene 9.x opens, and reads the earlier 9.x codecs.
5. **Native format, built the same way**: a native base plus a module per native format version, so the native format can change without breaking indexes written by an earlier version. It reuses `kucene-compat-lucene` building blocks wherever Lucene's approach already fits, and departs from Lucene only where its own design is **truly simpler or more efficient, or where Lucene's approach does not work well in a Kotlin Multiplatform environment**. RAD-0001 records which parts meet that bar and why. A part that doesn't meet it uses Lucene's encoding.

Each version module **writes its major's newest codec** and reads that major's older ones. Correctness is proved by round-tripping in `jvmTest`: indexes written by real Lucene of that major are read by Kucene, and indexes written by Kucene are opened and searched by real Lucene of that major, with results compared. Supporting a future major (Lucene 11) means adding a module, plus moving any format it retires into the read-only side, without touching the interface.

All the modules are built together, as ADR-0001 required, so the interface is shaped by two Lucene generations and the native format from day one. Module names are not part of this decision (see Open questions).

### Alternatives that lost

- **Read-only Lucene support first** (RAD-0001's recommendation, and ADR-0001's deferral). It lost on cohesion: write support is intended, and an interface designed for reading alone would have to change when writing arrives.
- **One Lucene module for every version.** It's simpler to start with. It lost because version-specific code for postings and terms would accumulate in one module, and every user would carry every generation. A module per major keeps each one small and makes adding a version an addition rather than an edit.
- **A module per codec version (100, 101, 103, 104 and so on).** It lost because those codecs differ in one or two formats each. Splitting at that grain means a dozen modules mostly re-exporting shared code. Per major version matches what interoperability requires: a Lucene major reads its own older codecs.
- **Duplicating shared formats in each version module.** It lost because a fix to a shared format would have to be made twice. The `kucene-compat-lucene` base mirrors how Lucene keeps `Lucene90*` formats in use across both majors.
- **A native format designed from scratch.** It lost to "reuse Lucene's encoding unless there is a reason not to": once Kucene implements Lucene's formats anyway, every native departure is extra code to maintain, so each one has to earn its place on simplicity, efficiency or KMP fit.
- **Native only, or Lucene only.** These were rejected in ADR-0001 for reasons that still hold.

## Consequences

**Easier:**
- Kucene can produce indexes that existing Lucene 9 and 10 deployments, and the tools built on them, open directly, not just consume theirs.
- Writing gives a strong test: a Kucene-written index searched by real Lucene catches encoding mistakes that read-only tests would miss.
- Each version module is self-contained, so adding Lucene 11 is a new module.

**Harder:**
- This is much more work up front: writers for the hardest formats (block-packed postings with impacts, the block-tree terms dictionary with both an FST and a trie index, compressed stored fields, HNSW graphs) in two generations, on top of readers.
- A writer has to match Lucene's choices closely enough that real Lucene accepts the result: checksums, codec headers, segment metadata, `segments_N` generations and index-created version fields.
- Three storage implementations (two Lucene majors and the native format) make the interface harder to evolve. Every change to it has to land in all of them.

**Given up:**
- A small first release. The first storage milestone now includes Lucene writers.

## Open questions

- Module names other than `kucene-compat-lucene`. Illustrative only: `kucene-store` for the interface, `kucene-compat-lucene9`, `kucene-compat-lucene10`, `kucene-native` and `kucene-native-v1`.
- How far back each version module reads: every 9.x codec from `Lucene90`, or only the later ones. Lucene 10 reads all of 9.x.
- How commits are made durable in the browser (from RAD-0001).

## References

- Supersedes [ADR-0001](ADR-0001-split-storage-lucene-and-native.md)
- [RAD-0001](../research/RAD-0001-native-storage-format.md): native format research, including the I/O findings this decision keeps
- Evidence: `lucene-core` 10.6.0 jar contents (inspected 2026-12-05) and the [Lucene 10.4 backward-codecs class index](https://lucene.apache.org/core/10_4_0/backward-codecs/allclasses-index.html)

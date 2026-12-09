# What should Kucene's native index storage format be?

RAD-0001 · 2026-12-04
Keywords: native storage format, segment format, kseg, compound file, segments_N, commit, crash safety, fsync, term dictionary, FST, front coding, prefix trie, postings encoding, frame of reference, FOR, PFOR, VInt, roaring bitmaps, block-max WAND, norms, SmallFloat, stored fields, LZ4, mmap, pread, OPFS, kotlinx-io random access, Directory, IndexInput, Tantivy, Bleve, zap, SQLite FTS5
Measured against: Apache Lucene 10.6.0 (`lucene-core` jar, inspected 2026-12-04), kotlinx-io 0.9.2 (`kotlinx-io-core-jvm` jar, inspected 2026-12-04). Nothing was benchmarked.

## Question

ADR-0001 splits storage into a shared interface, a module that reads real Lucene indexes, and a Kucene-native format. This log works out what the native format should be: how segments and commits work, how terms and postings are encoded, what the I/O layer looks like on each target, and where the shared interface sits. The native format must stay pure Kotlin Multiplatform and suit phones, desktop native, the JVM and the browser.

Two positions were researched independently and then critiqued against each other: position A and position B below. This log merges them. Where the two disagreed, the disagreement is recorded, with how it was resolved or left open.

## Trail

### Prior art

| | Apache Lucene 10 | Tantivy (Rust) | Bleve scorch/zap (Go) | SQLite FTS5 |
|---|---|---|---|---|
| Segments | Immutable; 8 to 12 files per segment, optionally packed into `.cfs`/`.cfe` | Immutable, UUID-named, several files each, plus one `meta.json` | Immutable, one `.zap` file per segment | None: B-tree pages in a SQL table, mutated in place |
| Term dictionary | Front-coded `.tim` blocks; since the 10.3 block tree, a prefix trie index (`TrieBuilder`) instead of an FST | `fst` crate, mapping term to ordinal to term info | `vellum` FST | B-tree term pages |
| Postings | 256-int FOR/PFOR blocks with a VInt tail, plus impacts | 128-int bit-packed blocks with a VInt tail | Roaring bitmaps plus location streams | Delta varints, with positions interleaved |
| Stored fields | Chunked LZ4 or Deflate | Chunked LZ4 or Zstd | Snappy chunks | Ordinary table rows |
| Commit | Generational `segments_N`, two-phase fsync, CRC32 footers | One `meta.json` swapped atomically | Root metadata plus immutable `.zap` files | WAL or rollback journal |
| Deletes | Generational `.liv` bitsets | Alive-bitset files keyed by segment ID and opstamp | Bitmap per segment | Row deletes |

What each one taught us:
- **Lucene** is the reference for correctness and BM25 behaviour, and its commit protocol is the one to copy. Its codec is too large to mirror in a small native writer. Lucene 10.3 itself swapped the FST in its terms index for a simpler prefix trie (verified: `org.apache.lucene.codecs.lucene103.blocktree.TrieBuilder` in the 10.6.0 jar). That supports leaving the FST out.
- **Tantivy** shows that 128-int bit-packing plus immutable segments is enough for a fast engine. Its single overwritten `meta.json` is weaker than generational commit files.
- **Bleve's** single-file `.zap` segment shows that one file per segment keeps things simple. Roaring bitmaps suit pure doc-ID set algebra, but BM25 needs a term frequency for every doc, so parallel arrays are needed anyway. Bleve's earlier key-value "upsidedown" index was replaced by scorch for performance. That's from memory, unverified.
- **SQLite FTS5** shows the cost of interleaving positions with doc lists: non-phrase queries pay to skip them. A mutable B-tree is the wrong shape for packed postings.

### Options weighed and rejected

- **SQLite as the store** (via SQLDelight, or SQLite compiled to wasm on the web). It's durable and well proven. It was rejected because it means a native dependency on every target and a wasm binary on the web, and an inverted index stored as B-tree rows reads far slower than packed postings. Both positions agreed.
- **A key-value/LSM-backed inverted index.** It was rejected for the same reason Bleve moved away from it. Both positions agreed.
- **Lucene's own format as the native format.** ADR-0001 already rejected this.
- **`kotlinx-io` as the random-access read layer.** It was rejected after inspecting the 0.9.2 jar. `kotlinx.io.files.FileSystem` exposes `source`/`sink` (sequential `RawSource`/`RawSink`), `atomicMove`, `delete`, `list` and `metadataOrNull`, and has no seek, positional read, mmap, fsync or lock. Random access is an open feature request (kotlinx-io#397). Emulating seek by skipping from byte 0 makes every term lookup O(file size). Okio has random-access `FileHandle`s, but not on JS. ADR-0001's first wording ("over `kotlinx-io`") was corrected because of this finding.

### Where the two positions agreed from the start

Both positions landed on the same core design:
- immutable segments, generational `segments_N` commit files, and per-segment live-docs bitsets with their own generation
- one compound file per segment
- front-coded term blocks with no FST in v1
- 128-doc bit-packed postings, with positions in a separate stream
- 1-byte SmallFloat norms
- chunked stored fields with optional pure-Kotlin LZ4
- little-endian encoding, a magic number and format version, and CRC32 checksums
- a synchronous random-access I/O layer implemented per target
- single writer, many snapshot readers

### Disagreements, and how each landed

1. **The commit sequence.** Position A had the next `segments_N` written in place and then the directory synced. Position B pointed out that a crash mid-write leaves a corrupt `segments_N`, and asked for Lucene's full sequence: write `pending_segments_N`, sync it, rename it atomically to `segments_N`, then sync the directory. *Resolved: adopt position B's sequence.* On the web, OPFS has no directory fsync, and a sync access handle locks its file exclusively, so the web directory needs its own documented equivalent.
2. **The shape of the I/O boundary.** Position A proposed a stateless primitive (`size`, `readFully(pos, dst)`). Position B proposed Lucene's stateful `IndexInput` (`seek`, `slice`, `clone`, `readVInt` and so on) at the shared boundary, because the Lucene-format module is written in those terms. *Resolved as layered, pending the first implementation:* each platform supplies the stateless random-access primitive, and `commonMain` builds one buffered `IndexInput` over it, with `slice` and `clone`. Platforms with mmap (Java 21 `MemorySegment`, POSIX `mmap`) may supply their own `IndexInput` directly for speed. Both formats code against `IndexInput`.
3. **Checksums and alignment.** Position A wanted a CRC32 per section; position B wanted one CRC32 over the whole file plus 64-byte section alignment. Each accepted the other's point. *Resolved: per-section CRC32*, so a phone can verify lazily on first touch instead of scanning a whole segment on open, *plus a CRC over the footer table of contents, plus 64-byte section alignment* for zero-copy mmap reads.
4. **Where the term index lives.** Position A would rebuild a sparse block index in memory on open. Position B pointed out that this scans every block header on a cold open, and proposed serialising a `TermIndex` section. *Resolved: serialise the term index.* Also adopted from position B: restart keys every 16 terms inside a block, and inlining `(docId, tf)` in the term entry when `df == 1`, which saves a seek for the large share of terms that occur once. The share position B quoted (40 to 60%) is plausible for natural-language and log text, but nobody measured it.
5. **Postings details.** Position B added three things position A lacked: omitting the frequency bits when a whole block has `tf == 1`; a block header carrying `(lastDocId, blockByteLen, maxTf, minNormByte)`, which makes `advance()` O(1) per block and gives block-max WAND bounds without a later format break; and short lists (`df < 128`) as plain VInt with Lucene's low-bit `tf == 1` trick. *Resolved: adopt all three.* Offsets in the positions stream become opt-in per field.
6. **Starting with FOR, or with VInt first.** Position B listed as open whether v1 should start with VInt and skip blocks and add FOR later. Tiering by `df` already gives short lists the VInt path, and a 128-int bit-packer is about 100 lines of plain Kotlin. *Resolved, with low confidence: FOR from v1.* A flag bit in the block header leaves room for PFOR later without breaking readers.
7. **Vectors inside the segment.** Position A put flat vectors and HNSW layers inside the compound file. Position B objected that this couples the native format to `:kucene-vectors`, and that text-only apps would pay for HNSW code. *Resolved: vectors are an optional section*, written and read through a pluggable section codec that `:kucene-vectors` supplies, behind the reader's `knnVectors(field)`. Merges rebuild the graph only when vector fields are present.

### Per-target I/O plan

| Target | Default | Option |
|---|---|---|
| Common | In-memory byte-array directory (tests, bundled static indexes, fallback) | |
| JVM (Java 21+) | `FileChannel.read(buf, pos)` | `MemorySegment` mmap with `Arena.ofShared()` for deterministic unmap, as Lucene 10 does |
| Android | `FileChannel.read(buf, pos)` with buffering | mmap on 64-bit devices; older Android has unmap problems with `MappedByteBuffer` |
| Apple / Linux native | POSIX `open`/`pread`/`fsync`/`rename`/`flock` | `mmap(PROT_READ)`. Immutable files make a SIGBUS from truncation impossible. pread is the safer default on iOS memory accounting. |
| Windows native | Win32 `ReadFile` with an `OVERLAPPED` offset, `FlushFileBuffers`, `MoveFileExW`, `LockFileEx` | |
| Browser (js, wasmJs) | In-memory directory over fetched or bundled segments, so search works on the main thread | OPFS `FileSystemSyncAccessHandle` in a Web Worker, which gives a synchronous positional `read(buf, {at})`. Getting the handle is async, and it locks the file exclusively unless opened `readwrite-unsafe`. |

Searching stays synchronous on every target. Making `nextDoc()` or `readVInt()` suspend functions would allocate continuations in the hottest loops.

## Findings

**Verified (by inspecting the jars named above):**
- `kotlinx-io` 0.9.2 has no random-access, fsync or locking file API. It can't be the segment read layer.
- Lucene 10.6.0's default codec is `Lucene104Codec`, and its block-tree terms index is a prefix trie (`TrieBuilder`), not an FST.

**From documentation, not measured:**
- OPFS sync access handles are synchronous (read, write, truncate, getSize, flush, close) since Chromium 108. They work in Web Workers only, and lock their file exclusively by default.
- Tantivy segments are immutable and UUID-named, with alive-bitset files for deletes.

**Assumed, to re-check when building:**
- Front-coded blocks with a serialised block index get most of an FST's space saving for much less code. Nobody measured this here.
- A plain 128-int bit-packer in Kotlin is fast enough on JVM, native and wasm without Lucene's generated SIMD-shaped code.
- Singleton terms are a large enough share of real corpora for inlining to matter.

## Recommendation

Build Kucene-native v1 as follows. This is a recommendation, not yet a commitment; the parts that harden should go into an ADR.

- **Segments.** One immutable compound file per segment (`.kseg`). It has a header (magic, format version, segment ID, `maxDoc`), then 64-byte-aligned sections (field infos, term index, term dictionary, doc+freq postings, positions, norms, stored fields, and optional plug-in sections such as vectors), then a footer table of contents with a CRC32 per section and a CRC over the table itself.
- **Commit.** Generational `segments_N`, written as `pending_segments_N`, synced, renamed atomically, then the directory synced. Deletes go in generational live-docs files. One writer holds a lock; readers hold reference-counted snapshots, and files are deleted once no snapshot uses them.
- **Terms.** Front-coded blocks of 32 to 64 terms with restart keys every 16, a serialised block index, and singleton postings inlined for `df == 1`.
- **Postings.** VInt for `df < 128`, using the low-bit `tf == 1` trick. 128-int frame-of-reference blocks with a VInt tail above that. Each block header carries last doc, byte length, max tf and min norm. Freq bits are dropped when a whole block has `tf == 1`. Positions go in a separate stream; offsets are opt-in per field.
- **Norms.** 1 byte per doc per field in Lucene's SmallFloat encoding, so BM25 scores agree across both formats.
- **Stored fields.** Chunks of about 16 KiB. Decide LZ4 together with the Lucene module, which needs an LZ4 decompressor for `.fdt` anyway. Sharing one pure-Kotlin implementation makes compression in v1 cheap.
- **I/O.** A per-platform stateless random-access primitive, with a shared buffered `IndexInput` (`seek`, `slice`, `clone`) on top. Platforms may supply mmap-backed inputs. Search is synchronous everywhere. `kotlinx-io` stays only for sequential encoding, or drops out of core altogether (board task #10).

**Outcome (2026-12-05):** [ADR-0002](../decisions/ADR-0002-read-write-lucene-one-module-per-major.md) settled questions 1 and 2 below. Kucene reads and writes Lucene's format from the start, with one module per Lucene major version (9 and 10) plus the native format. The read-only-first recommendation was not taken. The native-format recommendation above stands.

**Still open, needing a decision from a person or a later record:**
1. Whether the Lucene module ever **writes** Lucene's format. Both positions recommended read-only first.
2. Which **Lucene versions** to read beyond 10.x (Lucene itself reads 9.x through backward codecs).
3. Module names: `kucene-store` / `kucene-store-lucene` / `kucene-store-native`, or `kucene-codec-*`.
4. Whether the term index moves to a prefix trie or an FST in v2. That should be decided on measurements, not now.
5. How the web directory makes a commit durable, given that OPFS has no directory fsync.

**What would change this answer:** a measured case where front coding without an FST is too slow or too large on a target device; kotlinx-io shipping a random-access file API on every target, including the browser (that would shrink the per-platform layer, not change the format); or a requirement to write Lucene's format, which would make sharing more structure between the two modules worth the coupling.

## Addendum (2026-12-05): which native departures still earn their place

ADR-0002 changed the premise of this log. Kucene now implements Lucene 9 and 10 formats, read and write, in a shared `kucene-compat-lucene` base, and the native format may depart from Lucene only where its design is **truly simpler or more efficient, or where Lucene's approach doesn't work well in a KMP environment**. Much of the "simplicity" case above assumed the native module would be the only implementation, so it was easy to call our design simpler than Lucene's. Once Lucene's formats are in the codebase anyway, every departure is extra code, and the comparison changes. Each part, judged again:

| Part | Lucene equivalent available in `kucene-compat-lucene` | Verdict |
|---|---|---|
| Random-access I/O layer | Lucene's `MMapDirectory`/`NIOFSDirectory` are JVM-only | **KMP need, but not native-specific.** The per-platform layer is the shared storage interface, used by the Lucene modules too. |
| Commit (`pending_segments_N`, rename, sync) | `SegmentInfos` | **Reuse.** Same protocol; there's no reason for a different file. |
| Term dictionary (front-coded blocks plus block index) | Block tree with trie index (10.3+) and FST index (9.x) | **Reuse the 10.x block tree.** The departure was justified only by "an FST is too much work", and both indexes now get built for the Lucene modules. This answers v2 question 4 too: there's nothing to choose. |
| Postings (128-int FOR, singleton inline, block-max header) | `Lucene104PostingsFormat`: FOR/PFOR blocks, singleton doc IDs, impacts | **Open, decide by measurement.** Lucene's block codec is generated code shaped for JIT auto-vectorization on the JVM. Whether a port runs well on Kotlin/Native and wasm is unknown (assumption, unmeasured). Benchmark a port of Lucene's codec against a plain 128-int FOR on JVM, native and wasm, and depart only if the plain one wins clearly off the JVM. |
| Norms (1-byte SmallFloat) | `Lucene90NormsFormat` | **Reuse.** It was already Lucene's encoding. |
| Stored fields (chunked, LZ4) | `Lucene90StoredFieldsFormat` | **Reuse.** |
| Vectors (optional HNSW section) | `Lucene99HnswVectorsFormat` | **Reuse**, optional as planned. |
| Single-file segment with aligned sections and per-section CRCs | `Lucene90CompoundFormat` (`.cfs`/`.cfe`), written by copying finished per-format files into one | **Keep, low confidence (KMP fit).** A segment that is written once as a single file, with no temporary per-format files and no copy step, fits the browser better: an OPFS sync handle locks its file exclusively, and a static index can be served as one file per segment. Reconsider if Lucene's compound copy turns out cheap on OPFS. |
| Web commit durability | None; Lucene assumes a POSIX-like filesystem | **KMP need**, shared by every format on the web. Still open. |

**Revised recommendation:** the native format v1 is a Kucene *codec* in Lucene's sense. It's assembled mostly from `kucene-compat-lucene` formats, inside a single-file segment container, with a native-only postings block codec if, and only if, the benchmark above justifies one. It is versioned (a native base plus a module per format version), as ADR-0002 requires. This supersedes the term-dictionary, norms, stored-fields and commit points of the Recommendation above. The I/O findings and the open web-durability question stand.

## Sources

- [kotlinx-io repository](https://github.com/Kotlin/kotlinx-io) and the random-access discussion pointing to issue #397 ([Kotlin Slack archive](https://slack-chats.kotlinlang.org/t/27525782/what-s-the-best-way-to-read-a-local-file-with-random-access-))
- [Tantivy architecture notes](https://docs.rs/crate/tantivy/0.22.0/source/ARCHITECTURE.md)
- [MDN: FileSystemFileHandle.createSyncAccessHandle()](https://developer.mozilla.org/en-US/docs/Web/API/FileSystemFileHandle/createSyncAccessHandle) and [Chrome: sync methods for access handles](https://developer.chrome.com/blog/sync-methods-for-accesshandles)
- [Lucene103PostingsFormat docs](https://lucene.apache.org/core/10_3_1/core/org/apache/lucene/codecs/lucene103/Lucene103PostingsFormat.html)
- ADR-0002: [read and write Lucene format, one module per major](../decisions/ADR-0002-read-write-lucene-one-module-per-major.md)
- ADR-0001: [split storage into a Lucene-format module and a native module](../decisions/ADR-0001-split-storage-lucene-and-native.md)

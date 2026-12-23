# Flush points and RAM buffer accounting in IndexWriter

RAD-0008 · 2026-12-18 · Status: concluded, see [ADR-0016](../decisions/ADR-0016-flush-by-ram-like-lucene.md)
Measured against: Apache Lucene 10.6.0 (`lucene-core` sources); Kucene `develop` at `efdbd4d`

## Question

Apache Lucene 10.6.0's `IndexWriterConfig` disables `maxBufferedDocs` by default (`DISABLE_AUTO_FLUSH = -1`) and triggers segment flushes via a 16 MiB RAM buffer (`DEFAULT_RAM_BUFFER_SIZE_MB = 16.0`), `FlushByRamOrCountsPolicy`, and `DocumentsWriterPerThread.ramBytesUsed()` accounting. Kucene's `Lucene10IndexWriter` instead defaults to `maxBufferedDocs = 1_000` and drops `ramBufferSizeMB` during config conversion.

As `Lucene10IndexWriter` adopts Lucene 10.6.0's byte-based `TieredMergePolicy` (`floorSegmentBytes = 16 MiB`), this investigation asks two questions:

1. What would exact flush-point parity with Lucene 10.6.0 require?
2. Could pure-Kotlin RAM accounting ever reproduce Lucene's flush points deterministically across platforms and runs?

## Trail

### 1. Current Kucene state vs. Lucene 10.6.0 defaults

In Kucene's `kucene-compat-lucene10` module (`IndexWriterAndMaintenanceApis.kt` and `Lucene10IndexWriter.kt`):

- `LiveIndexWriterConfig` defines Lucene's constants (`DISABLE_AUTO_FLUSH = -1`, `DEFAULT_RAM_BUFFER_SIZE_MB = 16.0`, `DEFAULT_RAM_PER_THREAD_HARD_LIMIT_MB = 1945`), but initializes `maxBufferedDocsValue = 1_000`.
- `setRAMBufferSizeMB(double)` and `setMaxBufferedDocs(int)` store their inputs without Lucene's validation rules (`ramBufferSizeMB > 0.0` when enabled, `maxBufferedDocs >= 2` when enabled, and forbidding both set to `DISABLE_AUTO_FLUSH` simultaneously).
- `LiveIndexWriterConfig.toLucene10Config()` passes only `maxBufferedDocs = maxBufferedDocsValue.coerceAtLeast(1)` and discards `ramBufferSizeMBValue`. Passing Lucene's `DISABLE_AUTO_FLUSH` (`-1`) silently clamps `maxBufferedDocs` to `1`, flushing a new segment on every document.
- `Lucene10IndexWriter` (`addDocument`, `addDocuments`) appends raw `Lucene10Document` entries into `buffered: ArrayList<Lucene10Document>` (with core `Document` instances already analyzed into `TokenOccurrence` lists by `CoreDocumentConverter`) and triggers `flush()` solely on `buffered.size >= config.maxBufferedDocs`. All inverted postings, norms, compressed stored fields, doc values, BKD points, term vectors, and HNSW graphs are built lazily inside `buildSegment(docs)` during `flush()`.
- `NativeIndexWriter` in `:kucene-native` likewise flushes strictly by `maxBufferedDocs = 1_000`.
- Under Lucene 10.6.0's `TieredMergePolicy` (`floorSegmentBytes = 16 MiB`, `segsPerTier = 8.0`, `maxFullFlushMergeSize() = floorSegmentBytes`), flushing every `1_000` small documents produces tiny segments far below the 16 MiB floor—making every flushed segment eligible for `findFullFlushMerges` and extra tier-0 merges—while `1_000` large text or high-dimensional vector documents can overshoot 16 MiB by an order of magnitude before flushing.

### 2. What exact Lucene 10.6.0 flush-point parity requires

Reproducing Lucene 10.6.0's flush boundaries doc-for-doc requires matching four coupled layers in `org.apache.lucene.index` and `org.apache.lucene.util`:

1. **Configuration validation (`LiveIndexWriterConfig` / `IndexWriterConfig`):**
   - Defaults: `DEFAULT_RAM_BUFFER_SIZE_MB = 16.0`, `DEFAULT_MAX_BUFFERED_DOCS = DISABLE_AUTO_FLUSH (-1)`, `DEFAULT_RAM_PER_THREAD_HARD_LIMIT_MB = 1945`.
   - Validation: `ramBufferSizeMB > 0.0` (unless `-1`), `maxBufferedDocs >= 2` (unless `-1`), and error if both are `-1`.

2. **Flush control and policy triggers (`DocumentsWriterFlushControl`, `FlushByRamOrCountsPolicy`):**
   - After indexing a document or atomic block, `DocumentsWriter.updateDocuments` calls `DocumentsWriterFlushControl.doAfterDocument(perThread)` **once** (so multi-doc blocks never split mid-block).
   - **Granularity skip:** When `maxBufferedDocs == DISABLE_AUTO_FLUSH`, `doAfterDocument` computes `ramBufferGranularity() = min((long)(ramBufferSizeMB * 1024.0), 16 * 1024L)` (`16 KiB` at `16.0 MB`). If `delta < ramBufferGranularity()`, accounting and `flushPolicy.onChange(...)` are skipped entirely for that call, accumulating until uncommitted bytes reach at least 16 KiB.
   - **`FlushByRamOrCountsPolicy.onChange` order:**
     1. If `control.getDeleteBytesUsed() >= control.maxDeleteBytes` (`1945 MiB`), mark `setApplyAllDeletes()`.
     2. If `flushOnDocCount()` (`maxBufferedDocs != -1`) and `perThread.getNumDocsInRAM() >= maxBufferedDocs`, mark `perThread` flush-pending.
     3. Else if `flushOnRAM()` (`ramBufferSizeMB != -1`) with `limit = (long)(ramBufferSizeMB * 1024.0 * 1024.0)`: apply deletes if `deletesRam >= limit`; flush the **largest non-pending** `DocumentsWriterPerThread` if `(activeRam >= limit && deletesRam >= limit)` or `(activeRam + deletesRam >= limit)`.
   - **Hard per-thread safety cap & stall control:** Force flush if `perThread.ramBytesUsed() > perThreadHardLimitMB * 1024L * 1024L` (`1945 MiB`), and stall indexing threads if `activeBytes + flushBytes > 2 * limit && activeBytes < 2 * limit`.

3. **Eager per-document `IndexingChain` allocation (`DocumentsWriterPerThread.ramBytesUsed()`):**
   Lucene counts `deleteDocIDs.length * 4L + pendingUpdates.ramBytesUsed() + indexingChain.ramBytesUsed()`, where `IndexingChain.ramBytesUsed()` sums `bytesUsed.get()` plus the three codec consumer accountables:
   - **Postings (`TermsHash` / `FreqProxTermsWriterPerField` / `TermsHashPerField`):** 32 KiB `ByteBlockPool` blocks (`BYTE_BLOCK_SHIFT = 15`), 32 KiB `IntBlockPool` blocks (`INT_BLOCK_SIZE = 8192`), `BytesRefHash` (`DEFAULT_CAPACITY = 16`), and `ParallelPostingsArray` via `PostingsBytesStartArray` (growing by `ArrayUtil.oversize`).
   - **Norms & DocValues (`NormValuesWriter` and all five `DocValuesWriter`s):** `PackedLongValues.deltaPackedBuilder` (`PackedInts.COMPACT`), 4 KiB `PagedBytes(12)` blocks, `DocsWithFieldSet` (base shallow size + `FixedBitSet` once sparse), and `SharedIndexingScratch`.
   - **Points (`PointValuesWriter`):** 4 KiB `PagedBytes(12)` blocks + `int[] docIDs` (`ArrayUtil.grow`).
   - **Stored fields (`StoredFieldsConsumer` -> `Lucene90CompressingStoredFieldsWriter`):** Compressed and flushed to the `Directory` **eagerly mid-segment** whenever `bufferedDocs.size() >= chunkSize || numBufferedDocs >= maxDocsPerChunk` (`80 KiB` / `1024` docs in `Lucene104Codec`'s default `BEST_SPEED` mode, `480 KiB` in `BEST_COMPRESSION`), calling `bufferedDocs.reset()` so stored-fields RAM drops back toward zero after each chunk rather than accumulating monotonically.
   - **Term vectors (`TermVectorsConsumer` -> `Lucene90CompressingTermVectorsWriter`):** Serialized per document via `finishDocument(docID)` and tracked by chunk buffer size.
   - **KNN vectors (`VectorValuesConsumer` -> `Lucene99HnswVectorsWriter` / `Lucene99FlatVectorsWriter`):** Buffers copied arrays (`Vectors` + `DocsWithFieldSet`) and constructs `OnHeapHnswGraph` live once `node + 1 > expectedVisitedNodes(tinySegmentsThreshold = 100, node + 1)` using `SplittableRandom(HnswGraphBuilder.randSeed)` (`DEFAULT_RAND_SEED = 42`), contributing `OnHeapHnswGraph.ramBytesUsed()` (`LongAdder` over `NeighborArray[][]`, `IntArrayList[]`, shallow sizes). Quantized formats add format-specific structures (such as `FloatArrayList` magnitudes in `Lucene104ScalarQuantizedVectorsWriter`).

4. **Deletes & DocValues updates (`DocumentsWriterDeleteQueue` / `BufferedUpdates`):**
   - `DeletedTerms` tracks a 32 KiB `ByteBlockPool`, `Term.field` `String` sizes, and `BytesRefIntMap` (`BytesRefHash` + shallow sizes); `deleteByQuery` assigns `QUERY_DEFAULT_RAM_BYTES_USED = 1024` (or walks `RamUsageQueryVisitor` via reflection for non-`Accountable` queries); doc-values updates accumulate in `FieldUpdatesBuffer`.

### 3. Why Kotlin RAM accounting cannot reproduce Lucene's flush points deterministically

Even if Kucene ported `FlushByRamOrCountsPolicy` and tracked every buffer in pure Kotlin, exact flush-point parity with Apache Lucene 10.6.0 across platforms and runs fails for five independent reasons:

1. **Lucene's `ramBytesUsed()` probes live JVM internals (`RamUsageEstimator`, `HotspotVMOptions`, `Constants`):**
   - `Constants.JRE_IS_64BIT` inspects `ValueLayout.ADDRESS.byteSize()`.
   - On 64-bit HotSpot with `jdk.management` readable, `HotspotVMOptions` queries `-XX:UseCompressedOops` and `-XX:ObjectAlignmentInBytes`. When heap size crosses ~32 GiB (`UseCompressedOops=false`), on non-HotSpot JVMs (`IS_HOTSPOT_VM=false`), or in modular apps without `jdk.management`, `NUM_BYTES_OBJECT_REF` switches from `4` to `8`, `NUM_BYTES_OBJECT_HEADER` from `12` to `16`, and `NUM_BYTES_ARRAY_HEADER` from `16` to `24`.
   - `ArrayUtil.oversize(minTargetSize, RamUsageEstimator.NUM_BYTES_OBJECT_REF)` rounds capacities using `JRE_IS_64BIT` and `NUM_BYTES_OBJECT_REF` (e.g., `TermVectorsConsumer`, `IndexingChain`), meaning array growth steps themselves diverge across VM configurations.

2. **Reflection-based `shallowSizeOfInstance(Class<?>)` is JVM- and JDK-version-specific and unavailable in `commonMain`:**
   - Core indexing structures (`OnHeapHnswGraph`, `Lucene99HnswVectorsWriter`, `Lucene99FlatVectorsWriter.DefaultFieldWriter`, `DocsWithFieldSet`, `BufferedUpdates.BytesRefIntMap`, `Term`, `FieldUpdatesBuffer`, and `RamUsageEstimator.STRING_SIZE`) compute static overhead by walking `clazz.getDeclaredFields()` at class initialization.
   - `String`'s declared fields change across JDK major versions, and `RamUsageEstimator.sizeOf(String)` hardcodes `Character.BYTES * s.length()` despite Compact Strings in Java 9+. Pure-Kotlin `commonMain` (`JVM`, `macOS Native`, `JS`, `Wasm`) has no Java reflection over Lucene's internal classes (`kucene-store`'s `RamUsageEstimator` already fixes constants to `4/12/16/8` and omits `shallowSizeOfInstance(Class)`).

3. **Multi-threaded Lucene indexing is intentionally non-deterministic:**
   - `DocumentsWriterPerThreadPool` maintains a `LockableConcurrentApproximatePriorityQueue` of active `DocumentsWriterPerThread` instances. Concurrent `addDocument` calls spread documents across DWPTs; `FlushByRamOrCountsPolicy` compares global `activeBytes + deleteBytesUsed >= limit` and flushes only the **single largest non-pending DWPT**. Segment boundaries and doc counts depend on OS thread scheduling even within the same JVM run.

4. **Architectural footprint mismatch (lazy `Lucene10Document` vs. eager `IndexingChain`):**
   - Because Kucene buffers `ArrayList<Lucene10Document>` until `flush()` rather than running `IndexingChain` eagerly per `addDocument`, Kucene's live objects (`List<TokenOccurrence>`, stored `String`/`ByteArray` payloads) do not match Lucene's pooled byte/int slices, streaming `CompressingStoredFieldsWriter` resets (every 80 KiB), or live `OnHeapHnswGraph` allocations. Measuring Kucene's real buffered footprint will trigger flushes at different points from Lucene's 16 MiB `DWPT` counter—especially for stored-field-heavy corpora, where Lucene repeatedly flushes stored fields to disk without approaching 16 MiB of RAM while Kucene retains every stored value in `buffered` until segment flush.

5. **Step-function and granularity cliffs amplify 1-byte differences:**
   - 32 KiB `ByteBlockPool`/`IntBlockPool` allocations, 4 KiB `PagedBytes` pages, and the 16 KiB `ramBufferGranularity()` skip mean a tiny discrepancy in shallow overhead (e.g., 8 bytes on a field hash or `String`) shifts which document triggers a pool growth or crosses the `16.0 * 1024 * 1024` boundary. One shifted flush changes segment byte sizes, which cascades through `TieredMergePolicy` merge selection and `HnswGraphBuilder` segment graphs.

### 4. Options compared

- **Option A: Keep `maxBufferedDocs = 1_000` only.** Leaves `setRAMBufferSizeMB(double)` as a no-op and clamps `DISABLE_AUTO_FLUSH (-1)` to `1`. Causes pathological small-segment full-flush merges under byte-based `TieredMergePolicy` (`floorSegmentMB = 16.0`) and fails Lucene callers expecting `IndexWriterConfig()`'s 16 MiB default buffer.
- **Option B: Full eager `IndexingChain` port with cloned HotSpot constants.** Rewrites `Lucene10IndexWriter` around eager `ByteBlockPool`/`IntBlockPool`/streaming stored fields/incremental HNSW to emulate Lucene's `Counter` under fixed `(4, 12, 16, 8)` assumptions. Very high complexity and churn, and still diverges from Lucene whenever Lucene runs with uncompressed oops, 32-bit, non-HotSpot JVMs, different JDK `String` layouts, or >1 indexing thread.
- **Option C: KMP-deterministic RAM accounting over Kucene's actual buffers + Lucene flush-policy rules (recommended).** Honors `ramBufferSizeMB` (default `16.0`), `maxBufferedDocs` (default `DISABLE_AUTO_FLUSH = -1`), and Lucene's config validation (`> 0.0`, `>= 2`, forbidding both disabled) and `FlushByRamOrCountsPolicy` rules (`flushOnDocCount` OR `flushOnRAM`, `updateDocuments` block atomicity, delete bytes tracking), while computing buffered bytes deterministically in `commonMain` over Kucene's actual retained structures (tokens, stored fields, doc values, points, vectors, pending deletes/updates) using `kucene-store`'s fixed `RamUsageEstimator` constants.

## Findings

**Measured from Lucene 10.6.0 & Kucene source:**

- **Exact cross-engine flush-point parity is impossible across JVMs/platforms and undefined under concurrency.** Lucene's own `ramBytesUsed()` is not invariant across heap sizes (`UseCompressedOops`), alignment flags, JDK versions, or multi-threaded scheduling.
- **Parity on deterministic single-threaded test baselines still requires Lucene's entire eager `IndexingChain`.** Because Lucene flushes stored fields and term vectors to disk incrementally every chunk (`80 KiB` / `1024` docs for `BEST_SPEED` stored fields) while keeping pooled inverted slices and live HNSW graphs on heap, Kucene's current lazy `ArrayList<Lucene10Document>` buffer has a fundamentally different RAM-growth curve.
- **Kucene's current `toLucene10Config()` has a silent trap:** setting Lucene's standard `setMaxBufferedDocs(IndexWriterConfig.DISABLE_AUTO_FLUSH)` (`-1`) clamps to `maxBufferedDocs = 1` instead of flushing by `ramBufferSizeMB`.

**Design implications (inferred):**

- Deterministic flush behavior *within Kucene* (identical segment boundaries on `JVM`, `macOS Native`, `JS`, and `Wasm` for the same corpus and config) **is** achievable using integer/fixed-constant byte accounting over `Lucene10Document` + pending deletes/updates, independent of GC or VM object layout.
- Pairing `TieredMergePolicy` (`floorSegmentMB = 16.0`) with Kucene's `maxBufferedDocs = 1_000` creates an order-of-magnitude mismatch whenever 1,000 docs are much smaller or much larger than 16 MiB.

## Recommendation

Adopt **Option C**:

1. **Fix `IndexWriterConfig` / `LiveIndexWriterConfig` defaults and validation** to match Lucene 10.6.0 (`ramBufferSizeMB = 16.0`, `maxBufferedDocs = DISABLE_AUTO_FLUSH = -1`, rejecting invalid values or both disabled) so `setMaxBufferedDocs(DISABLE_AUTO_FLUSH)` no longer clamps to `1`, and wire `ramBufferSizeMB` into `Lucene10IndexWriterConfig` (retaining `maxBufferedDocs` override support for callers and tests).
2. **Implement KMP-deterministic RAM accounting + `FlushByRamOrCountsPolicy` trigger semantics** in `Lucene10IndexWriter` over Kucene's actual retained buffers (token occurrences, stored field payloads, doc values, points, vectors, and pending segment deletes/updates), firing `flush()` at block boundaries whenever `numRamDocs >= maxBufferedDocs` (when enabled) or `ramBytesUsed + deleteBytesUsed >= ramBufferBytes` (when enabled). Because Kucene buffers stored fields in RAM until segment flush, accounting for Kucene's actual buffered bytes protects heap/OPFS budgets cleanly even when Lucene would have streamed stored chunks early.
3. **Document clearly that RAM-based flush points are deterministic across all Kucene KMP targets, not doc-for-doc identical to Lucene's JVM `DWPT`.** Differential tests or tools that require identical segment-cut boundaries between Lucene and Kucene should continue setting `setMaxBufferedDocs(n)` (with `setRAMBufferSizeMB(DISABLE_AUTO_FLUSH)` where needed) or calling explicit `flush()`, and rely on `TieredMergePolicy` + `CheckIndex`/search parity rather than identical intermediate flush counts under the 16 MiB default.

**What would change this answer:** If `Lucene10IndexWriter` later adopts streaming stored fields (`Lucene90CompressingStoredFieldsWriter`) or an eager pooled `IndexingChain` for write throughput and peak-heap reduction, its RAM-accounting model should shift with those buffers (and Option B could approach single-thread compressed-oops HotSpot parity if desired, though multi-JVM and multi-thread invariance would still not hold).

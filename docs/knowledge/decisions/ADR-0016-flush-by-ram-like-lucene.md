# Flush by a platform-independent RAM estimate, with Lucene's defaults

ADR-0016 · 2026-12-20 · Status: accepted
Keywords: flush, ramBufferSizeMB, maxBufferedDocs, DISABLE_AUTO_FLUSH, ramBytesUsed, FlushByRamOrCountsPolicy, RamUsageEstimator

## Context

Lucene's `IndexWriter` flushes a segment when its buffered documents reach `ramBufferSizeMB` (16 MB by default), with `maxBufferedDocs` disabled unless set. `Lucene10IndexWriter` flushed every 1,000 documents and ignored `ramBufferSizeMB`, and the Lucene-shaped `IndexWriterConfig` turned `setMaxBufferedDocs(DISABLE_AUTO_FLUSH)` into a segment per document. With byte-sized merging (ADR-0015), a fixed document count gives segments far below or far above the merge policy's 16 MB floor depending on document size.

RAD-0008 found that Lucene's own flush points cannot be reproduced: its memory figure comes from pooled indexing buffers sized with constants probed from the running JVM (compressed references, alignment, JDK string layout), and concurrent indexing flushes whichever thread buffer is largest.

## Decision

**`Lucene10IndexWriter` uses Lucene's flush settings, defaults and validation, and measures its buffer with a fixed estimate that is the same on every platform.**

- `Lucene10IndexWriterConfig` gains `ramBufferSizeMB` (16 by default); `maxBufferedDocs` defaults to `DISABLE_AUTO_FLUSH`. Whichever enabled limit is reached first flushes, checked after each document or block, so a block is never split.
- Validation is Lucene's: `maxBufferedDocs` at least 2 when enabled, `ramBufferSizeMB` above 0 when enabled, not both disabled, with Lucene's messages.
- `ramBytesUsed` counts the buffered documents themselves (fields, tokens, stored values, doc values, points, vectors) with `RamUsageEstimator`'s fixed constants.
- Parity is tested on the configuration rules against Lucene 10.6 for every combination of values and call order; the estimate is pinned to a fixed figure that every platform's tests check.

## Consequences

- The same documents flush at the same points on JVM, native, JS and Wasm, but not at the exact documents where Lucene would flush. Tests that compare segment structure with Lucene set `maxBufferedDocs` on both sides, as Lucene's own tests do.
- Writers that relied on the 1,000-document default now produce fewer, larger segments for small documents and more for large ones.
- If the writer later streams stored fields or builds postings as documents arrive, the estimate should follow those buffers.

## Alternatives rejected

- **Keep flushing by document count:** ignores `setRAMBufferSizeMB`, mismatches Lucene's defaults, and sizes segments by count while merges size them by bytes.
- **Port Lucene's indexing chain to match its memory figure:** a rewrite of the writer that still diverges whenever Lucene runs on a different JVM configuration or more than one thread.

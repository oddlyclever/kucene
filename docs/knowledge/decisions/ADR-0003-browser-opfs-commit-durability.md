# Browser OPFS commit durability via dual-superblock container

ADR-0003 · 2026-12-05 · Status: accepted
Keywords: browser storage, OPFS, FileSystemSyncAccessHandle, commit durability, crash recovery, superblock, SyncFileContainerDirectory, OpfsSyncDirectory, Web Worker, fsync, atomic commit

## Context

POSIX and Windows filesystems make Kucene commits atomic across two barriers: flushing a newly written `pending_segments_N` file, atomically renaming it over `segments_N`, and flushing directory metadata so the rename survives power loss.

Browser Origin Private File System (OPFS) inside a Web Worker provides synchronous positional I/O via `FileSystemSyncAccessHandle` (`read`, `write`, `truncate`, `flush`, `getSize`, `close`), but lacks three primitives that standard `Directory` implementations rely on:

1. **No synchronous directory metadata fsync.** Directory-handle enumeration and file creation/rename on `FileSystemDirectoryHandle` are asynchronous and offer no synchronous directory durability barrier.
2. **No synchronous atomic rename.** Moving one OPFS file onto another requires asynchronous `move()` calls on `FileSystemHandle`, breaking Kucene's synchronous `Directory` contract.
3. **Exclusive per-handle locking.** Opening a `FileSystemSyncAccessHandle` in default `readwrite` mode holds an exclusive lock on that single OPFS file for the lifetime of the handle, which makes coordinating temporary output files and renames across many OPFS files inside a synchronous worker loop awkward and non-atomic across crashes.

[RAD-0001](../research/RAD-0001-native-storage-format.md) and [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md) kept browser commit durability open as an unresolved architectural choice.

## Decision

We implement durable synchronous browser storage via **`SyncFileContainerDirectory`** (`OpfsSyncDirectory` on `js` and `wasmJs` targets), storing an entire Kucene `Directory` inside **one OPFS file** accessed through a single `FileSystemSyncAccessHandle` using an append-only extent log and **alternating A/B CRC-verified superblocks**:

1. **Fixed header layout.**
   - Bytes `[0, 4096)`: Superblock slot A (`SUPERBLOCK_A_OFFSET = 0`).
   - Bytes `[4096, 8192)`: Superblock slot B (`SUPERBLOCK_B_OFFSET = 4096`).
   - Bytes `[8192, ...)`: Append-only payload extents and serialized directory tables (`DATA_START_OFFSET = 8192`).
2. **Superblock record (40 bytes, little-endian).**
   - `magic` (`0x4B4F5046`), `version` (`1`), monotonic `generation`, `tableOffset`, `tableLength`, `writeCursor`, and IEEE `CRC-32` over the preceding 36 bytes.
3. **Directory table record (appended at `tableOffset`).**
   - `entryCount`, sorted `(name, extentOffset, extentLength)` triples, and IEEE `CRC-32` over the table payload.
4. **Two-phase commit ordering (`sync` + `syncMetaData`).**
   - **Data write barrier:** New or renamed logical files are written into unreferenced space at `writeCursor`, flushed via `handle.flush()`, and serialized into an immutable directory table appended at `writeCursor`.
   - **Table flush barrier:** The new directory table is written and flushed via `handle.flush()` before any superblock slot is touched.
   - **Superblock alternation:** Once payloads and the new table are flushed, `generation` is incremented and the 40-byte superblock is written to slot A for odd generations (`(generation and 1L) == 1L`) or slot B for even generations, followed by a final `handle.flush()`.
   - Because the older superblock slot points to an older immutable directory table and older immutable file extents that are never overwritten in place, a torn write during the superblock update corrupts at most the target slot's CRC-32; the surviving slot retains the last committed snapshot intact.
5. **Recovery on open.**
   - If the container file is smaller than `DATA_START_OFFSET`, it opens empty at generation `0`.
   - Otherwise, both slots A and B are inspected: a candidate is accepted only if its magic, version, bounds, superblock CRC-32, and referenced directory-table CRC-32 and extent bounds all verify cleanly. The valid candidate with the higher `generation` wins. If neither slot validates when `size >= DATA_START_OFFSET`, opening fails with `CorruptIndexException`.
6. **Single-writer lock.**
   - OPFS grants exclusive file access to the single opened `FileSystemSyncAccessHandle`; in-process `obtainLock(name)` prevents re-entrant writer acquisition within the worker.

### Alternatives that lost

- **One OPFS file per Lucene segment/commit file.** Requires asynchronous handle creation and lacks a synchronous atomic rename or directory fsync, forcing `Directory` APIs to become `suspend` functions or buffer async commits out-of-band without crash atomicity.
- **IndexedDB transactional object store.** Asynchronous across every read/write, violating synchronous `IndexInput` semantics and incurring structured-clone overhead per block read.
- **In-memory `ByteArrayDirectory` with periodic whole-index snapshots.** Loses bounded incremental commits and forces rewriting the entire index on every commit.

## Consequences

**Easier:**
- Every `Directory` operation (`openInput`, `createOutput`, `rename`, `sync`, `syncMetaData`, `obtainLock`) stays strictly synchronous inside Web Workers while preserving `segments_N` commit atomicity across browser tab crashes.
- All container logic lives in pure Kotlin `commonMain` (`SyncFileContainerDirectory` over `SyncFileHandle`), so full commit and crash-recovery behavior runs identically under `commonTest` on JVM and native targets via `ByteArraySyncFileHandle`.
- Works identically for both `kucene-compat-lucene` Lucene-format files and future `kucene-native` single-file segments without format-specific OPFS shims.

**Harder:**
- Append-only extents and superseded directory tables accumulate dead bytes across deletes until an offline compaction pass rewrites the container.
- Opening an OPFS `FileSystemSyncAccessHandle` requires running inside a browser Web Worker (the browser main thread throws `UnsupportedOperationException` on `openFileSystemDirectory`).

## Open questions

- Compaction policy and `truncate` thresholds once delete/merge workloads are benchmarked in browser workers.
- Multi-worker read-only sharing (opening read-only snapshots from `readwrite-unsafe` handles or copying committed extents across worker boundaries).

## References

- [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md): storage architecture requiring shared `Directory` semantics across JVM, native, and Web
- [RAD-0001](../research/RAD-0001-native-storage-format.md): OPFS synchronous access handle findings and open Web durability question
- MDN: `FileSystemFileHandle.createSyncAccessHandle()` specification

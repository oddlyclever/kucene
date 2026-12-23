# Near-real-time replication in kucene-replicator

ADR-0011 · 2026-12-16 · Status: accepted
Keywords: replicator, PrimaryNode, ReplicaNode, CopyJob, CopyState, NRT, incRefDeleter, SegmentInfos, concurrency

## Context

Lucene 10.6's `lucene-replicator` module is only its near-real-time package, `org.apache.lucene.replicator.nrt`; the older commit-point replicator and its HTTP transport are gone. A primary node owns an `IndexWriter`, publishes each new near-real-time point as a `CopyState` (the serialized `SegmentInfos`, file metadata and versions), and keeps the files of that point alive while replicas copy them. Replicas copy the missing files, verify their checksums, switch their searcher to the new point, and commit on their own. Merged segments can be copied ahead of time. Lucene leaves the transport abstract: an application subclasses `PrimaryNode` and `ReplicaNode` and implements how copy jobs move bytes and how nodes notify each other.

Lucene's classes also lean on Java threads: `synchronized` methods and blocks, `wait`/`notifyAll`, atomic counters, concurrent maps and locks. Common Kotlin has none of these.

## Decision

**`kucene-replicator` ports every class of `org.apache.lucene.replicator.nrt` to common Kotlin, over the Lucene-format writer in `kucene-compat-lucene10`, with the transport left abstract as in Lucene.**

- The writer gains what the primary needs: `incRefDeleter` / `decRefDeleter` to keep a point's files from deletion, a merged-segment warmer hook that sees each merged segment before it is swapped in, a near-real-time `SegmentInfos` version that moves on whenever the index changed, `advanceSegmentInfosVersion(long)`, and `setLiveCommitData(data, doIncrementVersion)`. `SegmentInfos` can be written to, and read from, any stream, so a copy state carries it.
- Nodes keep Lucene's states, versions, file reference counting, checksum checks and failure handling. The behaviour is checked against Lucene by replicating the same operations in both and comparing what a replica's searcher sees.
- **The port does no locking of its own.** Lucene's `synchronized` sections become plain code, and a node is meant to be driven from one thread or coroutine at a time, as a single event loop would. An application that drives a node from several threads must serialize its calls. Where Lucene waits for a condition (the primary waiting for remote copies to finish before it closes), the port checks once and proceeds as Lucene does on a zero timeout.
- Debug output goes to an optional message callback instead of a `PrintStream`.

## Consequences

- Applications on every Kotlin target can replicate a Lucene-format index from a primary to replicas, bringing their own transport.
- A multi-threaded host carries the burden of serializing calls into a node; nothing in the port detects concurrent use.
- Close no longer blocks waiting for in-flight remote copies; a primary closed while replicas are copying releases its point at once, and their copies then fail and retry, as they do when Lucene's wait times out.

## Alternatives rejected

- **Adding kotlinx.coroutines and porting the locking:** a new dependency for every user of the module, to reproduce thread coordination most hosts do in their own transport layer anyway.
- **Porting only the replica side:** a replica needs a primary that publishes points with Lucene's semantics, so the two halves are not separable.

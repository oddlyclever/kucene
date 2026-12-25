---
name: com-oddlyclever-kucene-replicator
description: Near-real-time segment replication of a Lucene-format index from a primary IndexWriter to replicas, a port of Lucene 10.6's replicator.nrt, with the transport left to the application.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: "https://github.com/oddlyclever/kucene"
---

# Using com.oddlyclever.kucene:kucene-replicator

## What it solves

One node indexes; others search copies that follow it within moments. A `PrimaryNode` wraps the Lucene-format `IndexWriter` from `com.oddlyclever.kucene:kucene-compat-lucene10`, publishes each near-real-time point (the serialized segment infos plus each file's header, footer, length and checksum), and keeps that point's files alive while replicas copy them. A `ReplicaNode` copies only the files it lacks, verifies their checksums, switches its searcher to the new point and commits on its own. Merged segments can be copied to replicas before the primary publishes them, so a large merge does not stall the next point. It is a port of Lucene 10.6's `org.apache.lucene.replicator.nrt` (ADR-0011).

## How it is meant to be used

Subclass both nodes to plug in your transport, as with Lucene:

- `PrimaryNode.preCopyMergedSegmentFiles(info, files)`: send the merged files to each replica (which calls its `launchPreCopyMerge`).
- `ReplicaNode.newCopyJob(...)`: return a `CopyJob` that streams files from the primary (with `files == null`, it first asks the primary for `getCopyState()` and releases it with `releaseCopyState` when done); `launch(job)`: run it; `sendNewReplica()`: tell the primary about this replica.
- On the primary, call `flushAndRefresh()` after indexing; when it returns `true`, tell replicas `newNRTPoint(primaryGen, getCopyStateVersion())`.
- A replica calls its protected `start(primaryGen)` once, then searches through `getSearcherManager()`.

## Invariants and traps

**Nodes do no locking.** Lucene's nodes synchronize internally; this port does not (ADR-0011). Drive each node from one thread or coroutine at a time, for example from a single event loop that also receives transport messages.

**Release every copy state.** `getCopyState()` holds the point's files on the primary until `releaseCopyState`; a leaked state keeps files from ever being deleted.

**A primary close does not wait for replicas.** Lucene waits for remote copies to finish; this port releases the point at once, and copies still running then fail and are retried.

**The version only moves forward.** Replicas skip points older than or equal to what they search, so publish points in order.

## What it is not for

It does not include a network transport, primary election, or the older commit-point replicator Lucene removed before 10.x.

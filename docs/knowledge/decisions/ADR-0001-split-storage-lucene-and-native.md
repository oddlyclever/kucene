# Split index storage into a Lucene-format module and a native module

ADR-0001 · 2026-12-04 · Status: superseded by [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md)
Keywords: storage format, index format, segment format, codec, Directory, persistence, read Lucene index, Lucene compatibility, Lucene104Codec, native format, kotlinx-io, file format choice, binary compatibility, one format vs two

## Context

Kucene has kept everything in memory (`InMemoryIndex`) until now. The open question was which on-disk format persistent storage should use. Two needs pull in different directions:

- **Interoperability.** Kucene has to read indexes that real Apache Lucene wrote, and read them correctly. That rules out a native-only design. Lucene's format is defined by its codecs (`Lucene104Codec` in 10.6.0, with earlier 10.x codecs in `lucene-backward-codecs`). It is versioned, checksummed and large: postings, skip data, an FST term dictionary, norms, doc values, stored fields, points and HNSW vectors, each with its own encoding.
- **Footprint and portability.** Kucene's core promise is a small, dependency-light library that runs on phones, desktop native, JVM and the web. Lucene's format assumes the JVM's memory-mapped random-access files and an ecosystem of codecs. Forcing every target, and every user who never touches a Lucene index, to carry that weight cuts against the core promise.

Two constraints are non-negotiable and frame the decision. Lucene reading must be **correct**: a differential match against real Lucene on the same index, not a best effort. And all storage code must stay **pure Kotlin Multiplatform**, with no JVM dependency in `commonMain`.

## Decision

We split storage into modules behind one common storage interface:

1. **A storage interface module.** It holds the abstractions both formats implement: the directory and random-access file I/O layer, and the read-side contracts for segments, term dictionaries, postings, stored fields and norms that searching depends on. `InMemoryIndex` and the query code depend only on this module.
2. **A Lucene-format module.** It reads indexes written by real Lucene, starting with the codecs of the Lucene version we track (10.6.0). Its correctness is proved in `jvmTest` against indexes that real Lucene wrote.
3. **A Kucene-native module.** This is our own format, designed for the targets we serve. RAD-0001 settles its design.

**We build the Lucene module and the native module together**, not one after the other. Each one tests the interface: the Lucene module keeps it honest against a real, mature format, and the native module keeps it from turning into a thin wrapper around Lucene's internals. Lucene-format work is checked against real Lucene storage; native-format work is checked through the shared interface.

Module names and the exact interface shape are left to the implementation. They are not part of this decision.

### Alternatives that lost

- **Native format only.** This is the smallest option, and the one recommended before this decision. It lost because reading real Lucene indexes is a requirement, not a nice-to-have.
- **Lucene format only, as the one format.** This gives maximum interoperability. It lost because it puts Lucene's full codec stack, and its JVM-shaped assumptions (memory mapping, large random reads), on every target, including the web and small devices that will never see a Lucene index. It would also tie Kucene's evolution to Lucene's codec release cycle.
- **Lucene module first, native later (or the reverse).** This is less work up front. It lost because an interface designed against one format ends up shaped like that format, and the second implementation then fights it. Building both together is the cheapest point to find the mismatch.
- **One module that holds both formats.** It lost because users who need only one format would pay for the other in binary size and dependencies.

## Consequences

**Easier:**
- Users who never touch Lucene indexes get a small native format with no Lucene-specific code.
- Users who do can open existing Lucene indexes, which makes Kucene useful alongside existing JVM search stacks and for migration.
- Query and scoring code depends on one interface, so it stays independent of the on-disk format.
- Differential testing against real Lucene, already how this project verifies analysis and scoring, extends naturally to storage.

**Harder:**
- There are two formats to maintain instead of one. Every new index feature (a new field type, for example) needs an answer in both, even if that answer is "not supported in this format".
- The interface has to fit both a mature, highly optimised format and a new one. Expect it to change during the first iterations, while both modules are still young.
- Reading Lucene correctly means porting a substantial amount of decoding logic: block-packed postings, the FST, compressed stored fields, checksums and segment metadata. Lucene changes its default codec between minor versions, so supporting "Lucene indexes" is an ongoing commitment, not a one-off port.

**Given up or deferred:**
- **Writing** Lucene-format indexes is not part of this decision. The requirement is to read them. Whether Kucene ever writes Lucene's format is an open question.
- **Which Lucene versions** are readable beyond the 10.x codecs is not decided. Lucene itself reads one major version back (9.x) through its backward-codecs module; whether Kucene matches that is an open question for RAD-0001 or a later record.
- The native format's design is deliberately not settled here. RAD-0001 compares the options.

## Corrections

- 2026-12-04: Decision item 1 first described the file I/O layer as built "over `kotlinx-io`". That is not workable. `kotlinx-io` 0.9.2's `FileSystem` offers only sequential `RawSource`/`RawSink` streams, with no seek, positional read, memory mapping, fsync or file locking, and segment reading needs random access. The I/O layer is a random-access directory implemented per target. `kotlinx-io` can still be used for sequential encoding and buffering. See RAD-0001.

## References

- [RAD-0001](../research/RAD-0001-native-storage-format.md): native storage format research
- A review of the initial modules found the README and KDoc describing `kotlinx-io` storage that did not exist yet, and an unused `kotlinx-io` dependency in core

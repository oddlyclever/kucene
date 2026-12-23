# Keep Kotlin API shapes where they differ from Lucene's, and test the behaviour

ADR-0017 · 2026-12-21 · Status: accepted
Keywords: API parity, method audit, BytesRef, SortField, IOContext, FieldType, builders, signatures, known gaps

## Context

A signature-level audit compared every public method of Lucene 10.6 (all modules but backward-codecs) with Kucene's, both from source and from the compiled JVM classes. A type-level audit had found every public class present but one; the method audit found far more. Most differences fall in ADR-0007's categories. Of the rest, some are plain omissions, which are being ported with differential tests, and the bulk come from four places where Kucene's core API was written in a different shape from Lucene's:

- **Terms and values are strings and byte arrays,** not `BytesRef` / `BytesRefBuilder`.
- **`SortField` is a closed set of Kotlin classes** (`SortField.Numeric`, `SortField.Score`, ...), not one class with a `Type`, getters and setters.
- **Directory I/O has no `IOContext` or read hints,** and its big-endian and little-endian reads have their own names.
- **Core field classes are a small hierarchy** with typed value properties, not `Field` + `FieldType` + `IndexableField.tokenStream` and `Number`-typed accessors.

Queries were already value objects (ADR-0004), as Lucene's are; their parameters are constructor arguments rather than builder calls.

The choice is between keeping these shapes and adding Lucene-shaped entry points where Lucene code has no Kucene equivalent, or rewriting the core public API to match Lucene's signatures one for one.

## Decision

**Kucene keeps its Kotlin API shapes where they differ from Lucene's, and makes every behaviour Lucene offers reachable and tested; a Lucene method is missing only when this ADR or ADR-0007 says why.**

The guiding principle is Kotlin first, Lucene compatible: an API has to make sense to a Kotlin user, and still do everything Lucene's does, with the same results.

- Behaviour is the parity bar: the same documents, queries and settings give the same index files, hits, scores and errors as Lucene 10.6, checked by `jvmTest` differential tests.
- Where Lucene code has no Kucene way to do the same thing, a Lucene-shaped entry point is added: for example `DirectoryReader.open` / `openIfChanged`, `ReaderManager(IndexWriter)`, `IndexWriter.deleteDocuments(Query)`, `Document.add` / `removeField`, field value setters, `BooleanQuery.getClauses(Occur)`.
- The four shape differences above stay: strings for terms, Kotlin `SortField` classes, no `IOContext`, and the core field hierarchy. Each has a direct Kotlin equivalent for what the Lucene method does.
- Mutable-builder methods that only set what a Kucene constructor parameter already sets (for example `GroupingSearch.setIgnoreDocsWithoutGroupField`, `CommonTermsQuery.add`) are covered by the constructor.
- A separate module, `kucene-lucene-api`, gives Lucene ports a head start with Lucene-named aliases for the four shapes (`BytesRef`, `Term`, `TermQuery(Term)`, `SortField(field, SortField.Type, reverse)`, `Sort(fields...)`, `IOContext`); Kucene's own modules never depend on it.
- Every replaced Lucene API is named where a reader looks for it: `docs/lucene-migration.md` maps Lucene API to Kucene API, each module's KDoc says which Lucene class or method a declaration matches, and the agent skills name the Lucene function being replaced.

## What Kucene cannot do, or does not do yet

These are recorded so that nothing missing is silent:

- **Not possible in common Kotlin (ADR-0007 category 2):** `ExecutorService` and `TaskExecutor` search slicing (`IndexSearcher.getSlices`, `slices`), `MemorySegment` and Panama vectorization, `Path`-based directories beyond the JVM, `PrintStream` `CheckIndex` output, JMX, `ServiceLoader` lookups, and the S2 prefix tree and shape factory, which need Google's JVM-only S2 library (ADR-0009).
- **Not reproducible:** Lucene's exact RAM-based flush points, which depend on the JVM (ADR-0016), and segment boundaries under concurrent indexing, which depend on thread scheduling.
- **Known differences kept:** `IndexWriter.addIndexes(Directory...)` rewrites each source segment in the Lucene 10.6 format where Lucene copies its files unchanged, so older segments come in upgraded; the segments, documents and deletes are the same. `addIndexes(CodecReader...)` takes readers over Lucene 10 segments (a Kucene reader's leaves, or `FilterCodecReader` chains over them), not arbitrary `CodecReader` implementations. `TemporalMergePolicy`'s forced merges pick the same segments per time window as Lucene's, but Lucene orders the segments inside each merge by `HashMap` iteration, which is not fixed, so the document order of a forced-merged segment can differ.

## Consequences

- Lucene code ports by translating these four shapes, not line for line; everything it does has an equivalent.
- The audit's scanners are rerun after each Lucene upgrade; a new difference is either ported with a test or added to this ADR.
- The open gaps above stay listed here until they are ported, and each port removes its line.

## Alternatives rejected

- **Rewrite the core API to Lucene's signatures:** a breaking rewrite of the core, store and field types for no difference in what an index or a search produces, and it would bring back Java-shaped types (`BytesRef`, `IOContext`) that common Kotlin does not need.
- **Leave the shape differences undocumented:** a user porting Lucene code finds them one compile error at a time, with no record of whether a missing method is an oversight.

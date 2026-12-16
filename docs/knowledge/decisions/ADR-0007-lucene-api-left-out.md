# Lucene API that Kucene leaves out

ADR-0007 · 2026-12-16 · Status: accepted
Keywords: parity, gap scan, skip, Weight, Scorer, TokenStream, Accountable, JavaCC, lucene.internal, Java platform

## Context

The parity issues list every public Lucene 10.6 method with no same-named counterpart in Kucene. The list comes from a name-based scan, so it mixes real gaps with methods Kucene does not need: plumbing for Java-only platform features, internals that Lucene exposes only so its own modules can share them, and machinery that Kucene's own design replaces. The parity bar is identical behaviour, with anything left out recorded and justified. Recording each skip one by one in KDoc would bury the reasons, so this ADR names the categories, and each issue's close-out lists which category every skipped name falls in.

## Decision

**A public Lucene method may be left out only when it falls in one of these categories. Anything else is ported, with a differential test.**

1. **Superseded by Kucene's query execution model (ADR-0004).** Methods on Lucene's `Weight`, `Scorer`, `ScorerSupplier`, `BulkScorer`, `Collector` and `LeafCollector` plumbing, and on internal subclasses of them, where Kucene's own weights and scorers carry the same behaviour, checked by the query and scoring parity tests.
2. **Java-platform plumbing.** `Accountable` memory accounting (`ramBytesUsed`, `getChildResources`), attribute reflection (`reflectWith`, `reflectAsString`), Java serialization, `ServiceLoader` and named-SPI lookups, `MemorySegment`, `ByteBuffer`, `Path`, `Thread` and `Executor` based APIs, and JMX or system-property switches. Common Kotlin has no counterpart, and none of them change search results.
3. **The list-based analysis chain (RAD-0002).** `TokenStream`'s pull API (`incrementToken`, `reset`, `end`, `close`) and the attribute-source machinery behind it. Kucene's analyzers produce the same tokens, checked by the analysis parity tests.
4. **Generated parser internals.** JavaCC's token manager and production methods inside the query parsers, which Kucene's hand-written parsers replace. The parsers' public behaviour is checked by the query parser parity tests.
5. **Lucene internals.** Classes and methods Lucene marks `@lucene.internal`, or that are public only so Lucene's own packages can share them, such as codec writers' helpers and the internal stages of index writing, when no user-facing behaviour depends on calling them.
6. **Present under a Kotlin name.** A Kotlin property for a getter or setter, an extension function, a companion function or a type alias. These are not gaps, and need no record beyond the issue's close-out.

## Consequences

- Each parity issue closes with a comment that sorts every remaining scan name into ported, one of these categories, or deferred with a linked issue.
- A name in category 5 that a user turns out to need is ported then, with a test; the category is not a reason to refuse it.

## Alternatives rejected

- **Porting every public name:** reproduces Java-platform and internal plumbing that has no meaning in common Kotlin and cannot be tested against behaviour.
- **A KDoc note per skipped name:** over a thousand notes scattered across the code, and none of them say why as a category does.

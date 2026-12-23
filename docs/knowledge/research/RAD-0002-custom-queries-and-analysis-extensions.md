# How common are custom queries and analysis filters, and how should Kucene support them?

RAD-0002 · 2026-12-15
Keywords: custom query, extension point, Weight, Scorer, createWeight, QueryVisitor, sealed Query, TokenFilter, incrementToken, custom analyzer, plugin, drop-in replacement, API shape
Measured against: Apache Lucene 10.6.0 (sources and jars); GitHub code search, run 2026-12-15. Code-search counts are approximate and include forks and vendored copies of Lucene.

## Question

Apache Lucene is extended in two main places. Applications write their own query types by subclassing `Query` and implementing `createWeight`, a `Weight` and a `Scorer`. They write their own analysis steps by subclassing `TokenFilter` and implementing `incrementToken`. Kucene was built with a closed (`sealed`) set of query types, evaluated by `IndexSearcher`, and with analyzers and filters that transform token lists. Is that a problem, given how often these extension points are used?

## What was found

**Index compatibility is not affected.** A Lucene index stores documents, not queries or analysis chains, so an index built by an application that uses custom queries or filters reads and searches normally in Kucene. The one index-level exception is a custom codec: an index whose files name a postings, doc-values or other format that Kucene does not implement cannot be read. That is equally true of Lucene itself.

**Custom queries are common in systems built on Lucene.** GitHub code search for Java files that both declare `extends Query` and implement `createWeight` reports about 6,000 files across hundreds of repositories, and about 1,800 files extend `MultiTermQuery`. Repository-scoped searches put concrete numbers on the major engines: Elasticsearch about 63 such files, OpenSearch about 28, Solr about 18, and Apache Jackrabbit Oak about 9. Beyond the engines, the results include query plugins (learning-to-rank), corpus-linguistics search (BlackLab) and domain-specific search applications. The counts include duplicated forks of Lucene and Solr, so they overstate unique uses, but the pattern is clear: building on Lucene usually means adding query types.

**Lucene's own modules are built the same way.** `join`, `queries`, `sandbox`, `spatial-extras`, `monitor` and others are largely new query types written against the same public `Query`/`Weight`/`Scorer` API that applications use. The extension point is how Lucene grows, not an edge case.

**Custom analysis filters are even more common.** About 12,000 files declare `extends TokenFilter` and implement `incrementToken`, including Elasticsearch (about 17 files), OpenSearch (about 12), Solr (about 6), and a long tail of language-analysis plugins (Japanese, Chinese pinyin, Greek, Turkish, lemmatizers).

## How Kucene compares today

- **Analysis is already extensible.** `Analyzer` and `TokenFilter` are open `fun interface`s in Kucene, and `CustomAnalyzer` composes them. A custom filter is easy to write. It has a different shape from Lucene's (a function over a token list instead of a streaming `incrementToken` loop), so Lucene filter code has to be rewritten rather than copied, but nothing is blocked.
- **Queries are not extensible.** `Query` is `sealed`, and `IndexSearcher` evaluates each type directly. The only hook is narrow (`PointPredicateQuery` for point predicates). An application whose features rest on its own query types has nowhere to put them. That is a capability gap, not just an API difference.

## Options

1. **Port Lucene's `Weight`/`Scorer`/`QueryVisitor` stack and rebuild `IndexSearcher` on it.** Highest compatibility with how Lucene code is written, and it would let Lucene query code be ported almost line by line. It is a large redesign of `IndexSearcher` and every built-in query, with a high risk of regressions in the scoring parity that is already verified.
2. **Keep the closed model and add a custom-query extension point.** An open `CustomQuery` interface (or an unsealed `Query` with a default branch) whose implementation receives the index reader, segment by segment, and returns matching documents with scores, an explanation, and its clause count for `maxClauseCount`. Built-in queries stay as they are. Custom queries compose with them inside `BooleanQuery`, `BoostQuery` and the other wrappers. The contract can borrow Lucene's concepts (per-segment matching, a doc-id iterator, a score, two-phase approximation later) without porting the whole stack.
3. **Do nothing and document the limit.** Cheapest, but it rules Kucene out for the most typical Lucene-based use: building a search feature that needs its own query type.

## Recommendation

Option 1, done properly: one execution contract, Lucene's `Query`/`Weight`/`ScorerSupplier`/`Scorer`/`BulkScorer`, which built-in and custom queries both implement, with `IndexSearcher` only driving it. Option 2 was the first recommendation, but on review it creates two classes of query. Custom queries would lack the pruning, two-phase matching, caching, explanation and match support the built-ins get, or each of those would have to be built twice. That makes extension difficult in a smaller way rather than removing the difficulty. The regression risk of option 1 is handled by migrating in slices behind the existing differential parity tests, with the contract fixed in full before the first slice.

The decision and the contract are recorded in [ADR-0004](../decisions/ADR-0004-one-query-execution-model.md).

For analysis, keep the list-based `TokenFilter`, and document how a Lucene `incrementToken` filter maps onto it.

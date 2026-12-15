# One query execution model for built-in and custom queries

ADR-0004 · 2026-12-15 · Status: accepted, implemented
Keywords: Query, Weight, ScorerSupplier, Scorer, BulkScorer, TwoPhaseIterator, Scorable, ScoreMode, Collector, QueryVisitor, rewrite, createWeight, custom query, extension, sealed Query, IndexSearcher, explain, Matches, query cache, scores as float

## Context

Kucene's `Query` is a `sealed` interface. `IndexSearcher.scoreQuery` evaluates each query type in one large `when` (about 155 branches): it walks every segment, builds a map of every matching document to its score, and returns the map. `explain` has a parallel `when`, and modules such as join, function, spans and the highlighters call the same evaluator. Block-Max WAND is a separate fast path for a few query shapes.

[RAD-0002](../research/RAD-0002-custom-queries-and-analysis-extensions.md) found that writing your own query type is a normal part of building on Apache Lucene. The major search engines and many applications define dozens of them, and Lucene's own modules are built the same way. Kucene has no way to add one.

A side-door extension point, where custom queries implement a small interface while built-in queries keep their privileged evaluator, was considered and rejected. It creates two classes of query. Custom queries would lack what built-ins get (dynamic pruning, two-phase matching, impacts, caching, explanations, match positions for highlighting), or each of those features would have to be built twice. It would also leave the eager, whole-index score map as the core of search, which is the opposite of how Lucene executes queries and the root of the gap.

Lucene-shaped `Weight`, `ScorerSupplier`, `Scorer`, `BulkScorer`, `Scorable`, `ScoreMode`, `Collector`, `QueryVisitor` and `TwoPhaseIterator` types already exist in Kucene from the API-coverage work, but nothing executes through them.

## Decision

**Every query, built-in or user-defined, executes through one contract, Lucene's, and `IndexSearcher` only drives that contract.** There is no per-type dispatch in the searcher, and built-in queries have no capability a custom query cannot also have.

### The contract

- **`Query` is an open interface,** no longer sealed. It has three members, as in Lucene 10.6:
  - `createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight`, which is required.
  - `rewrite(searcher: IndexSearcher): Query`, which defaults to `this`.
  - `visit(visitor: QueryVisitor)`, which defaults to `visitor.visitLeaf(this)`.

  Queries keep value semantics through `equals`, `hashCode` and `toString`. Built-in queries stay data classes, and a user query is any class that implements the interface.
- **`Weight`** is the per-search, per-query state: statistics, similarity scorer and boost. It is created once per search and asked per segment through `scorerSupplier(context)`, `explain(context, doc)`, `matches(context, doc)`, `count(context)` (`-1` when unknown) and `isCacheable(context)`. `scorer` and `bulkScorer` are derived from `scorerSupplier`, as in Lucene.
- **`ScorerSupplier`** separates costing from building: `cost()`, then `get(leadCost)`, `bulkScorer()` and `setTopLevelScoringClause()`, so conjunctions can lead with their cheapest clause.
- **`Scorer`** iterates one segment's matches in doc-id order, through `iterator()` and `docID()`, and scores the current one through `score()`. Optional parts are `twoPhaseIterator()` (a cheap approximation confirmed by `matches()`), `advanceShallow` and `getMaxScore` for impact-based pruning, `setMinCompetitiveScore`, and `getChildren`.
- **`BulkScorer`** scores a doc-id range into a `LeafCollector` and honours live docs. `Collector`, `LeafCollector`, `Scorable` and `ScoreMode` are the collection side, as in Lucene.
- **`QueryVisitor`** walks a query through the query's own `visit`, which replaces the external `when`-based walker. The clause limit, term extraction for highlighting, and field filtering all use it.
- **Scores are `Float` end to end,** as in Lucene, including `ScoreDoc.score` and `TopDocs`. Kucene's results are currently `Double` that is rounded where parity needed it. Making them float removes that whole class of rounding mismatch. This is a public API change, made before the first release.
- **Statistics and similarity go through the searcher:** `collectionStatistics`, `termStatistics` and `similarity`. A weight obtains its `SimScorer` from the searcher's similarity, so a custom `Similarity` applies to custom queries exactly as it does to built-ins.

### The searcher

`IndexSearcher` does what Lucene's does:
- It rewrites to a fixpoint, then runs the clause-count visitor.
- It creates the weight, wrapped by the query cache when one is set.
- For each segment, it gets the leaf collector and runs the bulk scorer over live docs, honouring the timeout and early termination.
- It merges per-leaf results through `CollectorManager`.

`search`, `count`, `searchAfter`, sorting, `explain` and `matches` are all built on this path. `count` uses `Weight.count` when it can.

### Consumers

Join, block-join, function and value-source queries, spans, intervals, monitor, the highlighters, facets and grouping all consume weights and scorers, not a score map.

### Concurrency

Searching segments in parallel (Lucene's slices and executor) is out of scope here. The contract keeps weights immutable after creation and leaf scoring independent per segment, so it can be added later without changing the contract.

## Migration

The contract above is fixed before any slice is built, so the order of slices cannot shape it. Slices only decide which query types move first.

1. **Contract and driver.** Unseal `Query` and add `createWeight`, `rewrite` and `visit`. Move `IndexSearcher` to the rewrite-weight-scorer-collector path, and switch scores to `Float`. Query types not yet ported run behind one internal, temporary adapter: a `Weight` whose per-segment scorer reads from the existing evaluator.

   The adapter is never public and never used by new code. Each later slice deletes the evaluator branches it replaces, and the final slice deletes the adapter. From this slice on, a user-defined query is fully supported.
2. **Leaf and wrapper queries:** term, match-all and match-none, constant-score, boost, and field-exists.
3. **Boolean:** conjunction, disjunction, required-excluded and required-optional scorers, minimum-should-match, and Block-Max WAND/MaxScore through impacts. This replaces the separate WAND fast path.
4. **Positional:** phrase, multi-phrase and sloppy phrase, with two-phase iteration.
5. **Multi-term:** prefix, wildcard, regexp, fuzzy, term range, automaton and term-in-set, with Lucene's rewrite methods.
6. **Points, doc values, geo and shapes,** including IndexOrDocValues and index-sorted ranges.
7. **Spans and intervals.**
8. **Function, value-source, feature and distance-feature queries,** and rescoring.
9. **Join and block-join queries.**
10. **Vector queries:** KNN, diversifying, similarity-threshold, seeded and patience.
11. **Remaining sandbox and misc queries:** covering, combined-field, Indri, Bayesian and log-odds fusion, term automaton and phrase wildcard. Then **delete the evaluator and the adapter.**

Every slice keeps the full build green, and the existing differential parity tests guard each step.

**Exit criteria:**
- No query-type dispatch remains in `IndexSearcher`.
- The legacy evaluator and the adapter are gone.
- All parity tests pass.
- A custom-query test suite passes. It covers a user-defined query nested inside `BooleanQuery` and `BoostQuery`, with matching documents and scores identical to an equivalent Lucene custom query, `explain`, `matches`, query caching, clause counting, and pruning in top-k search.

## Progress

All slices are done. Every built-in query implements `createWeight`, `Query.createWeight` is abstract, and the per-type evaluator and the temporary adapter are deleted. Block-Max WAND lives in the scorers: term scorers skip blocks by their impacts and pure disjunctions prune with MaxScore, driven by the minimum competitive score that top-scores collection passes down. The separate fast path is gone.

## Consequences

- Applications can add query types with the same power as the built-ins, and Lucene query code ports structurally (`createWeight`, `Weight`, `Scorer`) rather than being redesigned.
- Search becomes lazy and per-segment, so memory no longer grows with the number of matches.
- `ScoreDoc.score` and related APIs change from `Double` to `Float`.
- This is the largest change to the core since it was written. Every query type is touched, and it runs over several slices.

## Alternatives rejected

- **A side-door extension interface** next to the sealed evaluator: two classes of query, with features duplicated or missing. See Context.
- **Leaving `Query` sealed:** it rules out the most common way Lucene is extended.

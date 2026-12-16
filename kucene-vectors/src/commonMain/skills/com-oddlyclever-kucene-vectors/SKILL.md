---
name: com-oddlyclever-kucene-vectors
description: >-
  Vector search and semantic search in Kotlin Multiplatform: store embeddings
  and find the nearest neighbours of a query vector (k-NN, approximate nearest
  neighbour, HNSW), with cosine, dot-product or Euclidean similarity, and
  combine the result with keyword search (hybrid search, reciprocal rank
  fusion). Use instead of hand-rolling brute-force similarity search or
  calling an external vector database for an on-device or in-process index.
  Also provides vector math utilities (dot product, L2 normalization), scalar
  and int4 quantization to shrink embeddings, and k-means clustering, ported
  from Apache Lucene®.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene vectors

## What it solves

Find the items most similar to a query embedding (semantic search, recommendations, "more like this"), quickly, in memory, on any Kotlin target, and blend those results with keyword (BM25) results.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

```kotlin
val vectors = HnswVectorIndex(dimensions = 384, similarity = VectorSimilarity.Cosine)
vectors.add(docId, embedding)                                   // FloatArray of exactly 384 values
val nearest: TopDocs = vectors.search(queryEmbedding, topK = 10)

val keyword: TopDocs = textIndex.search(TermQuery("body", "timeout"), topN = 10)
val hybrid: TopDocs = fuseReciprocalRank(keyword, nearest, topN = 10)   // one ranking from both
```

Use the same doc ids in the vector index and the text index, for example the id `InMemoryIndex.addDocument` returned, so the two result lists can be fused. For custom HNSW scoring, merging, and quantization integrations, the module also exposes `RandomVectorScorer.AbstractRandomVectorScorer`, `UpdateableRandomVectorScorer.AbstractUpdateableRandomVectorScorer`, `HnswGraph.CollectionNodesIterator`, `HnswUtil.graphIsRooted`, `IncrementalHnswGraphMerger.GraphReader.reader`, `ScalarQuantizedVectorSimilarity.ByteVectorComparator`, and `SampleReader` (`copy`, `getVectorByteLength`).

## Invariants and traps

**Every vector must have exactly `dimensions` values.** Similarity throws `IllegalArgumentException` for mismatched lengths, for NaN values, and for a zero vector under cosine similarity.

**A doc id can be added only once.** Adding the same id again throws instead of replacing the vector.

**HNSW is approximate.** Recall depends on `maxConnections`, `efConstruction` and `efSearch`. If results look wrong on large sets, raise `efSearch`, which costs time per query.

## What moved, and what it used to be called

This is the first release. In-memory vector search is `HnswVectorIndex` here. KNN queries over a Lucene index (`KnnFloatVectorQuery`, `KnnByteVectorQuery`) are in `com.oddlyclever:kucene-core`.

## What it is not for

It does not compute embeddings. Produce them with your own model and pass in `FloatArray`s.

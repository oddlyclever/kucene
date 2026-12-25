---
name: com-oddlyclever-kucene-spatial-extras
description: 2D and temporal spatial strategies, prefix trees (Geohash, Quad, PackedQuad, NumberRange, DateRange), bounding-box and point-vector indexing, serialized shape DocValues, heatmaps, and Geo3D shape adapters for Kucene.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: "https://github.com/oddlyclever/kucene"
---

# Using com.oddlyclever.kucene:kucene-spatial-extras

## What it solves

Provides `SpatialStrategy` implementations over `InMemoryIndex` and `Lucene10IndexWriter` for points, axis-aligned bounding boxes (with antimeridian wrap), grid prefix trees (`Geohash`, `Quad`, `PackedQuad`), hierarchical calendar ranges (`DateRangePrefixTree`), serialized exact-shape verification (`CompositeSpatialStrategy`), and 2D spatial facet heatmaps without JVM-only geometry runtime dependencies.

## How it is meant to be used

Choose a `SpatialContext` (`SpatialContext.GEO` for WGS84/spherical degrees, `SpatialContextFactory().apply { geo = false }.newSpatialContext()` for planar Cartesian coordinates, or `Geo3dSpatialContextFactory(PlanetModel.WGS84).newSpatialContext()` when indexing `:kucene-spatial3d` polygons and paths), index every field returned by `strategy.createIndexableFields(shape)`, and query via `strategy.makeQuery(SpatialArgs(op, shape))`:

```kotlin
val ctx = SpatialContext.GEO
val sf = ctx.getShapeFactory()
val strategy = RecursivePrefixTreeStrategy(GeohashPrefixTree(ctx, 9), "location")

index.addDocument(Document(listOf(StringField("id", "doc-1")) + strategy.createIndexableFields(sf.pointXY(-73.9857, 40.7484))))

val args = SpatialArgs(SpatialOperation.Intersects, sf.circle(-73.98, 40.75, 0.25))
val hits = searcher.search(strategy.makeQuery(args), 10)
```

For exact polygon filtering, combine `RecursivePrefixTreeStrategy` with `SerializedDVStrategy` inside `CompositeSpatialStrategy`, or index 4-field boxes with `BBoxStrategy` and rank via `makeOverlapRatioValueSource(...)`. For time ranges, index `UtcDateTime` or `[YYYY-MM TO YYYY-MM]` shapes from `DateRangePrefixTree.INSTANCE` with `NumberRangePrefixTreeStrategy` (and aggregate counts with `calcFacets(...)` returning `Facets` / `FacetParentVal`).

## Invariants and traps

- **Use `Geo3dShapeFactory` for polygons and paths.** `SpatialContext.GEO.getShapeFactory()` supports points, rectangles, circles, and `ShapeCollection`; multi-vertex polygons require `Geo3dSpatialContextFactory` + `(ctx.getShapeFactory() as Geo3dShapeFactory).polygon(...)`.
- **`makeQuery(SpatialArgs)` throws `UnsupportedSpatialOperation` when the strategy cannot evaluate the predicate.** For example, `PointVectorStrategy` supports `Intersects` and `IsWithin` only; `TermQueryPrefixTreeStrategy` supports `Intersects` only; `CompositeSpatialStrategy` does not support `BBoxIntersects`, `BBoxWithin`, or `IsDisjointTo`.
- **`CompositeSpatialStrategy.makeDistanceValueSource` throws `UnsupportedOperationException`.** Call `geometryStrategy.makeDistanceValueSource(...)` or maintain a paired `PointVectorStrategy` field for distance sorting.
- **Keep `SpatialFieldOptions.docValues = true` when ranking or distance-sorting.** Both `PointVectorStrategy.makeDistanceValueSource` and `BBoxStrategy.makeOverlapRatioValueSource` read raw IEEE-754 double bits from numeric DocValues (`DoubleDocValuesField`).
- **`DateRangePrefixTree` uses UTC `UtcDateTime` and ISO-8601 strings (`[start TO end]`)** rather than `java.util.Calendar`. Leave trailing fields coarsened with `DateLevel` precision instead of manually padding zero components.

## What moved, and what it used to be called

- Spatial4j primitives (`SpatialContext`, `SpatialContextFactory`, `Shape`, `Point`, `Rectangle`, `Circle`, `ShapeCollection`, `SpatialRelation`, `DistanceUtils`, `GeohashUtils`, `BinaryCodec`) moved from `org.locationtech.spatial4j.*` into `com.oddlyclever.kucene.spatial.shape`.
- Field option flags for `PointVectorStrategy` and `BBoxStrategy` use immutable `SpatialFieldOptions` instead of Lucene's mutable `FieldType`.
- `DateRangePrefixTree` uses pure-Kotlin `UtcDateTime` and `DateLevel` in place of `java.util.Calendar`.
- `S2PrefixTree` / `S2PrefixTreeCell` / `S2ShapeFactory`, JTS WKT polygon parsing, and `BytesRefIteratorTokenStream` are omitted in this pure-Kotlin KMP module (see repository ADR-0009).

## What it is not for

- Do not use `:kucene-spatial-extras` when only fast 3D WGS84 point-in-polygon/radius BKD queries are needed; `:kucene-spatial3d` handles `Geo3DPoint` and `Geo3DDocValuesField` directly with lower overhead.
- Do not use `PrefixTreeStrategy` cell tokens directly as stored display fields; index a separate `StoredField` or use `SerializedDVStrategy` if original coordinates must be retrieved.

---
name: com-oddlyclever-kucene-kucene-spatial-extras
description: >-
  Search shapes and date ranges, not just points, in Kotlin Multiplatform: index
  points, rectangles, circles, polygons or paths and find those that intersect,
  lie within, contain or equal a query shape; rank bounding boxes by how much
  they overlap; sort by distance; draw heatmaps (counts per grid cell for a
  map); and index calendar or number ranges such as opening hours or validity
  periods and query or facet them by overlap. Use instead of hand-rolling
  geohash cells, quadtrees, bounding-box overlap or date-range intersection.
  Ports Apache Lucene®'s spatial-extras (SpatialStrategy, prefix trees,
  BBoxStrategy, DateRangePrefixTree) without the Spatial4j or JTS libraries. For
  points only, by radius, box or polygon,
  com.oddlyclever.kucene:kucene-spatial3d is simpler and faster.
license: Apache-2.0
metadata:
  version: "0.1.1"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene spatial extras

## What it solves

Finding documents by a shape or a range they cover, rather than by a point: which delivery zones contain this address, which map sheets overlap this view, which bookings intersect this week. Each `SpatialStrategy` turns a shape into fields for the index and a shape plus an operation into a query, for any index `com.oddlyclever.kucene:kucene-core` searches.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Choose a `SpatialContext`, index every field returned by `strategy.createIndexableFields(shape)`, and query with `strategy.makeQuery(SpatialArgs(operation, shape))`:

```kotlin
val ctx = SpatialContext.GEO                                      // longitude/latitude degrees on a sphere
val sf = ctx.getShapeFactory()
val strategy = RecursivePrefixTreeStrategy(GeohashPrefixTree(ctx, 9), "location")

index.addDocument(Document(listOf(StringField("id", "doc-1")) + strategy.createIndexableFields(sf.pointXY(-73.9857, 40.7484))))

val args = SpatialArgs(SpatialOperation.Intersects, sf.circle(-73.98, 40.75, 0.25))
val hits = searcher.search(strategy.makeQuery(args), 10)
```

For flat x/y coordinates, make the context with `SpatialContextFactory().apply { geo = false }.newSpatialContext()`.

Choose the strategy by what you index:

- Any shape, approximated by grid cells: `RecursivePrefixTreeStrategy`, over `GeohashPrefixTree` or a quad tree. `HeatmapFacetCounter` counts documents per cell of its grid for a heatmap.
- Any shape, matched exactly: `CompositeSpatialStrategy`, which narrows with a `RecursivePrefixTreeStrategy` and checks each candidate against the shape a `SerializedDVStrategy` stored.
- One rectangle per document, ranked by overlap: `BBoxStrategy` with `makeOverlapRatioValueSource(...)`.
- One point per document, sorted by distance: `PointVectorStrategy` with `makeDistanceValueSource(...)`.
- Date ranges: `NumberRangePrefixTreeStrategy(DateRangePrefixTree.INSTANCE, field)`, with shapes parsed from text such as `[2024-01 TO 2024-03]`. `calcFacets(...)` counts per calendar unit.

## Invariants and traps

**X comes first: longitude, then latitude.** `pointXY(-73.98, 40.75)` is New York. `com.oddlyclever.kucene:kucene-spatial3d` takes latitude first.

**A circle's radius is in degrees with a geographic context,** not in kilometres or metres. `DistanceUtils` converts.

**The default shape factory makes no polygons.** `SpatialContext.GEO.getShapeFactory()` supports points, rectangles, circles, and `ShapeCollection`. For polygons and paths, make the context with `Geo3dSpatialContextFactory(PlanetModel.WGS84).newSpatialContext()` and cast its shape factory to `Geo3dShapeFactory`.

**`makeQuery` throws `UnsupportedSpatialOperation` when the strategy cannot evaluate the operation.** `PointVectorStrategy` supports `Intersects` and `IsWithin` only; `TermQueryPrefixTreeStrategy` supports `Intersects` only; `RecursivePrefixTreeStrategy` supports `Intersects`, `IsWithin` and `Contains`; `CompositeSpatialStrategy` does not support `BBoxIntersects`, `BBoxWithin`, or `IsDisjointTo`.

**Some strategies restrict the shape too.** `PointVectorStrategy` indexes points and queries by rectangle or circle, and `BBoxStrategy` queries by rectangle. Anything else throws `UnsupportedOperationException`.

**`CompositeSpatialStrategy.makeDistanceValueSource` throws `UnsupportedOperationException`.** Call it on its `geometryStrategy`, or keep a `PointVectorStrategy` field beside it for distance sorting.

**Ranking and distance sorting need doc values.** Leave `SpatialFieldOptions.docValues` at `true`, because `PointVectorStrategy` and `BBoxStrategy` read their coordinates from doc values.

**Dates are UTC, and precision is part of the value.** `DateRangePrefixTree` takes `UtcDateTime` or ISO-8601 text. `2024-03` means all of March; writing out the day and time as zeros narrows it to one instant.

## What moved, and what it used to be called

This is the first published release. The shape an agent will guess is Lucene's module with Spatial4j, and Kucene differs from it:

- The Spatial4j types (`SpatialContext`, `Shape`, `Point`, `Rectangle`, `DistanceUtils` and so on) are in `com.oddlyclever.kucene.spatial.shape`, not `org.locationtech.spatial4j`.
- `PointVectorStrategy` and `BBoxStrategy` take an immutable `SpatialFieldOptions` instead of Lucene's mutable `FieldType`.
- `DateRangePrefixTree` uses `UtcDateTime` and `DateLevel` in place of `java.util.Calendar`.
- The S2 prefix tree and shape factory, and parsing polygons from well-known text (WKT) with JTS, have no equivalent here.

## What it is not for

- When only points are searched, by radius, box or polygon, `Geo3DPoint` in `com.oddlyclever.kucene:kucene-spatial3d` does it directly with lower overhead.
- The cell tokens a prefix tree indexes are not coordinates to show. Index a separate `StoredField`, or use `SerializedDVStrategy`, to get the original shape back.

# Spatial shape model and prefix-tree indexing for kucene-spatial-extras

ADR-0009 · 2026-12-16 · Status: accepted

## Context

Apache Lucene's `lucene-spatial-extras` module builds its spatial strategies (`PointVectorStrategy`, `BBoxStrategy`, `RecursivePrefixTreeStrategy`, `TermQueryPrefixTreeStrategy`, `SerializedDVStrategy`, and `CompositeSpatialStrategy`), spatial prefix trees (`GeohashPrefixTree`, `QuadPrefixTree`, `PackedQuadPrefixTree`, `NumberRangePrefixTree`, `DateRangePrefixTree`), and shape value sources on top of two external JVM ecosystems:

1. **Spatial4j** (`org.locationtech.spatial4j.*`) for `Shape`, `Point`, `Rectangle`, `Circle`, `ShapeCollection`, `SpatialRelation`, `SpatialContext`, `ShapeFactory`, `DistanceCalculator`, `DistanceUtils`, `GeohashUtils`, `BinaryCodec`, and reflection-driven `SpatialContextFactory`.
2. **Optional JVM geometry libraries** used by specific extensions: JTS (`JtsSpatialContext` / WKT polygon parsing) and Google S2 Geometry (`S2PrefixTree` / `S2PrefixTreeCell` / `S2ShapeFactory`, using `com.google.common.geometry.*`).

In addition, Lucene's prefix-tree strategies index cell tokens through a pull-based `BytesRefIteratorTokenStream` wrapped in a Lucene `Field(name, tokenStream, FieldType)` rather than materialized term fields, and `SpatialContextFactory.makeSpatialContext(Map, ClassLoader)` instantiates context subclasses via Java reflection.

Kucene's `commonMain` target set spans JVM, Android, Apple/Linux/Windows native, JS, and WasmJS with no JVM reflection and no dependency on JVM-only libraries. At the same time, `:kucene-spatial3d` already provides pure-Kotlin 3D ellipsoidal geometry (`GeoShape`, `GeoPoint`, `GeoBBox`, `GeoCircle`, `GeoPolygonFactory`, `PlanetModel`, `LatLonBounds`, `XYZBounds`) and Lucene's `lucene-spatial-extras` module bridges those shapes into `Spatial4j` via `Geo3dShape`, `Geo3dShapeFactory`, `Geo3dSpatialContextFactory`, and `Geo3dDistanceCalculator`.

## Decision

1. **Port a pure-Kotlin Spatial4j core subset directly into `:kucene-spatial-extras`.**
   `com.oddlyclever.kucene.spatial.shape` provides pure-Kotlin implementations of `Shape`, `Point`, `Rectangle`, `Circle`, `ShapeCollection`, `SpatialRelation`, `SpatialContext`, `SpatialContextFactory`, `ShapeFactory`, `DistanceCalculator` (Haversine, Vincenty sphere, Cartesian), `DistanceUtils`, `GeohashUtils`, and `BinaryCodec` matching Spatial4j's `GEO` and cartesian geometry semantics and Lucene's binary shape encoding.
2. **Bridge `:kucene-spatial3d` into the `SpatialContext` / `Shape` model via explicit factories.**
   Provide `Geo3dSpatialContextFactory`, `Geo3dShapeFactory`, `Geo3dShape`, `Geo3dPointShape`, `Geo3dCircleShape`, `Geo3dRectangleShape`, and `Geo3dDistanceCalculator` delegating directly to `:kucene-spatial3d`'s `PlanetModel`, `GeoShape`, `GeoBBox`, `GeoCircle`, `GeoPoint`, and `XYZBounds`/`LatLonBounds`, without requiring runtime classloading.
3. **Materialize prefix-tree cell tokens as `StringField` entries on `Document`.**
   `InMemoryIndex` and `Lucene10IndexWriter` index explicit `Field` instances (`StringField`, `DoublePointField`, `DoubleDocValuesField`, `BinaryDocValuesField`) rather than custom pull `TokenStream` fields. Strategies emit one non-stored `StringField` per indexed cell token (`createIndexableFields`), preserving identical inverted-index term posting lists for every prefix-tree query (`IntersectsPrefixTreeQuery`, `WithinPrefixTreeQuery`, `ContainsPrefixTreeQuery`, `DisjointPrefixTreeQuery`, `PrefixTreeFacetCounter`, and `HeatmapFacetCounter`).
4. **Omit JVM-only S2, JTS, and reflection factories from `commonMain` (see [ADR-0007](ADR-0007-lucene-api-left-out.md)).**
   - `S2PrefixTree`, `S2PrefixTreeCell`, and `S2ShapeFactory` depend on `com.google.common.geometry.*` and have no pure-Kotlin KMP port in this release.
   - Reflection-based `SpatialContextFactory` class loading (`contextFactory` / `spatialContextFactory` string class names) is replaced by explicit factory selection (`SpatialContext.GEO`, `SpatialContextFactory`, `Geo3dSpatialContextFactory`).
   - Full JTS polygon/WKT parsing is out of scope for `:kucene-spatial-extras`; callers needing multi-vertex spherical or WGS84 polygons construct shapes through `Geo3dShapeFactory` (`GeoPolygonFactory`).
   - `BytesRefIteratorTokenStream` and `CellToBytesRefIterator` are omitted as internal streaming adapters replaced by materialized `StringField` fields.

## Rejected alternatives

- **Depend on `spatial4j` in `jvmMain` only with empty `expect`/`actual` stubs elsewhere:** rejected because it breaks Kucene's Kotlin-Multiplatform-first guarantee (every module must compile and run identically on Native, JS, WasmJS, Android, and JVM).
- **Port Google S2 (`S2CellId`, Hilbert curve projections, `S2Projections`) alongside Geohash and Quad trees:** deferred because `GeohashPrefixTree`, `QuadPrefixTree`, `PackedQuadPrefixTree`, `NumberRangePrefixTree`, and `DateRangePrefixTree` cover all standard grid, quad, numeric, and calendar range indexing without pulling an unrequested geometry library port into `kucene-spatial-extras`.
- **Use `Geo3d` shapes directly as the sole shape model and skip Spatial4j types:** rejected because `PointVectorStrategy`, `BBoxStrategy`, `GeohashPrefixTree`, `QuadPrefixTree`, `NumberRangePrefixTree`, and Lucene's `SpatialArgs` / `SpatialOperation` / `DistanceValueSource` / `BBoxOverlapRatioValueSource` APIs require planar/spherical `Point`, `Rectangle`, `Circle`, and `SpatialContext` semantics.

## Consequences

- `:kucene-spatial-extras` depends only on `:kucene-core`, `:kucene-spatial3d`, and the Kotlin standard library (`commonMain`), targeting all KMP platforms identically.
- Differential tests in `jvmTest` compare `PointVectorStrategy`, `BBoxStrategy`, `GeohashPrefixTree`, `QuadPrefixTree`, `PackedQuadPrefixTree`, `NumberRangePrefixTree`, `DateRangePrefixTree`, `SerializedDVStrategy`, `CompositeSpatialStrategy`, `PrefixTreeFacetCounter`, `HeatmapFacetCounter`, `Geo3dShapeFactory`, and spatial value sources directly against Apache Lucene `10.6.0` `lucene-spatial-extras`.
- Should S2 grid support be added later, it can be introduced cleanly as an additional `SpatialPrefixTree` implementation in `:kucene-spatial-extras` or a follow-up ADR without changing existing strategy or shape APIs.

---
name: com-oddlyclever-kucene-spatial3d
description: >-
  Geospatial search on a 3D model of the Earth in Kotlin Multiplatform: find
  points within a distance (radius search), inside a bounding box, inside a
  polygon (including very large polygons), or along a path or route, with
  accurate math on a sphere or the WGS84 ellipsoid, and sort results by
  distance. Use instead of hand-rolling great-circle (haversine) distance or
  point-in-polygon tests over latitude and longitude. Ports Apache Lucene®'s
  spatial3d (Geo3D) module: Geo3DPoint, Geo3DDocValuesField, PlanetModel and
  the GeoShape family.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene spatial3d

## What it solves

Location search that stays accurate over long distances and near the poles: points within a radius, inside a box, polygon or corridor, measured on a sphere or on the WGS84 ellipsoid rather than on a flat map.

Called from Kotlin only (JVM, Android and Kotlin Multiplatform). There is no JavaScript (`@JsExport`) or Swift/Objective-C framework surface, so call it from Kotlin code even on JS and Apple targets.

## How it is meant to be used

Points are packed into 3D coordinates for indexing, and queries are `Query` objects for `com.oddlyclever.kucene:kucene-core`'s `IndexSearcher`:

```kotlin
val packed: ByteArray = Geo3DPoint.packPoint(PlanetModel.WGS84, 37.7749, -122.4194)   // degrees
val nearby: Query = Geo3DPoint.newDistanceQuery("location", PlanetModel.WGS84, 37.7749, -122.4194, radiusMeters = 5_000.0)
val inPolygon: Query = Geo3DPoint.newPolygonQuery("location", PlanetModel.WGS84, polygon)
```

`newBoxQuery`, `newPathQuery`, `newLargePolygonQuery` and `newShapeQuery` cover the other shapes.

## Invariants and traps

**Index and query on the same `PlanetModel`.** A point packed with `PlanetModel.SPHERE` and queried with `PlanetModel.WGS84` lands in the wrong place, which shows up as missing or extra hits near the edge of a shape.

**Latitude comes first, in degrees.** Functions that take latitude and longitude take degrees in that order. The lower-level geometry classes (`GeoPoint`) take radians, so convert with `Geo3DUtil.fromDegrees`.

## What moved, and what it used to be called

This is the first release. Packages are `com.oddlyclever.kucene.spatial3d` and `com.oddlyclever.kucene.spatial3d.geom`, not `org.apache.lucene.spatial3d`. `Geo3DDocValuesField` supports both stateful instances (`setLocationValue`, `toDocValuesField`) and static factories/distance sorts, and `SerializableObject` provides `writeClass`, `writeHomogeneousArray`, `readHomogeneousArray`, and `readHeterogeneousArray` alongside `writeObject`/`readObject`. Flat-earth latitude/longitude points (`LatLonPoint`-style queries) are in `com.oddlyclever.kucene:kucene-core`.

## What it is not for

It is not a GIS or map-rendering library, and it does no geocoding or projection.

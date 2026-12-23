package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * A port of Lucene's `Tessellator`: splits a [Polygon] (with holes) into triangles by ear clipping, with
 * Lucene's hole bridging, curing and splitting steps and its z-order (morton) speed-up for large polygons, so the
 * triangles are the ones Lucene produces. Vertices are carried in Lucene's encoded integer coordinates.
 */
public object Tessellator {
    private const val VERTEX_THRESHOLD = 80

    /** One output triangle: encoded `(x, y)` vertices `a`, `b`, `c` and whether each edge lies on the polygon. */
    public class Triangle internal constructor(
        public val aX: Int, public val aY: Int, public val ab: Boolean,
        public val bX: Int, public val bY: Int, public val bc: Boolean,
        public val cX: Int, public val cY: Int, public val ca: Boolean,
    ) {
        /** Returns the quantized X coordinate for vertex index `0`, `1`, or `2`. */
        public fun getEncodedX(vertex: Int): Int = when (vertex) {
            0 -> aX
            1 -> bX
            2 -> cX
            else -> throw IndexOutOfBoundsException("Index $vertex out of bounds for length 3")
        }

        /** Returns the quantized Y coordinate for vertex index `0`, `1`, or `2`. */
        public fun getEncodedY(vertex: Int): Int = when (vertex) {
            0 -> aY
            1 -> bY
            2 -> cY
            else -> throw IndexOutOfBoundsException("Index $vertex out of bounds for length 3")
        }

        /** Returns `true` if the edge starting at [startVertex] (`0`, `1`, or `2`) lies on the polygon boundary. */
        public fun isEdgefromPolygon(startVertex: Int): Boolean = when (startVertex) {
            0 -> ab
            1 -> bc
            2 -> ca
            else -> throw IndexOutOfBoundsException("Index $startVertex out of bounds for length 3")
        }
    }

    private enum class State { Init, Cure, Split }

    private class Node(
        val idx: Int,
        val vrtxIdx: Int,
        val polyX: DoubleArray,
        val polyY: DoubleArray,
        val x: Int,
        val y: Int,
        val morton: Long,
    ) {
        var previous: Node? = null
        var next: Node? = null
        var previousZ: Node? = null
        var nextZ: Node? = null
        var isNextEdgeFromPolygon = true

        val px: Double get() = polyX[vrtxIdx]
        val py: Double get() = polyY[vrtxIdx]

        fun copy(): Node = Node(idx, vrtxIdx, polyX, polyY, x, y, morton).also {
            it.previous = previous
            it.next = next
            it.previousZ = previousZ
            it.nextZ = nextZ
            it.isNextEdgeFromPolygon = isNextEdgeFromPolygon
        }
    }

    private val Node.n: Node get() = next!!
    private val Node.p: Node get() = previous!!

    private fun interleave(even: Int, odd: Int): Long {
        var v1 = 0x00000000FFFFFFFFL and even.toLong()
        var v2 = 0x00000000FFFFFFFFL and odd.toLong()
        v1 = (v1 or (v1 shl 16)) and 0x0000FFFF0000FFFFL
        v1 = (v1 or (v1 shl 8)) and 0x00FF00FF00FF00FFL
        v1 = (v1 or (v1 shl 4)) and 0x0F0F0F0F0F0F0F0FL
        v1 = (v1 or (v1 shl 2)) and 0x3333333333333333L
        v1 = (v1 or (v1 shl 1)) and 0x5555555555555555L
        v2 = (v2 or (v2 shl 16)) and 0x0000FFFF0000FFFFL
        v2 = (v2 or (v2 shl 8)) and 0x00FF00FF00FF00FFL
        v2 = (v2 or (v2 shl 4)) and 0x0F0F0F0F0F0F0F0FL
        v2 = (v2 or (v2 shl 2)) and 0x3333333333333333L
        v2 = (v2 or (v2 shl 1)) and 0x5555555555555555L
        return (v2 shl 1) or v1
    }

    private fun ucmp(a: Long, b: Long): Int = (a xor Long.MIN_VALUE).compareTo(b xor Long.MIN_VALUE)

    /** `true` for clockwise, as Lucene's `Polygon.getWindingOrder`. */
    private fun isClockwise(lats: DoubleArray, lons: DoubleArray): Boolean {
        var windingSum = 0.0
        val numPts = lats.size - 1
        var j = 0
        for (i in 1 until numPts) {
            windingSum += (lons[j] - lons[numPts]) * (lats[i] - lats[numPts]) - (lats[j] - lats[numPts]) * (lons[i] - lons[numPts])
            j = i
        }
        return !(windingSum < 0)
    }

    /** A ring's coordinates (x = longitude for geographic shapes), winding, bounds, and how vertices encode. */
    private class Ring(val xs: DoubleArray, val ys: DoubleArray, val clockwise: Boolean, val minX: Double, val maxX: Double, val minY: Double, val maxY: Double)

    private fun geoRing(p: Polygon) = Ring(p.lons, p.lats, isClockwise(p.lats, p.lons), p.minLon, p.maxLon, p.minLat, p.maxLat)

    private fun xyRing(p: XYPolygon): Ring {
        // Lucene's XYPolygon computes its winding in float arithmetic.
        var windingSum = 0.0
        val x = p.x
        val y = p.y
        val numPts = x.size - 1
        var j = 0
        for (i in 1 until numPts) {
            val t1 = f32(f32(x[j] - x[numPts]) * f32(y[i] - y[numPts]))
            val t2 = f32(f32(y[j] - y[numPts]) * f32(x[i] - x[numPts]))
            windingSum += f32(t1 - t2)
            j = i
        }
        return Ring(DoubleArray(x.size) { x[it].toDouble() }, DoubleArray(y.size) { y[it].toDouble() }, !(windingSum < 0), p.minX, p.maxX, p.minY, p.maxY)
    }

    private fun f32(v: Float): Float = Float.fromBits(v.toRawBits())

    /** Triangulates [polygon] as Lucene's `Tessellator.tessellate(polygon, checkSelfIntersections)` does. */
    public fun tessellate(polygon: Polygon, checkSelfIntersections: Boolean = false): List<Triangle> =
        tessellate(geoRing(polygon), polygon.holes.map { geoRing(it) }, checkSelfIntersections, { GeoEncoding.encodeLongitude(it) }, { GeoEncoding.encodeLatitude(it) })

    /** Triangulates a cartesian [polygon] as Lucene's `Tessellator.tessellate(XYPolygon, checkSelfIntersections)` does. */
    public fun tessellate(polygon: XYPolygon, checkSelfIntersections: Boolean = false): List<Triangle> =
        tessellate(xyRing(polygon), polygon.holes.map { xyRing(it) }, checkSelfIntersections, { XYEncoding.encode(it.toFloat()) }, { XYEncoding.encode(it.toFloat()) })

    private fun tessellate(outer: Ring, holes: List<Ring>, checkSelfIntersections: Boolean, encodeX: (Double) -> Int, encodeY: (Double) -> Int): List<Triangle> {
        var outerNode = createDoublyLinkedList(outer.xs, outer.ys, outer.clockwise, 0, true, encodeX, encodeY)
            ?: throw IllegalArgumentException("Malformed shape detected in Tessellator!")
        require(!(outerNode === outerNode.next || outerNode === outerNode.n.next)) { "at least three non-collinear points required" }
        if (holes.isNotEmpty()) outerNode = eliminateHoles(outer, holes, outerNode, encodeX, encodeY)
        var threshold = VERTEX_THRESHOLD - outer.xs.size
        var i = 0
        while (threshold >= 0 && i < holes.size) {
            threshold -= holes[i].xs.size
            i++
        }
        val morton = threshold < 0
        if (morton) sortByMorton(outerNode)
        if (checkSelfIntersections) checkIntersection(outerNode, morton)
        val result = earcutLinkedList(outerNode, ArrayList(), State.Init, morton)
        require(result.isNotEmpty()) { "Unable to Tessellate shape. Possible malformed shape detected." }
        return result
    }

    private fun createDoublyLinkedList(
        x: DoubleArray, y: DoubleArray, polyClockwise: Boolean, startIndex: Int, wantClockwise: Boolean,
        encodeX: (Double) -> Int, encodeY: (Double) -> Int,
    ): Node? {
        var last: Node? = null
        var index = startIndex
        if (wantClockwise == polyClockwise) {
            for (i in x.indices) last = insertNode(x, y, index++, i, last, encodeX, encodeY)
        } else {
            for (i in x.indices.reversed()) last = insertNode(x, y, index++, i, last, encodeX, encodeY)
        }
        if (last != null && isVertexEquals(last, last.n)) {
            removeNode(last, true)
            last = last.next
        }
        return filterPoints(last, null)
    }

    private fun eliminateHoles(outerRing: Ring, holes: List<Ring>, outer: Node, encodeX: (Double) -> Int, encodeY: (Double) -> Int): Node {
        val holeList = ArrayList<Node>()
        val holePolys = HashMap<Node, Ring>()
        var nodeIndex = outerRing.xs.size
        for (hole in holes) {
            val list = createDoublyLinkedList(hole.xs, hole.ys, hole.clockwise, nodeIndex, false, encodeX, encodeY)!!
            require(list !== list.next) { "Points are all coplanar in hole" }
            val leftMost = fetchLeftmost(list)
            holeList += leftMost
            holePolys[leftMost] = hole
            nodeIndex += hole.xs.size
        }
        holeList.sortWith { a, b ->
            var diff = a.px - b.px
            if (diff == 0.0) {
                diff = a.py - b.py
                if (diff == 0.0) diff = minOf(a.p.py, a.n.py) - minOf(b.p.py, b.n.py)
            }
            if (diff < 0) -1 else if (diff > 0) 1 else 0
        }
        var outerNode = outer
        for (holeNode in holeList) {
            val h = holePolys.getValue(holeNode)
            val result = eliminateHole(holeNode, outerNode, h.minX, h.maxX, h.minY, h.maxY)
                ?: throw IllegalArgumentException("Illegal hole detected")
            outerNode = filterPoints(result, result.next)!!
        }
        return filterPoints(outerNode, null)!!
    }

    private fun eliminateHole(holeNode: Node, outerNode: Node, minX: Double, maxX: Double, minY: Double, maxY: Double): Node? {
        maybeMergeHoleWithSharedVertices(holeNode, outerNode, minX, maxX, minY, maxY)?.let { return it }
        val bridge = fetchHoleBridge(holeNode, outerNode) ?: return null
        val fromPolygon = isPointInLine(bridge, bridge.n, holeNode) || isPointInLine(bridge, bridge.p, holeNode) ||
            isPointInLine(holeNode, holeNode.n, bridge) || isPointInLine(holeNode, holeNode.p, bridge)
        splitPolygon(bridge, holeNode, fromPolygon)
        return outerNode
    }

    private fun maybeMergeHoleWithSharedVertices(holeNode: Node, outerNode: Node, minX: Double, maxX: Double, minY: Double, maxY: Double): Node? {
        var sharedVertex: Node? = null
        var sharedVertexConnection: Node? = null
        var leftmost: Node? = null
        var next = outerNode
        do {
            if (next.py >= minY && next.py <= maxY && next.px >= minX && next.px <= maxX) {
                val newShared = getSharedVertex(holeNode, next)
                if (newShared != null) {
                    if (isVertexEquals(newShared, holeNode) && leftmost == null) leftmost = next
                    if (sharedVertex == null) {
                        sharedVertex = newShared
                        sharedVertexConnection = next
                    } else if (newShared === sharedVertex) {
                        sharedVertexConnection = getSharedInsideVertex(sharedVertex, sharedVertexConnection!!, next)
                    }
                }
            }
            next = next.n
        } while (next !== outerNode)
        if (leftmost != null && leftmost.idx >= sharedVertexConnection!!.idx) {
            splitPolygon(leftmost, holeNode, true)
            return if (leftmost !== sharedVertexConnection) leftmost else outerNode
        }
        if (sharedVertex != null) {
            splitPolygon(sharedVertexConnection!!, sharedVertex, true)
            return outerNode
        }
        return null
    }

    private fun getSharedVertex(polygon: Node, vertex: Node): Node? {
        var next = polygon
        do {
            if (isVertexEquals(next, vertex)) return next
            next = next.n
        } while (next !== polygon)
        return null
    }

    private fun getSharedInsideVertex(holeVertex: Node, a: Node, b: Node): Node {
        val a1 = area(a.p.px, a.p.py, holeVertex.px, holeVertex.py, holeVertex.n.px, holeVertex.n.py)
        val a2 = area(b.p.px, b.p.py, holeVertex.px, holeVertex.py, holeVertex.n.px, holeVertex.n.py)
        return if ((a1 < 0) != (a2 < 0)) {
            if (a1 < a2) a else b
        } else {
            if (angle(a.p, a, holeVertex.n) < angle(b.p, b, holeVertex.n)) a else b
        }
    }

    private fun angle(a: Node, b: Node, c: Node): Double {
        val ax = a.px - b.px
        val ay = a.py - b.py
        val cx = c.px - b.px
        val cy = c.py - b.py
        return acos((ax * cx + ay * cy) / (sqrt(ax * ax + ay * ay) * sqrt(cx * cx + cy * cy)))
    }

    private fun fetchHoleBridge(holeNode: Node, outerNode: Node): Node? {
        var p = outerNode
        var qx = Double.NEGATIVE_INFINITY
        val hx = holeNode.px
        val hy = holeNode.py
        var connection: Node? = null
        do {
            if (hy <= p.py && hy >= p.n.py && p.n.py != p.py) {
                val x = p.px + (hy - p.py) * (p.n.px - p.px) / (p.n.py - p.py)
                if (x <= hx && x > qx) {
                    qx = x
                    if (x == hx) {
                        if (hy == p.py) return p
                        if (hy == p.n.py) return p.n
                    }
                    connection = if (p.px < p.n.px) p else p.n
                }
            }
            p = p.n
        } while (p !== outerNode)
        if (connection == null) return null
        if (hx == qx) return connection.p
        val stop = connection
        val mx = connection.px
        val my = connection.py
        var tanMin = Double.POSITIVE_INFINITY
        p = connection
        do {
            if (hx >= p.px && p.px >= mx && hx != p.px &&
                pointInEar(p.px, p.py, if (hy < my) hx else qx, hy, mx, my, if (hy < my) qx else hx, hy)
            ) {
                val tan = abs(hy - p.py) / (hx - p.px)
                if ((tan < tanMin || (tan == tanMin && p.px > connection!!.px)) && isLocallyInside(p, holeNode)) {
                    connection = p
                    tanMin = tan
                }
            }
            p = p.n
        } while (p !== stop)
        return connection
    }

    private fun fetchLeftmost(start: Node): Node {
        var node = start
        var leftMost = start
        do {
            if (node.px < leftMost.px || (node.px == leftMost.px && node.py < leftMost.py)) leftMost = node
            node = node.n
        } while (node !== start)
        return leftMost
    }

    private fun earcutLinkedList(start: Node?, tessellation: MutableList<Triangle>, initialState: State, morton: Boolean): MutableList<Triangle> {
        var currEar = start
        var state = initialState
        earcut@ while (true) {
            if (currEar == null || currEar.previous === currEar.next) return tessellation
            var stop: Node = currEar
            do {
                val prevNode = currEar!!.p
                val nextNode = currEar.n
                val isReflex = area(prevNode.px, prevNode.py, currEar.px, currEar.py, nextNode.px, nextNode.py) >= 0
                if (!isReflex && isEar(currEar, morton)) {
                    val ab = prevNode.isNextEdgeFromPolygon
                    val bc = currEar.isNextEdgeFromPolygon
                    val ca = isEdgeFromPolygon(prevNode, nextNode, morton)
                    tessellation += triangle(prevNode, ab, currEar, bc, nextNode, ca)
                    removeNode(currEar, ca)
                    currEar = nextNode.n
                    stop = nextNode.n
                    continue
                }
                currEar = nextNode
                if (currEar === stop) {
                    when (state) {
                        State.Init -> {
                            currEar = filterPoints(currEar, null)
                            state = State.Cure
                            continue@earcut
                        }
                        State.Cure -> {
                            currEar = cureLocalIntersections(currEar, tessellation, morton)
                            state = State.Split
                            continue@earcut
                        }
                        State.Split -> {
                            require(splitEarcut(currEar, tessellation, morton)) { "Unable to Tessellate shape. Possible malformed shape detected." }
                        }
                    }
                    break
                }
            } while (currEar!!.previous !== currEar.next)
            break
        }
        return tessellation
    }

    private fun triangle(a: Node, ab: Boolean, b: Node, bc: Boolean, c: Node, ca: Boolean) = Triangle(a.x, a.y, ab, b.x, b.y, bc, c.x, c.y, ca)

    private fun isEar(ear: Node, morton: Boolean): Boolean {
        if (morton) return mortonIsEar(ear)
        var node = ear.n.n
        while (node !== ear.previous) {
            if (pointInEar(node.px, node.py, ear.p.px, ear.p.py, ear.px, ear.py, ear.n.px, ear.n.py) &&
                area(node.p.px, node.p.py, node.px, node.py, node.n.px, node.n.py) >= 0
            ) return false
            node = node.n
        }
        return true
    }

    private fun zBounds(xs: IntArray, ys: IntArray): LongArray {
        val minZ = interleave(xs.min() xor Int.MIN_VALUE, ys.min() xor Int.MIN_VALUE)
        val maxZ = interleave(xs.max() xor Int.MIN_VALUE, ys.max() xor Int.MIN_VALUE)
        return longArrayOf(minZ, maxZ)
    }

    private fun mortonIsEar(ear: Node): Boolean {
        val (minZ, maxZ) = zBounds(intArrayOf(ear.p.x, ear.x, ear.n.x), intArrayOf(ear.p.y, ear.y, ear.n.y)).let { it[0] to it[1] }
        fun blocks(c: Node): Boolean = c.idx != ear.p.idx && c.idx != ear.n.idx &&
            pointInEar(c.px, c.py, ear.p.px, ear.p.py, ear.px, ear.py, ear.n.px, ear.n.py) &&
            area(c.p.px, c.p.py, c.px, c.py, c.n.px, c.n.py) >= 0
        var p = ear.previousZ
        var n = ear.nextZ
        while (p != null && ucmp(p.morton, minZ) >= 0 && n != null && ucmp(n.morton, maxZ) <= 0) {
            if (blocks(p)) return false
            p = p.previousZ
            if (blocks(n)) return false
            n = n.nextZ
        }
        while (p != null && ucmp(p.morton, minZ) >= 0) {
            if (blocks(p)) return false
            p = p.previousZ
        }
        while (n != null && ucmp(n.morton, maxZ) <= 0) {
            if (blocks(n)) return false
            n = n.nextZ
        }
        return true
    }

    private fun cureLocalIntersections(start: Node, tessellation: MutableList<Triangle>, morton: Boolean): Node {
        var startNode = start
        var node = startNode
        do {
            val nextNode = node.n
            val a = node.p
            val b = nextNode.n
            if (!isVertexEquals(a, b) && linesIntersect(a.px, a.py, node.px, node.py, nextNode.px, nextNode.py, b.px, b.py) &&
                isLocallyInside(a, b) && isLocallyInside(b, a) && !isIntersectingPolygon(a, a.px, a.py, b.px, b.py)
            ) {
                val ab = if (a.next === node) a.isNextEdgeFromPolygon else isEdgeFromPolygon(a, node, morton)
                val bc = if (node.next === b) node.isNextEdgeFromPolygon else isEdgeFromPolygon(node, b, morton)
                val ca = if (b.next === a) b.isNextEdgeFromPolygon else isEdgeFromPolygon(a, b, morton)
                tessellation += triangle(a, ab, node, bc, b, ca)
                tessellation += triangle(a, ab, node, bc, b, ca)
                removeNode(node, ca)
                removeNode(node.n, ca)
                startNode = b
                node = b
            }
            node = node.n
        } while (node !== startNode)
        return node
    }

    private fun splitEarcut(start: Node, tessellation: MutableList<Triangle>, morton: Boolean): Boolean {
        var searchNode = start
        do {
            val nextNode = searchNode.n
            var diagonal = nextNode.n
            while (diagonal !== searchNode.previous) {
                if (searchNode.idx != diagonal.idx && isValidDiagonal(searchNode, diagonal)) {
                    var splitNode = splitPolygon(searchNode, diagonal, isEdgeFromPolygon(searchNode, diagonal, morton))
                    searchNode = filterPoints(searchNode, searchNode.next)!!
                    splitNode = filterPoints(splitNode, splitNode.next)!!
                    if (morton) {
                        sortByMortonWithReset(searchNode)
                        sortByMortonWithReset(splitNode)
                    }
                    earcutLinkedList(searchNode, tessellation, State.Init, morton)
                    earcutLinkedList(splitNode, tessellation, State.Init, morton)
                    return true
                }
                diagonal = diagonal.n
            }
            searchNode = searchNode.n
        } while (searchNode !== start)
        return signedArea(start, start) == 0.0
    }

    private fun checkIntersection(a: Node, morton: Boolean) {
        var next = a.n
        do {
            var innerNext = next.n
            if (morton) {
                mortonCheckIntersection(next, innerNext)
            } else {
                do {
                    checkIntersectionPoint(next, innerNext)
                    innerNext = innerNext.n
                } while (innerNext !== next.previous)
            }
            next = next.n
        } while (next !== a.previous)
    }

    private fun mortonCheckIntersection(a: Node, b: Node) {
        val z = zBounds(intArrayOf(a.x, a.n.x), intArrayOf(a.y, a.n.y))
        var p = b.previousZ
        var n = b.nextZ
        while (p != null && ucmp(p.morton, z[0]) >= 0 && n != null && ucmp(n.morton, z[1]) <= 0) {
            checkIntersectionPoint(p, a)
            p = p.previousZ
            checkIntersectionPoint(n, a)
            n = n.nextZ
        }
        while (p != null && ucmp(p.morton, z[0]) >= 0) {
            checkIntersectionPoint(p, a)
            p = p.previousZ
        }
        while (n != null && ucmp(n.morton, z[1]) <= 0) {
            checkIntersectionPoint(n, a)
            n = n.nextZ
        }
    }

    private fun checkIntersectionPoint(a: Node, b: Node) {
        if (a === b) return
        if (maxOf(a.py, a.n.py) <= minOf(b.py, b.n.py) || minOf(a.py, a.n.py) >= maxOf(b.py, b.n.py) ||
            maxOf(a.px, a.n.px) <= minOf(b.px, b.n.px) || minOf(a.px, a.n.px) >= maxOf(b.px, b.n.px)
        ) return
        require(!Geo2D.lineCrossesLine(a.px, a.py, a.n.px, a.n.py, b.px, b.py, b.n.px, b.n.py)) { "Polygon self-intersection" }
        require(!(a.isNextEdgeFromPolygon && b.isNextEdgeFromPolygon && lineOverlapLine(a.px, a.py, a.n.px, a.n.py, b.px, b.py, b.n.px, b.n.py))) {
            "Polygon ring self-intersection at lat=${a.py} lon=${a.px}"
        }
    }

    /** Lucene's `GeoUtils.lineOverlapLine`: collinear segments sharing more than a point. */
    private fun lineOverlapLine(a1x: Double, a1y: Double, b1x: Double, b1y: Double, a2x: Double, a2y: Double, b2x: Double, b2y: Double): Boolean {
        if (Geo2D.orient(a2x, a2y, b2x, b2y, a1x, a1y) != 0 || Geo2D.orient(a2x, a2y, b2x, b2y, b1x, b1y) != 0) return false
        val minX1 = minOf(a1x, b1x)
        val maxX1 = maxOf(a1x, b1x)
        val minY1 = minOf(a1y, b1y)
        val maxY1 = maxOf(a1y, b1y)
        val minX2 = minOf(a2x, b2x)
        val maxX2 = maxOf(a2x, b2x)
        val minY2 = minOf(a2y, b2y)
        val maxY2 = maxOf(a2y, b2y)
        return !(maxX1 <= minX2 || minX1 >= maxX2 || maxY1 <= minY2 || minY1 >= maxY2) ||
            (minX1 == maxX1 && minX2 == maxX2 && minX1 == minX2 && !(maxY1 <= minY2 || minY1 >= maxY2)) ||
            (minY1 == maxY1 && minY2 == maxY2 && minY1 == minY2 && !(maxX1 <= minX2 || minX1 >= maxX2))
    }

    private fun isEdgeFromPolygon(a: Node, b: Node, morton: Boolean): Boolean {
        if (morton) return isMortonEdgeFromPolygon(a, b)
        var next = a
        do {
            if (isPointInLine(next, next.n, a) && isPointInLine(next, next.n, b)) return next.isNextEdgeFromPolygon
            if (isPointInLine(next, next.p, a) && isPointInLine(next, next.p, b)) return next.p.isNextEdgeFromPolygon
            next = next.n
        } while (next !== a)
        return false
    }

    private fun isMortonEdgeFromPolygon(a: Node, b: Node): Boolean {
        val z = zBounds(intArrayOf(a.x, b.x), intArrayOf(a.y, b.y))
        fun check(c: Node): Boolean? {
            if (isPointInLine(c, c.n, a) && isPointInLine(c, c.n, b)) return c.isNextEdgeFromPolygon
            if (isPointInLine(c, c.p, a) && isPointInLine(c, c.p, b)) return c.p.isNextEdgeFromPolygon
            return null
        }
        var p = a.previousZ
        var n = a.nextZ
        while (p != null && ucmp(p.morton, z[0]) >= 0 && n != null && ucmp(n.morton, z[1]) <= 0) {
            check(p)?.let { return it }
            p = p.previousZ
            check(n)?.let { return it }
            n = n.nextZ
        }
        while (p != null && ucmp(p.morton, z[0]) >= 0) {
            check(p)?.let { return it }
            p = p.previousZ
        }
        while (n != null && ucmp(n.morton, z[1]) <= 0) {
            check(n)?.let { return it }
            n = n.nextZ
        }
        return false
    }

    private fun isPointInLine(a: Node, b: Node, point: Node): Boolean = isPointInLine(a, b, point.px, point.py)

    private fun isPointInLine(a: Node, b: Node, lon: Double, lat: Double): Boolean {
        val dxc = lon - a.px
        val dyc = lat - a.py
        val dxl = b.px - a.px
        val dyl = b.py - a.py
        if (dxc * dyl - dyc * dxl == 0.0) {
            return if (abs(dxl) >= abs(dyl)) {
                if (dxl > 0) a.px <= lon && lon <= b.px else b.px <= lon && lon <= a.px
            } else {
                if (dyl > 0) a.py <= lat && lat <= b.py else b.py <= lat && lat <= a.py
            }
        }
        return false
    }

    private fun splitPolygon(a: Node, b: Node, edgeFromPolygon: Boolean): Node {
        val a2 = a.copy()
        val b2 = b.copy()
        val an = a.n
        val bp = b.p
        a.next = b
        a.isNextEdgeFromPolygon = edgeFromPolygon
        a.nextZ = b
        b.previous = a
        b.previousZ = a
        a2.next = an
        a2.nextZ = an
        an.previous = a2
        an.previousZ = a2
        b2.next = a2
        b2.isNextEdgeFromPolygon = edgeFromPolygon
        b2.nextZ = a2
        a2.previous = b2
        a2.previousZ = b2
        bp.next = b2
        bp.nextZ = b2
        return b2
    }

    private fun isValidDiagonal(a: Node, b: Node): Boolean {
        if (a.n.idx == b.idx || a.p.idx == b.idx || !isLocallyInside(a.p, b) || !isLocallyInside(b.n, a) ||
            !isCWPolygon(a, b) || !isCWPolygon(b, a)
        ) return false
        if (isVertexEquals(a, b)) return true
        return isLocallyInside(a, b) && isLocallyInside(b, a) && middleInsert(a, a.px, a.py, b.px, b.py) &&
            area(a.p.px, a.p.py, a.px, a.py, b.px, b.py) != 0.0 &&
            area(a.px, a.py, b.px, b.py, b.n.px, b.n.py) != 0.0 &&
            area(a.n.px, a.n.py, a.px, a.py, b.px, b.py) != 0.0 &&
            area(a.px, a.py, b.px, b.py, b.p.px, b.p.py) != 0.0 &&
            !isIntersectingPolygon(a, a.px, a.py, b.px, b.py)
    }

    private fun isCWPolygon(start: Node, end: Node): Boolean = signedArea(start, end) < 0

    private fun signedArea(start: Node, end: Node): Double {
        var next = start
        var windingSum = 0.0
        do {
            windingSum += area(next.px, next.py, next.n.px, next.n.py, end.px, end.py)
            next = next.n
        } while (next.next !== end)
        return windingSum
    }

    private fun isLocallyInside(a: Node, b: Node): Boolean {
        val ar = area(a.p.px, a.p.py, a.px, a.py, a.n.px, a.n.py)
        return when {
            ar == 0.0 -> false
            ar < 0 -> area(a.px, a.py, b.px, b.py, a.n.px, a.n.py) >= 0 && area(a.px, a.py, a.p.px, a.p.py, b.px, b.py) >= 0
            else -> area(a.px, a.py, b.px, b.py, a.p.px, a.p.py) <= 0 || area(a.px, a.py, a.n.px, a.n.py, b.px, b.py) <= 0
        }
    }

    private fun middleInsert(start: Node, x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
        var node = start
        var inside = false
        val lDx = (x0 + x1) / 2.0f
        val lDy = (y0 + y1) / 2.0f
        do {
            val nextNode = node.n
            if ((node.py > lDy) != (nextNode.py > lDy) &&
                lDx < (nextNode.px - node.px) * (lDy - node.py) / (nextNode.py - node.py) + node.px
            ) inside = !inside
            node = node.n
        } while (node !== start)
        return inside
    }

    private fun isIntersectingPolygon(start: Node, x0: Double, y0: Double, x1: Double, y1: Double): Boolean {
        var node = start
        do {
            val nextNode = node.n
            if (!isVertexEquals(node, x0, y0) && !isVertexEquals(node, x1, y1)) {
                if (linesIntersect(node.px, node.py, nextNode.px, nextNode.py, x0, y0, x1, y1)) return true
            }
            node = nextNode
        } while (node !== start)
        return false
    }

    private fun linesIntersect(aX0: Double, aY0: Double, aX1: Double, aY1: Double, bX0: Double, bY0: Double, bX1: Double, bY1: Double): Boolean =
        (area(aX0, aY0, aX1, aY1, bX0, bY0) > 0) != (area(aX0, aY0, aX1, aY1, bX1, bY1) > 0) &&
            (area(bX0, bY0, bX1, bY1, aX0, aY0) > 0) != (area(bX0, bY0, bX1, bY1, aX1, aY1) > 0)

    private fun sortByMortonWithReset(start: Node) {
        var next = start
        do {
            next.previousZ = next.previous
            next.nextZ = next.next
            next = next.n
        } while (next !== start)
        sortByMorton(start)
    }

    private fun sortByMorton(start: Node) {
        start.previousZ!!.nextZ = null
        start.previousZ = null
        tathamSort(start)
    }

    private fun tathamSort(start: Node) {
        var list: Node? = start
        var inSize = 1
        var numMerges: Int
        do {
            var p = list
            list = null
            var tail: Node? = null
            numMerges = 0
            while (p != null) {
                numMerges++
                var q: Node? = p
                var pSize = 0
                for (i in 0 until inSize) {
                    if (q == null) break
                    pSize++
                    q = q.nextZ
                }
                var qSize = inSize
                while (pSize > 0 || (qSize > 0 && q != null)) {
                    val e: Node
                    if (pSize != 0 && (qSize == 0 || q == null || ucmp(p!!.morton, q.morton) <= 0)) {
                        e = p!!
                        p = p.nextZ
                        pSize--
                    } else {
                        e = q!!
                        q = q.nextZ
                        qSize--
                    }
                    if (tail != null) tail.nextZ = e else list = e
                    e.previousZ = tail
                    tail = e
                }
                p = q
            }
            tail!!.nextZ = null
            inSize *= 2
        } while (numMerges > 1)
    }

    private fun filterPoints(start: Node?, endIn: Node?): Node? {
        if (start == null) return null
        var end = endIn ?: start
        var node: Node = start
        var continueIteration: Boolean
        do {
            continueIteration = false
            val nextNode = node.n
            val prevNode = node.p
            if (isVertexEquals(node, nextNode) || isVertexEquals(prevNode, nextNode) ||
                ((prevNode.isNextEdgeFromPolygon == node.isNextEdgeFromPolygon || isPointInLine(prevNode, node, nextNode.px, nextNode.py)) &&
                    area(prevNode.px, prevNode.py, node.px, node.py, nextNode.px, nextNode.py) == 0.0)
            ) {
                removeNode(node, prevNode.isNextEdgeFromPolygon)
                node = prevNode
                end = prevNode
                if (node === nextNode) break
                continueIteration = true
            } else {
                node = nextNode
            }
        } while (continueIteration || node !== end)
        return end
    }

    private fun insertNode(x: DoubleArray, y: DoubleArray, index: Int, vertexIndex: Int, lastNode: Node?, encodeX: (Double) -> Int, encodeY: (Double) -> Int): Node {
        val ex = encodeX(x[vertexIndex])
        val ey = encodeY(y[vertexIndex])
        val node = Node(index, vertexIndex, x, y, ex, ey, interleave(ex xor Int.MIN_VALUE, ey xor Int.MIN_VALUE))
        if (lastNode == null) {
            node.previous = node
            node.previousZ = node
            node.next = node
            node.nextZ = node
        } else {
            node.next = lastNode.next
            node.nextZ = lastNode.next
            node.previous = lastNode
            node.previousZ = lastNode
            lastNode.n.previous = node
            lastNode.nextZ!!.previousZ = node
            lastNode.next = node
            lastNode.nextZ = node
        }
        return node
    }

    private fun removeNode(node: Node, edgeFromPolygon: Boolean) {
        node.n.previous = node.previous
        node.p.next = node.next
        node.p.isNextEdgeFromPolygon = edgeFromPolygon
        node.previousZ?.nextZ = node.nextZ
        node.nextZ?.previousZ = node.previousZ
    }

    private fun isVertexEquals(a: Node, b: Node): Boolean = isVertexEquals(a, b.px, b.py)

    private fun isVertexEquals(a: Node, x: Double, y: Double): Boolean = a.px == x && a.py == y

    private fun area(aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Double = (bY - aY) * (cX - bX) - (bX - aX) * (cY - bY)

    private fun pointInEar(x: Double, y: Double, ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Boolean =
        (cx - x) * (ay - y) - (ax - x) * (cy - y) >= 0 && (ax - x) * (by - y) - (bx - x) * (ay - y) >= 0 && (bx - x) * (cy - y) - (cx - x) * (by - y) >= 0
}

/**
 * Lucene's `LatLonShape` field encoding: each point, line segment or tessellated polygon triangle becomes a
 * 7-dimension, 4-byte point (`ShapeField.encodeTriangle`), indexed over its first 4 dimensions.
 */
public object LatLonShapeEncoding {
    /** Packed triangle values for a point, as `LatLonShape.createIndexableFields(field, lat, lon)`. */
    public fun point(lat: Double, lon: Double): List<ByteArray> {
        val x = GeoEncoding.encodeLongitude(lon)
        val y = GeoEncoding.encodeLatitude(lat)
        return listOf(encode(y, x, true, y, x, true, y, x, true))
    }

    /** Packed triangle values for a line, one flat triangle per segment, as `LatLonShape.createIndexableFields(field, line)`. */
    public fun line(lats: DoubleArray, lons: DoubleArray): List<ByteArray> {
        require(lats.size == lons.size && lats.size >= 2) { "a line needs at least two points" }
        return (0 until lats.size - 1).map { i ->
            val ax = GeoEncoding.encodeLongitude(lons[i])
            val ay = GeoEncoding.encodeLatitude(lats[i])
            val bx = GeoEncoding.encodeLongitude(lons[i + 1])
            val by = GeoEncoding.encodeLatitude(lats[i + 1])
            encode(ay, ax, true, by, bx, true, ay, ax, true)
        }
    }

    /** Packed triangle values for a polygon, from [Tessellator], as `LatLonShape.createIndexableFields(field, polygon)`. */
    public fun polygon(polygon: Polygon, checkSelfIntersections: Boolean = false): List<ByteArray> =
        Tessellator.tessellate(polygon, checkSelfIntersections).map { encode(it.aY, it.aX, it.ab, it.bY, it.bX, it.bc, it.cY, it.cX, it.ca) }

    private fun putInt(bytes: ByteArray, dim: Int, v: Int) {
        val u = v xor Int.MIN_VALUE
        for (b in 0 until 4) bytes[dim * 4 + b] = (u ushr (24 - 8 * b)).toByte()
    }

    /** Lucene's `ShapeField.encodeTriangle`. */
    internal fun encode(aY0: Int, aX0: Int, ab0: Boolean, bY0: Int, bX0: Int, bc0: Boolean, cY0: Int, cX0: Int, ca0: Boolean): ByteArray {
        var aY = aY0; var aX = aX0; var ab = ab0; var bY = bY0; var bX = bX0; var bc = bc0; var cY = cY0; var cX = cX0; var ca = ca0
        fun rotateLeft() { // a <- b, b <- c, c <- a
            val tX = aX; val tY = aY; val tB = ab
            aX = bX; aY = bY; ab = bc; bX = cX; bY = cY; bc = ca; cX = tX; cY = tY; ca = tB
        }
        fun rotateRight() { // a <- c, c <- b, b <- a
            val tX = aX; val tY = aY; val tB = ab
            aX = cX; aY = cY; ab = ca; cX = bX; cY = bY; ca = bc; bX = tX; bY = tY; bc = tB
        }
        if (bX < aX || cX < aX) {
            if (bX < cX) rotateLeft() else rotateRight()
        } else if (aX == bX && aX == cX) {
            if (bY < aY || cY < aY) {
                if (bY < cY) rotateLeft() else rotateRight()
            }
        }
        if (Geo2D.orient(aX.toDouble(), aY.toDouble(), bX.toDouble(), bY.toDouble(), cX.toDouble(), cY.toDouble()) == -1) {
            val tX = bX; val tY = bY; val tB = ab
            ab = bc; bX = cX; bY = cY; cX = tX; cY = tY; ca = tB
        }
        val minX = aX
        val minY = minOf(aY, minOf(bY, cY))
        val maxX = maxOf(aX, maxOf(bX, cX))
        val maxY = maxOf(aY, maxOf(bY, cY))
        var bits: Int
        val x: Int
        val y: Int
        if (minY == aY) {
            if (maxY == bY && maxX == bX) { y = cY; x = cX; bits = 0 }
            else if (maxY == cY && maxX == cX) { y = bY; x = bX; bits = 1 }
            else { y = bY; x = cX; bits = 7 }
        } else if (maxY == aY) {
            if (minY == bY && maxX == bX) { y = cY; x = cX; bits = 3 }
            else if (minY == cY && maxX == cX) { y = bY; x = bX; bits = 2 }
            else { y = cY; x = bX; bits = 6 }
        } else if (maxX == bX && minY == bY) { y = aY; x = cX; bits = 5 }
        else if (maxX == cX && maxY == cY) { y = aY; x = bX; bits = 4 }
        else throw IllegalArgumentException("Could not encode the provided triangle")
        if (ab) bits = bits or (1 shl 3)
        if (bc) bits = bits or (1 shl 4)
        if (ca) bits = bits or (1 shl 5)
        val out = ByteArray(28)
        putInt(out, 0, minY)
        putInt(out, 1, minX)
        putInt(out, 2, maxY)
        putInt(out, 3, maxX)
        putInt(out, 4, y)
        putInt(out, 5, x)
        putInt(out, 6, bits)
        return out
    }
}

/** Lucene's `XYShape` field encoding: cartesian points, lines and tessellated polygons as `ShapeField` triangles. */
public object XYShapeEncoding {
    /** Packed triangle values for a point, as `XYShape.createIndexableFields(field, x, y)`. */
    public fun point(x: Float, y: Float): List<ByteArray> {
        val ex = XYEncoding.encode(x)
        val ey = XYEncoding.encode(y)
        return listOf(LatLonShapeEncoding.encode(ey, ex, true, ey, ex, true, ey, ex, true))
    }

    /** Packed triangle values for a line, one flat triangle per segment, as `XYShape.createIndexableFields(field, line)`. */
    public fun line(x: FloatArray, y: FloatArray): List<ByteArray> {
        require(x.size == y.size && x.size >= 2) { "a line needs at least two points" }
        return (0 until x.size - 1).map { i ->
            val ax = XYEncoding.encode(x[i])
            val ay = XYEncoding.encode(y[i])
            val bx = XYEncoding.encode(x[i + 1])
            val by = XYEncoding.encode(y[i + 1])
            LatLonShapeEncoding.encode(ay, ax, true, by, bx, true, ay, ax, true)
        }
    }

    /** Packed triangle values for a cartesian polygon, from [Tessellator], as `XYShape.createIndexableFields(field, polygon)`. */
    public fun polygon(polygon: XYPolygon, checkSelfIntersections: Boolean = false): List<ByteArray> =
        Tessellator.tessellate(polygon, checkSelfIntersections).map { LatLonShapeEncoding.encode(it.aY, it.aX, it.ab, it.bY, it.bX, it.bc, it.cY, it.cX, it.ca) }
}

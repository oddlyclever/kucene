/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.IntroSelector
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Highest geometric dimension stored in a [ShapeDocValues] binary representation, matching
 * Apache Lucene's `ShapeField.DecodedTriangle.TYPE` (ordinal wire values `0`, `1`, `2`).
 */
public enum class ShapeComponentType {
    /** Zero-dimensional point components only (`ordinal = 0`). */
    POINT,

    /** Line segment components without higher-dimensional triangles (`ordinal = 1`). */
    LINE,

    /** Two-dimensional triangle components (`ordinal = 2`). */
    TRIANGLE,
}

/**
 * Binary doc-values representation of a tessellated 2D shape ([LatLonShapeDocValues] or
 * [XYShapeDocValues]), matching Apache Lucene's `org.apache.lucene.document.ShapeDocValues`.
 *
 * Encodes the component bounding box, centroid, highest component dimension, and a DFS-serialized
 * balanced BVH tree of quantized points, line segments, and triangles using variable-length
 * delta encoding (`VERSION = 0`).
 */
public sealed class ShapeDocValues {
    internal interface Encoder {
        fun encodeX(x: Double): Int
        fun encodeY(y: Double): Int
        fun decodeX(encoded: Int): Double
        fun decodeY(encoded: Int): Double
    }

    private val rawData: ByteArray

    /** Format version byte decoded from the binary header ([VERSION]). */
    public val version: Byte

    private val termCount: Int

    /** Minimum quantized X coordinate of the shape bounding box. */
    public val encodedMinX: Int

    /** Maximum quantized X coordinate of the shape bounding box. */
    public val encodedMaxX: Int

    /** Minimum quantized Y coordinate of the shape bounding box. */
    public val encodedMinY: Int

    /** Maximum quantized Y coordinate of the shape bounding box. */
    public val encodedMaxY: Int

    /** Quantized X coordinate of the shape centroid. */
    public val encodedCentroidX: Int

    /** Quantized Y coordinate of the shape centroid. */
    public val encodedCentroidY: Int

    /** Highest geometric dimension across components in this shape. */
    public val highestDimension: ShapeComponentType

    protected constructor(binaryValue: ByteArray) {
        require(binaryValue.isNotEmpty()) { "binaryValue must not be empty" }
        rawData = binaryValue.copyOf()
        val header = parseHeader(rawData)
        version = header.version
        termCount = header.numberOfTerms
        encodedMinX = header.minX
        encodedMaxX = header.maxX
        encodedMinY = header.minY
        encodedMaxY = header.maxY
        encodedCentroidX = header.centroidX
        encodedCentroidY = header.centroidY
        highestDimension = header.highestDimension
    }

    internal abstract fun encoder(): Encoder

    /** Returns a copy of the serialized binary doc-value bytes. */
    public fun binaryValue(): ByteArray = rawData.copyOf()

    /** Returns the number of indexed components (points, line segments, or triangles) stored. */
    public fun numberOfTerms(): Int = termCount

    /** Computes the spatial relation between this serialized shape and [component]. */
    internal fun relate(component: Component2D): ShapeDocValuesRelation {
        val enc = encoder()
        val input = ByteArrayDataInput(rawData)
        input.readByte() // version
        input.readVInt() // numberOfTerms
        val tMinX = readIntSigned(input)
        val tMaxX = readIntSigned(input)
        val tMinY = readIntSigned(input)
        val tMaxY = readIntSigned(input)

        val bboxRel = component.relate(
            enc.decodeX(tMinX),
            enc.decodeX(tMaxX),
            enc.decodeY(tMinY),
            enc.decodeY(tMaxY),
        )
        if (bboxRel != ShapeDocValuesRelation.CELL_CROSSES_QUERY) {
            return bboxRel
        }

        // Skip centroid & highestDimension
        input.readVLong()
        input.readVLong()
        input.readVInt()

        val headerBits = input.readVInt()
        val rootAX = (tMaxX.toLong() - input.readVLong()).toInt()
        if (relateComponent(input, enc, readType(headerBits), tMaxX, tMaxY, enc.decodeX(rootAX), component) ==
            ShapeDocValuesRelation.CELL_CROSSES_QUERY
        ) {
            return ShapeDocValuesRelation.CELL_CROSSES_QUERY
        }

        var result = ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        if (readHasLeftSubtree(headerBits)) {
            result = relateSubtree(input, enc, component, splitX = false, pMaxX = tMaxX, pMaxY = tMaxY, nodeSize = input.readVInt())
            if (result == ShapeDocValuesRelation.CELL_CROSSES_QUERY) {
                return ShapeDocValuesRelation.CELL_CROSSES_QUERY
            }
        }
        if (readHasRightSubtree(headerBits)) {
            if (component.maxX >= enc.decodeX(tMinX)) {
                result = relateSubtree(input, enc, component, splitX = false, pMaxX = tMaxX, pMaxY = tMaxY, nodeSize = input.readVInt())
                if (result == ShapeDocValuesRelation.CELL_CROSSES_QUERY) {
                    return ShapeDocValuesRelation.CELL_CROSSES_QUERY
                }
            }
        }
        return result
    }

    private fun relateSubtree(
        input: ByteArrayDataInput,
        enc: Encoder,
        query: Component2D,
        splitX: Boolean,
        pMaxX: Int,
        pMaxY: Int,
        nodeSize: Int,
    ): ShapeDocValuesRelation {
        val prePos = input.position
        val tMinX = (pMaxX.toLong() - input.readVLong()).toInt()
        val tMinY = (pMaxY.toLong() - input.readVLong()).toInt()
        val tMaxX = (pMaxX.toLong() - input.readVLong()).toInt()
        val tMaxY = (pMaxY.toLong() - input.readVLong()).toInt()
        val headerBits = input.readVInt()
        val remaining = nodeSize - (input.position - prePos)

        if (query.minX > enc.decodeX(tMaxX) || query.minY > enc.decodeY(tMaxY)) {
            input.skipBytes(remaining.toLong())
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }

        val ax = (pMaxX.toLong() - input.readVLong()).toInt()
        if (relateComponent(input, enc, readType(headerBits), pMaxX, pMaxY, enc.decodeX(ax), query) ==
            ShapeDocValuesRelation.CELL_CROSSES_QUERY
        ) {
            return ShapeDocValuesRelation.CELL_CROSSES_QUERY
        }

        if (readHasLeftSubtree(headerBits)) {
            if (relateSubtree(input, enc, query, !splitX, tMaxX, tMaxY, input.readVInt()) ==
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            ) {
                return ShapeDocValuesRelation.CELL_CROSSES_QUERY
            }
        }

        if (readHasRightSubtree(headerBits)) {
            val size = input.readVInt()
            if ((!splitX && query.maxY >= enc.decodeY(tMinY)) ||
                (splitX && query.maxX >= enc.decodeX(tMinX))
            ) {
                if (relateSubtree(input, enc, query, !splitX, tMaxX, tMaxY, size) ==
                    ShapeDocValuesRelation.CELL_CROSSES_QUERY
                ) {
                    return ShapeDocValuesRelation.CELL_CROSSES_QUERY
                }
            } else {
                input.skipBytes(size.toLong())
            }
        }

        return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
    }

    private fun relateComponent(
        input: ByteArrayDataInput,
        enc: Encoder,
        type: ShapeComponentType,
        pMaxX: Int,
        pMaxY: Int,
        ax: Double,
        query: Component2D,
    ): ShapeDocValuesRelation = when (type) {
        ShapeComponentType.POINT -> {
            val ay = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            if (query.contains(ax, ay)) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            } else {
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
            }
        }
        ShapeComponentType.LINE -> {
            val ay = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            val bx = enc.decodeX((pMaxX.toLong() - input.readVLong()).toInt())
            val by = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            if (query.intersectsLine(
                    minOf(ax, bx),
                    maxOf(ax, bx),
                    minOf(ay, by),
                    maxOf(ay, by),
                    ax,
                    ay,
                    bx,
                    by,
                )
            ) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            } else {
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
            }
        }
        ShapeComponentType.TRIANGLE -> {
            val ay = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            val bx = enc.decodeX((pMaxX.toLong() - input.readVLong()).toInt())
            val by = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            val cx = enc.decodeX((pMaxX.toLong() - input.readVLong()).toInt())
            val cy = enc.decodeY((pMaxY.toLong() - input.readVLong()).toInt())
            if (query.intersectsTriangle(
                    minOf(ax, minOf(bx, cx)),
                    maxOf(ax, maxOf(bx, cx)),
                    minOf(ay, minOf(by, cy)),
                    maxOf(ay, maxOf(by, cy)),
                    ax,
                    ay,
                    bx,
                    by,
                    cx,
                    cy,
                )
            ) {
                ShapeDocValuesRelation.CELL_CROSSES_QUERY
            } else {
                ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        other != null && this::class == other::class && rawData.contentEquals((other as ShapeDocValues).rawData)

    override fun hashCode(): Int = rawData.contentHashCode()

    private class ParsedHeader(
        val version: Byte,
        val numberOfTerms: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val centroidX: Int,
        val centroidY: Int,
        val highestDimension: ShapeComponentType,
    )

    private class TreeNode(
        val triangle: DecodedTriangle,
        encoder: Encoder,
    ) {
        var minX: Int = minOf(triangle.aX, minOf(triangle.bX, triangle.cX))
        var maxX: Int = maxOf(triangle.aX, maxOf(triangle.bX, triangle.cX))
        var minY: Int = minOf(triangle.aY, minOf(triangle.bY, triangle.cY))
        var maxY: Int = maxOf(triangle.aY, maxOf(triangle.bY, triangle.cY))

        var midX: Double = 0.0
        var midY: Double = 0.0
        val signedArea: Double
        val length: Double
        var highestType: ShapeComponentType = toShapeComponentType(triangle.type)

        var left: TreeNode? = null
        var right: TreeNode? = null
        var parent: TreeNode? = null
        var byteSize: Int = 1

        init {
            val ax = encoder.decodeX(triangle.aX)
            val ay = encoder.decodeY(triangle.aY)
            when (triangle.type) {
                DecodedTriangle.Type.Point -> {
                    midX = ax
                    midY = ay
                    signedArea = 0.0
                    length = 0.0
                }
                DecodedTriangle.Type.Line -> {
                    val bx = encoder.decodeX(triangle.bX)
                    val by = encoder.decodeY(triangle.bY)
                    length = hypot(ax - bx, ay - by)
                    midX = (0.5 * (ax + bx)) * length
                    midY = (0.5 * (ay + by)) * length
                    signedArea = 0.0
                }
                DecodedTriangle.Type.Triangle -> {
                    val bx = encoder.decodeX(triangle.bX)
                    val by = encoder.decodeY(triangle.bY)
                    val cx = encoder.decodeX(triangle.cX)
                    val cy = encoder.decodeY(triangle.cY)
                    signedArea = abs(0.5 * ((bx - ax) * (cy - ay) - (cx - ax) * (by - ay)))
                    midX = ((ax + bx + cx) / 3.0) * signedArea
                    midY = ((ay + by + cy) / 3.0) * signedArea
                    length = 0.0
                }
            }
        }
    }

    public companion object {
        /** Binary doc-value format version byte (`0`), matching Lucene's `ShapeDocValues.VERSION`. */
        public const val VERSION: Byte = 0

        private fun readIntSigned(input: ByteArrayDataInput): Int =
            (input.readVLong() + Int.MIN_VALUE.toLong()).toInt()

        private fun toShapeComponentType(type: DecodedTriangle.Type): ShapeComponentType = when (type) {
            DecodedTriangle.Type.Point -> ShapeComponentType.POINT
            DecodedTriangle.Type.Line -> ShapeComponentType.LINE
            DecodedTriangle.Type.Triangle -> ShapeComponentType.TRIANGLE
        }

        private fun readType(bits: Int): ShapeComponentType = when {
            (bits and 0x04) == 0x04 -> ShapeComponentType.POINT
            (bits and 0x08) == 0x08 -> ShapeComponentType.LINE
            else -> {
                require((bits and 0x0C) == 0x00) { "invalid component type bits: $bits" }
                ShapeComponentType.TRIANGLE
            }
        }

        private fun readHasLeftSubtree(bits: Int): Boolean = (bits and 0x02) == 0x02

        private fun readHasRightSubtree(bits: Int): Boolean = (bits and 0x01) == 0x01

        private fun parseHeader(data: ByteArray): ParsedHeader {
            val input = ByteArrayDataInput(data)
            val version = input.readByte()
            require(version == VERSION) { "Unsupported ShapeDocValues version: $version (expected $VERSION)" }
            val numTerms = input.readVInt()
            val minX = readIntSigned(input)
            val maxX = readIntSigned(input)
            val minY = readIntSigned(input)
            val maxY = readIntSigned(input)
            val centroidX = readIntSigned(input)
            val centroidY = readIntSigned(input)
            val dimOrd = input.readVInt()
            val types = ShapeComponentType.entries
            require(dimOrd in types.indices) { "Invalid ShapeComponentType ordinal: $dimOrd" }
            return ParsedHeader(version, numTerms, minX, maxX, minY, maxY, centroidX, centroidY, types[dimOrd])
        }

        internal fun computeBinaryValue(
            tessellation: List<DecodedTriangle>,
            encoder: Encoder,
        ): ByteArray {
            require(tessellation.isNotEmpty()) { "ShapeDocValues requires at least one triangle" }
            val dfsSerialized = ArrayList<TreeNode>(tessellation.size)
            buildTree(tessellation, encoder, dfsSerialized)
            return writeTree(dfsSerialized, encoder)
        }

        private fun buildTree(
            tessellation: List<DecodedTriangle>,
            encoder: Encoder,
            dfsSerialized: MutableList<TreeNode>,
        ): TreeNode {
            if (tessellation.size == 1) {
                val t = tessellation[0]
                val node = TreeNode(t, encoder)
                if (t.type == DecodedTriangle.Type.Line && node.length != 0.0) {
                    node.midX /= node.length
                    node.midY /= node.length
                } else if (t.type == DecodedTriangle.Type.Triangle && node.signedArea != 0.0) {
                    node.midX /= node.signedArea
                    node.midY /= node.signedArea
                }
                dfsSerialized.add(node)
                return node
            }

            var minY = Int.MAX_VALUE
            var minX = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            var maxX = Int.MIN_VALUE
            var totalSignedArea = 0.0
            var totalLength = 0.0
            var numXPnt = 0.0
            var numYPnt = 0.0
            var numXLin = 0.0
            var numYLin = 0.0
            var numXPly = 0.0
            var numYPly = 0.0
            var highestType = ShapeComponentType.POINT

            val triangles = Array(tessellation.size) { idx ->
                val t = tessellation[idx]
                val node = TreeNode(t, encoder)
                minY = minOf(minY, node.minY)
                minX = minOf(minX, node.minX)
                maxY = maxOf(maxY, node.maxY)
                maxX = maxOf(maxX, node.maxX)

                totalSignedArea += node.signedArea
                totalLength += node.length
                when (t.type) {
                    DecodedTriangle.Type.Point -> {
                        numXPnt += node.midX
                        numYPnt += node.midY
                    }
                    DecodedTriangle.Type.Line -> {
                        if (highestType == ShapeComponentType.POINT) {
                            highestType = ShapeComponentType.LINE
                        }
                        numXLin += node.midX
                        numYLin += node.midY
                    }
                    DecodedTriangle.Type.Triangle -> {
                        highestType = ShapeComponentType.TRIANGLE
                        numXPly += node.midX
                        numYPly += node.midY
                    }
                }
                node
            }

            val root = createTree(triangles, 0, triangles.size - 1, splitX = false, parent = null, dfsSerialized = dfsSerialized)!!
            root.minY = minY
            root.minX = minX
            root.highestType = highestType

            when (highestType) {
                ShapeComponentType.POINT -> {
                    root.midX = numXPnt / triangles.size
                    root.midY = numYPnt / triangles.size
                }
                ShapeComponentType.LINE -> {
                    root.midX = numXLin
                    root.midY = numYLin
                    if (totalLength != 0.0) {
                        root.midX /= totalLength
                        root.midY /= totalLength
                    }
                }
                ShapeComponentType.TRIANGLE -> {
                    root.midX = numXPly
                    root.midY = numYPly
                    if (totalSignedArea != 0.0) {
                        root.midX /= totalSignedArea
                        root.midY /= totalSignedArea
                    }
                }
            }
            return root
        }

        private fun selectNode(triangles: Array<TreeNode>, from: Int, to: Int, k: Int, splitX: Boolean) {
            object : IntroSelector() {
                private lateinit var pivot: TreeNode

                override fun setPivot(i: Int) {
                    pivot = triangles[i]
                }

                override fun comparePivot(j: Int): Int = compareNodes(pivot, triangles[j], splitX)

                override fun compare(i: Int, j: Int): Int = compareNodes(triangles[i], triangles[j], splitX)

                override fun swap(i: Int, j: Int) {
                    val tmp = triangles[i]
                    triangles[i] = triangles[j]
                    triangles[j] = tmp
                }
            }.select(from, to, k)
        }

        private fun compareNodes(a: TreeNode, b: TreeNode, splitX: Boolean): Int = if (splitX) {
            val c = a.minX.compareTo(b.minX)
            if (c != 0) c else a.maxX.compareTo(b.maxX)
        } else {
            val c = a.minY.compareTo(b.minY)
            if (c != 0) c else a.maxY.compareTo(b.maxY)
        }

        private fun createTree(
            triangles: Array<TreeNode>,
            low: Int,
            high: Int,
            splitX: Boolean,
            parent: TreeNode?,
            dfsSerialized: MutableList<TreeNode>,
        ): TreeNode? {
            if (low > high) return null
            val mid = (low + high) ushr 1
            if (low < high) {
                selectNode(triangles, low, high + 1, mid, splitX)
            }
            val newNode = triangles[mid]
            dfsSerialized.add(newNode)
            newNode.parent = parent

            newNode.left = createTree(triangles, low, mid - 1, !splitX, newNode, dfsSerialized)
            newNode.right = createTree(triangles, mid + 1, high, !splitX, newNode, dfsSerialized)

            val left = newNode.left
            if (left != null) {
                newNode.minX = minOf(newNode.minX, left.minX)
                newNode.minY = minOf(newNode.minY, left.minY)
                newNode.maxX = maxOf(newNode.maxX, left.maxX)
                newNode.maxY = maxOf(newNode.maxY, left.maxY)
            }
            val right = newNode.right
            if (right != null) {
                newNode.minX = minOf(newNode.minX, right.minX)
                newNode.minY = minOf(newNode.minY, right.minY)
                newNode.maxX = maxOf(newNode.maxX, right.maxX)
                newNode.maxY = maxOf(newNode.maxY, right.maxY)
            }

            if (left != null) {
                left.byteSize += vLongSize(newNode.maxX.toLong() - left.minX)
                left.byteSize += vLongSize(newNode.maxY.toLong() - left.minY)
                left.byteSize += vLongSize(newNode.maxX.toLong() - left.maxX)
                left.byteSize += vLongSize(newNode.maxY.toLong() - left.maxY)
                left.byteSize += computeComponentSize(left, newNode.maxX, newNode.maxY)
                newNode.byteSize += vIntSize(left.byteSize) + left.byteSize
            }
            if (right != null) {
                right.byteSize += vLongSize(newNode.maxX.toLong() - right.minX)
                right.byteSize += vLongSize(newNode.maxY.toLong() - right.minY)
                right.byteSize += vLongSize(newNode.maxX.toLong() - right.maxX)
                right.byteSize += vLongSize(newNode.maxY.toLong() - right.maxY)
                right.byteSize += computeComponentSize(right, newNode.maxX, newNode.maxY)
                newNode.byteSize += vIntSize(right.byteSize) + right.byteSize
            }
            return newNode
        }

        private fun computeComponentSize(node: TreeNode, maxX: Int, maxY: Int): Int {
            var size = 0
            val t = node.triangle
            size += vLongSize(maxX.toLong() - t.aX)
            size += vLongSize(maxY.toLong() - t.aY)
            if (t.type == DecodedTriangle.Type.Line || t.type == DecodedTriangle.Type.Triangle) {
                size += vLongSize(maxX.toLong() - t.bX)
                size += vLongSize(maxY.toLong() - t.bY)
            }
            if (t.type == DecodedTriangle.Type.Triangle) {
                size += vLongSize(maxX.toLong() - t.cX)
                size += vLongSize(maxY.toLong() - t.cY)
            }
            return size
        }

        private fun writeTree(dfsSerialized: MutableList<TreeNode>, encoder: Encoder): ByteArray {
            val out = ByteArrayDataOutput()
            out.writeByte(VERSION)
            out.writeVInt(dfsSerialized.size)
            val root = dfsSerialized.removeAt(0)
            out.writeVLong(root.minX.toLong() - Int.MIN_VALUE.toLong())
            out.writeVLong(root.maxX.toLong() - Int.MIN_VALUE.toLong())
            out.writeVLong(root.minY.toLong() - Int.MIN_VALUE.toLong())
            out.writeVLong(root.maxY.toLong() - Int.MIN_VALUE.toLong())

            out.writeVLong(encoder.encodeX(root.midX).toLong() - Int.MIN_VALUE.toLong())
            out.writeVLong(encoder.encodeY(root.midY).toLong() - Int.MIN_VALUE.toLong())
            out.writeVInt(root.highestType.ordinal)
            writeHeader(out, root)
            writeComponent(out, root, root.maxX, root.maxY)

            for (node in dfsSerialized) {
                val p = node.parent!!
                out.writeVInt(node.byteSize)
                out.writeVLong(p.maxX.toLong() - node.minX)
                out.writeVLong(p.maxY.toLong() - node.minY)
                out.writeVLong(p.maxX.toLong() - node.maxX)
                out.writeVLong(p.maxY.toLong() - node.maxY)
                writeHeader(out, node)
                writeComponent(out, node, p.maxX, p.maxY)
            }
            return out.toByteArray()
        }

        private fun writeComponent(out: ByteArrayDataOutput, node: TreeNode, pMaxX: Int, pMaxY: Int) {
            val t = node.triangle
            out.writeVLong(pMaxX.toLong() - t.aX)
            out.writeVLong(pMaxY.toLong() - t.aY)
            if (t.type == DecodedTriangle.Type.Line || t.type == DecodedTriangle.Type.Triangle) {
                out.writeVLong(pMaxX.toLong() - t.bX)
                out.writeVLong(pMaxY.toLong() - t.bY)
            }
            if (t.type == DecodedTriangle.Type.Triangle) {
                out.writeVLong(pMaxX.toLong() - t.cX)
                out.writeVLong(pMaxY.toLong() - t.cY)
            }
        }

        private fun writeHeader(out: ByteArrayDataOutput, node: TreeNode) {
            var header = 0x00
            if (node.right != null) header = header or 0x01
            if (node.left != null) header = header or 0x02
            if (node.triangle.type == DecodedTriangle.Type.Point) header = header or 0x04
            else if (node.triangle.type == DecodedTriangle.Type.Line) header = header or 0x08
            if (node.triangle.ab) header = header or 0x10
            if (node.triangle.bc) header = header or 0x20
            if (node.triangle.ca) header = header or 0x40
            out.writeVInt(header)
        }

        private fun vLongSize(value: Long): Int {
            var v = value
            var size = 0
            while ((v and 0x7FL.inv()) != 0L) {
                v = v ushr 7
                size++
            }
            return size + 1
        }

        private fun vIntSize(value: Int): Int {
            var v = value
            var size = 0
            while ((v and 0x7F.inv()) != 0) {
                v = v ushr 7
                size++
            }
            return size + 1
        }
    }
}

/**
 * Geographic binary doc-values shape representation using Lucene's 32-bit quantized latitude/longitude
 * coordinate space, matching Apache Lucene's `org.apache.lucene.document.LatLonShapeDocValues`.
 */
public class LatLonShapeDocValues : ShapeDocValues {
    /** Decodes an already-serialized Lucene `LatLonShapeDocValues` byte payload. */
    public constructor(binaryValue: ByteArray) : super(binaryValue)

    internal constructor(tessellation: List<DecodedTriangle>) : super(computeBinaryValue(tessellation, LatLonEncoder))

    override fun encoder(): Encoder = LatLonEncoder

    /** Decoded centroid coordinate (`latitude`, `longitude`) of the shape. */
    public val centroid: LatLonShapeGeometry.Point
        get() = LatLonShapeGeometry.Point(
            latitude = GeoEncoding.decodeLatitude(encodedCentroidY),
            longitude = GeoEncoding.decodeLongitude(encodedCentroidX),
        )

    /** Decoded bounding box of the shape. */
    public val boundingBox: LatLonShapeGeometry.Box
        get() = LatLonShapeGeometry.Box(
            minLatitude = GeoEncoding.decodeLatitude(encodedMinY),
            maxLatitude = GeoEncoding.decodeLatitude(encodedMaxY),
            minLongitude = GeoEncoding.decodeLongitude(encodedMinX),
            maxLongitude = GeoEncoding.decodeLongitude(encodedMaxX),
        )

    /** Computes the [ShapeDocValuesRelation] between this stored shape and [geometry]. */
    public fun relate(geometry: LatLonShapeGeometry): ShapeDocValuesRelation =
        relate(ShapeSearch.latLonComponent(geometry))

    public companion object {
        private object LatLonEncoder : Encoder {
            override fun encodeX(x: Double): Int = GeoEncoding.encodeLongitude(x)
            override fun encodeY(y: Double): Int = GeoEncoding.encodeLatitude(y)
            override fun decodeX(encoded: Int): Double = GeoEncoding.decodeLongitude(encoded)
            override fun decodeY(encoded: Int): Double = GeoEncoding.decodeLatitude(encoded)
        }

        /** Builds a [LatLonShapeDocValues] for a single point at ([latitude], [longitude]). */
        public fun fromPoint(latitude: Double, longitude: Double): LatLonShapeDocValues {
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
            val x = GeoEncoding.encodeLongitude(longitude)
            val y = GeoEncoding.encodeLatitude(latitude)
            return LatLonShapeDocValues(
                listOf(
                    DecodedTriangle(
                        aX = x,
                        aY = y,
                        ab = true,
                        bX = x,
                        bY = y,
                        bc = true,
                        cX = x,
                        cY = y,
                        ca = true,
                        type = DecodedTriangle.Type.Point,
                    ),
                ),
            )
        }

        /** Builds a [LatLonShapeDocValues] for a polyline of ([lats], [lons]) vertices. */
        public fun fromLine(lats: DoubleArray, lons: DoubleArray): LatLonShapeDocValues {
            require(lats.size == lons.size && lats.size >= 2) {
                "a line needs at least two equal-length coordinate arrays"
            }
            val triangles = ArrayList<DecodedTriangle>(lats.size - 1)
            for (i in 0 until lats.size - 1) {
                val ax = GeoEncoding.encodeLongitude(lons[i])
                val ay = GeoEncoding.encodeLatitude(lats[i])
                val bx = GeoEncoding.encodeLongitude(lons[i + 1])
                val by = GeoEncoding.encodeLatitude(lats[i + 1])
                triangles.add(
                    DecodedTriangle(
                        aX = ax,
                        aY = ay,
                        ab = true,
                        bX = bx,
                        bY = by,
                        bc = true,
                        cX = ax,
                        cY = ay,
                        ca = true,
                        type = DecodedTriangle.Type.Line,
                    ),
                )
            }
            return LatLonShapeDocValues(triangles)
        }

        /** Builds a [LatLonShapeDocValues] by tessellating [polygon]. */
        public fun fromPolygon(
            polygon: Polygon,
            checkSelfIntersections: Boolean = false,
        ): LatLonShapeDocValues {
            val tessellation = Tessellator.tessellate(polygon, checkSelfIntersections)
            val triangles = tessellation.map { t ->
                // Match Lucene 10.6.0 LatLonShape.createDocValueField triangle edge flag assignment.
                DecodedTriangle(
                    aX = t.aX,
                    aY = t.aY,
                    ab = t.ab,
                    bX = t.bX,
                    bY = t.bY,
                    bc = t.ab,
                    cX = t.cX,
                    cY = t.cY,
                    ca = t.ca,
                    type = DecodedTriangle.Type.Triangle,
                )
            }
            return LatLonShapeDocValues(triangles)
        }

        /** Builds a [LatLonShapeDocValues] from 28-byte packed `ShapeField` [packedTriangles]. */
        public fun fromEncodedTriangles(packedTriangles: List<ByteArray>): LatLonShapeDocValues {
            require(packedTriangles.isNotEmpty()) { "packedTriangles must not be empty" }
            return LatLonShapeDocValues(packedTriangles.map { DecodedTriangle.decode(it) })
        }

        /** Decodes a [LatLonShapeDocValues] from its wire-encoded [binaryValue]. */
        public fun fromBinaryValue(binaryValue: ByteArray): LatLonShapeDocValues =
            LatLonShapeDocValues(binaryValue)
    }
}

/**
 * Cartesian binary doc-values shape representation using Lucene's 32-bit sortable float encoding
 * ([XYEncoding]), matching Apache Lucene's `org.apache.lucene.document.XYShapeDocValues`.
 */
public class XYShapeDocValues : ShapeDocValues {
    /** Decodes an already-serialized Lucene `XYShapeDocValues` byte payload. */
    public constructor(binaryValue: ByteArray) : super(binaryValue)

    internal constructor(tessellation: List<DecodedTriangle>) : super(computeBinaryValue(tessellation, XYEncoder))

    override fun encoder(): Encoder = XYEncoder

    /** Decoded centroid coordinate `(x, y)` of the shape. */
    public val centroid: XYShapeGeometry.Point
        get() = XYShapeGeometry.Point(
            x = XYEncoding.decode(encodedCentroidX),
            y = XYEncoding.decode(encodedCentroidY),
        )

    /** Decoded bounding rectangle of the shape. */
    public val boundingBox: XYShapeGeometry.Rectangle
        get() = XYShapeGeometry.Rectangle(
            minX = XYEncoding.decode(encodedMinX),
            maxX = XYEncoding.decode(encodedMaxX),
            minY = XYEncoding.decode(encodedMinY),
            maxY = XYEncoding.decode(encodedMaxY),
        )

    /** Computes the [ShapeDocValuesRelation] between this stored shape and [geometry]. */
    public fun relate(geometry: XYShapeGeometry): ShapeDocValuesRelation =
        relate(ShapeSearch.xyComponent(geometry))

    public companion object {
        private object XYEncoder : Encoder {
            override fun encodeX(x: Double): Int = XYEncoding.encode(x.toFloat())
            override fun encodeY(y: Double): Int = XYEncoding.encode(y.toFloat())
            override fun decodeX(encoded: Int): Double = XYEncoding.decode(encoded).toDouble()
            override fun decodeY(encoded: Int): Double = XYEncoding.decode(encoded).toDouble()
        }

        /** Builds an [XYShapeDocValues] for a single Cartesian point `(x, y)`. */
        public fun fromPoint(x: Float, y: Float): XYShapeDocValues {
            val ex = XYEncoding.encode(x)
            val ey = XYEncoding.encode(y)
            return XYShapeDocValues(
                listOf(
                    DecodedTriangle(
                        aX = ex,
                        aY = ey,
                        ab = true,
                        bX = ex,
                        bY = ey,
                        bc = true,
                        cX = ex,
                        cY = ey,
                        ca = true,
                        type = DecodedTriangle.Type.Point,
                    ),
                ),
            )
        }

        /** Builds an [XYShapeDocValues] for a Cartesian polyline of `(x, y)` vertices. */
        public fun fromLine(x: FloatArray, y: FloatArray): XYShapeDocValues {
            require(x.size == y.size && x.size >= 2) {
                "a line needs at least two equal-length coordinate arrays"
            }
            val triangles = ArrayList<DecodedTriangle>(x.size - 1)
            for (i in 0 until x.size - 1) {
                val ax = XYEncoding.encode(x[i])
                val ay = XYEncoding.encode(y[i])
                val bx = XYEncoding.encode(x[i + 1])
                val by = XYEncoding.encode(y[i + 1])
                triangles.add(
                    DecodedTriangle(
                        aX = ax,
                        aY = ay,
                        ab = true,
                        bX = bx,
                        bY = by,
                        bc = true,
                        cX = ax,
                        cY = ay,
                        ca = true,
                        type = DecodedTriangle.Type.Line,
                    ),
                )
            }
            return XYShapeDocValues(triangles)
        }

        /** Builds an [XYShapeDocValues] by tessellating [polygon]. */
        public fun fromPolygon(
            polygon: XYPolygon,
            checkSelfIntersections: Boolean = false,
        ): XYShapeDocValues {
            val tessellation = Tessellator.tessellate(polygon, checkSelfIntersections)
            val triangles = tessellation.map { t ->
                // Match Lucene 10.6.0 XYShape.createDocValueField triangle edge flag assignment.
                DecodedTriangle(
                    aX = t.aX,
                    aY = t.aY,
                    ab = t.ab,
                    bX = t.bX,
                    bY = t.bY,
                    bc = t.ab,
                    cX = t.cX,
                    cY = t.cY,
                    ca = t.ca,
                    type = DecodedTriangle.Type.Triangle,
                )
            }
            return XYShapeDocValues(triangles)
        }

        /** Builds an [XYShapeDocValues] from 28-byte packed `ShapeField` [packedTriangles]. */
        public fun fromEncodedTriangles(packedTriangles: List<ByteArray>): XYShapeDocValues {
            require(packedTriangles.isNotEmpty()) { "packedTriangles must not be empty" }
            return XYShapeDocValues(packedTriangles.map { DecodedTriangle.decode(it) })
        }

        /** Decodes an [XYShapeDocValues] from its wire-encoded [binaryValue]. */
        public fun fromBinaryValue(binaryValue: ByteArray): XYShapeDocValues =
            XYShapeDocValues(binaryValue)
    }
}

/**
 * Base [BinaryDocValuesField] holding serialized [ShapeDocValues], matching Apache Lucene's
 * `org.apache.lucene.document.ShapeDocValuesField`.
 *
 * Java `IndexableField` accessors (`fieldType`, `stringValue`, `tokenStream`) are omitted on
 * Kucene's immutable [Field] hierarchy.
 */
public sealed class ShapeDocValuesField(
    name: String,
    /** Underlying decoded/encoded [ShapeDocValues] representation. */
    public val shapeDocValues: ShapeDocValues,
) : BinaryDocValuesField(name, shapeDocValues.binaryValue()) {
    /** Number of indexed shape components (points, line segments, or triangles). */
    public fun numberOfTerms(): Int = shapeDocValues.numberOfTerms()

    /** Highest geometric dimension among components in [shapeDocValues]. */
    public val highestDimensionType: ShapeComponentType
        get() = shapeDocValues.highestDimension

    public companion object {
        /** Creates a geometry spatial query over [LatLonShapeDocValuesField], delegating to [LatLonShapeDocValuesQuery]. */
        public fun newGeometryQuery(
            field: String,
            relation: ShapeRelation,
            vararg geometries: LatLonGeometry,
        ): Query {
            require(geometries.size == 1) {
                "geometry queries with multiple geometries are not yet supported on shape doc values for field [$field]"
            }
            val geom = when (val g = geometries[0]) {
                is GeoRectangle -> LatLonShapeGeometry.Box(g.minLat, g.maxLat, g.minLon, g.maxLon)
                is Polygon -> LatLonShapeGeometry.PolygonShape(g)
                else -> throw IllegalArgumentException("Unsupported LatLonGeometry for shape doc values: ${g::class.simpleName}")
            }
            return LatLonShapeDocValuesQuery(field, relation, geom)
        }

        /** Creates a geometry spatial query over [XYShapeDocValuesField], delegating to [XYShapeDocValuesQuery]. */
        public fun newGeometryQuery(
            field: String,
            relation: ShapeRelation,
            vararg geometries: XYGeometry,
        ): Query {
            require(geometries.size == 1) {
                "geometry queries with multiple geometries are not yet supported on shape doc values for field [$field]"
            }
            val geom = when (val g = geometries[0]) {
                is XYRectangle -> XYShapeGeometry.Rectangle(g.minX, g.maxX, g.minY, g.maxY)
                is XYPolygon -> XYShapeGeometry.PolygonShape(g)
                is XYPoint -> XYShapeGeometry.Point(g.getX(), g.getY())
                else -> throw IllegalArgumentException("Unsupported XYGeometry for shape doc values: ${g::class.simpleName}")
            }
            return XYShapeDocValuesQuery(field, relation, geom)
        }
    }
}

/**
 * Geographic [ShapeDocValuesField] for [LatLonShapeDocValues], matching Apache Lucene's
 * `org.apache.lucene.document.LatLonShapeDocValuesField`.
 */
public class LatLonShapeDocValuesField(
    name: String,
    /** Decoded/encoded geographic shape doc values. */
    public val latLonShapeDocValues: LatLonShapeDocValues,
) : ShapeDocValuesField(name, latLonShapeDocValues) {
    /** Decoded centroid coordinate of the shape. */
    public val centroid: LatLonShapeGeometry.Point
        get() = latLonShapeDocValues.centroid

    /** Decoded bounding box of the shape. */
    public val boundingBox: LatLonShapeGeometry.Box
        get() = latLonShapeDocValues.boundingBox

    public companion object {
        /** Creates a [LatLonShapeDocValuesField] for a single point at ([latitude], [longitude]). */
        public fun point(name: String, latitude: Double, longitude: Double): LatLonShapeDocValuesField =
            LatLonShapeDocValuesField(name, LatLonShapeDocValues.fromPoint(latitude, longitude))

        /** Creates a [LatLonShapeDocValuesField] for a polyline of ([lats], [lons]) vertices. */
        public fun line(name: String, lats: DoubleArray, lons: DoubleArray): LatLonShapeDocValuesField =
            LatLonShapeDocValuesField(name, LatLonShapeDocValues.fromLine(lats, lons))

        /** Creates a [LatLonShapeDocValuesField] for a tessellated [polygon]. */
        public fun polygon(
            name: String,
            polygon: Polygon,
            checkSelfIntersections: Boolean = false,
        ): LatLonShapeDocValuesField =
            LatLonShapeDocValuesField(name, LatLonShapeDocValues.fromPolygon(polygon, checkSelfIntersections))

        /** Creates a [LatLonShapeDocValuesField] from 28-byte packed [packedTriangles]. */
        public fun fromEncodedTriangles(
            name: String,
            packedTriangles: List<ByteArray>,
        ): LatLonShapeDocValuesField =
            LatLonShapeDocValuesField(name, LatLonShapeDocValues.fromEncodedTriangles(packedTriangles))

        /** Creates a [LatLonShapeDocValuesField] from a pre-encoded [binaryValue]. */
        public fun fromBinaryValue(name: String, binaryValue: ByteArray): LatLonShapeDocValuesField =
            LatLonShapeDocValuesField(name, LatLonShapeDocValues.fromBinaryValue(binaryValue))
    }
}

/**
 * Cartesian [ShapeDocValuesField] for [XYShapeDocValues], matching Apache Lucene's
 * `org.apache.lucene.document.XYShapeDocValuesField`.
 */
public class XYShapeDocValuesField(
    name: String,
    /** Decoded/encoded Cartesian shape doc values. */
    public val xyShapeDocValues: XYShapeDocValues,
) : ShapeDocValuesField(name, xyShapeDocValues) {
    /** Decoded centroid point of the shape. */
    public val centroid: XYShapeGeometry.Point
        get() = xyShapeDocValues.centroid

    /** Decoded bounding rectangle of the shape. */
    public val boundingBox: XYShapeGeometry.Rectangle
        get() = xyShapeDocValues.boundingBox

    public companion object {
        /** Creates an [XYShapeDocValuesField] for a single Cartesian point `(x, y)`. */
        public fun point(name: String, x: Float, y: Float): XYShapeDocValuesField =
            XYShapeDocValuesField(name, XYShapeDocValues.fromPoint(x, y))

        /** Creates an [XYShapeDocValuesField] for a Cartesian polyline of `(x, y)` vertices. */
        public fun line(name: String, x: FloatArray, y: FloatArray): XYShapeDocValuesField =
            XYShapeDocValuesField(name, XYShapeDocValues.fromLine(x, y))

        /** Creates an [XYShapeDocValuesField] for a tessellated Cartesian [polygon]. */
        public fun polygon(
            name: String,
            polygon: XYPolygon,
            checkSelfIntersections: Boolean = false,
        ): XYShapeDocValuesField =
            XYShapeDocValuesField(name, XYShapeDocValues.fromPolygon(polygon, checkSelfIntersections))

        /** Creates an [XYShapeDocValuesField] from 28-byte packed [packedTriangles]. */
        public fun fromEncodedTriangles(
            name: String,
            packedTriangles: List<ByteArray>,
        ): XYShapeDocValuesField =
            XYShapeDocValuesField(name, XYShapeDocValues.fromEncodedTriangles(packedTriangles))

        /** Creates an [XYShapeDocValuesField] from a pre-encoded [binaryValue]. */
        public fun fromBinaryValue(name: String, binaryValue: ByteArray): XYShapeDocValuesField =
            XYShapeDocValuesField(name, XYShapeDocValues.fromBinaryValue(binaryValue))
    }
}

internal object ShapeDocValuesQueryMatcher {
    fun matches(
        dv: ShapeDocValues,
        relation: ShapeRelation,
        component: Component2D,
    ): Boolean {
        val r = dv.relate(component)
        val matched = if (r != ShapeDocValuesRelation.CELL_OUTSIDE_QUERY) {
            if (relation == ShapeRelation.Within) r == ShapeDocValuesRelation.CELL_INSIDE_QUERY else true
        } else {
            false
        }
        return if (relation == ShapeRelation.Disjoint) !matched else matched
    }
}

/**
 * Spatial query over [LatLonShapeDocValuesField] binary doc values in [field], matching Apache
 * Lucene's `org.apache.lucene.document.LatLonShapeDocValuesQuery`.
 *
 * Supports [ShapeRelation.Intersects], [ShapeRelation.Within], and [ShapeRelation.Disjoint];
 * [ShapeRelation.Contains] is rejected with [IllegalArgumentException], matching Lucene.
 */
public data class LatLonShapeDocValuesQuery(
    public val field: String,
    public val relation: ShapeRelation,
    public val geometry: LatLonShapeGeometry,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.shapeDocValuesLeafDocs(field, ::matches))


    init {
        require(relation != ShapeRelation.Contains) {
            "ShapeDocValuesQuery does not yet support CONTAINS queries"
        }
    }

    internal fun matches(binaryValue: ByteArray): Boolean =
        ShapeDocValuesQueryMatcher.matches(
            LatLonShapeDocValues(binaryValue),
            relation,
            ShapeSearch.latLonComponent(geometry),
        )
}

/**
 * Spatial query over [XYShapeDocValuesField] binary doc values in [field], matching Apache Lucene's
 * `org.apache.lucene.document.XYShapeDocValuesQuery`.
 *
 * Supports [ShapeRelation.Intersects], [ShapeRelation.Within], and [ShapeRelation.Disjoint];
 * [ShapeRelation.Contains] is rejected with [IllegalArgumentException], matching Lucene.
 */
public data class XYShapeDocValuesQuery(
    public val field: String,
    public val relation: ShapeRelation,
    public val geometry: XYShapeGeometry,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.shapeDocValuesLeafDocs(field, ::matches))


    init {
        require(relation != ShapeRelation.Contains) {
            "ShapeDocValuesQuery does not yet support CONTAINS queries"
        }
    }

    internal fun matches(binaryValue: ByteArray): Boolean =
        ShapeDocValuesQueryMatcher.matches(
            XYShapeDocValues(binaryValue),
            relation,
            ShapeSearch.xyComponent(geometry),
        )
}

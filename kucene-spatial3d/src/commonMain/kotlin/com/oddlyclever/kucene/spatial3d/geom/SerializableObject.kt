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
package com.oddlyclever.kucene.spatial3d.geom

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import kotlin.reflect.KClass

/**
 * Registry mapping all 39 standard Geo3D types to their wire codes (`0..38`), matching Apache
 * Lucene's `StandardObjects`.
 */
internal object StandardObjects {
    private val luceneClassNameToCode: Map<String, Int> = mapOf(
        "org.apache.lucene.spatial3d.geom.GeoPoint" to 0,
        "org.apache.lucene.spatial3d.geom.GeoRectangle" to 1,
        "org.apache.lucene.spatial3d.geom.GeoStandardCircle" to 2,
        "org.apache.lucene.spatial3d.geom.GeoStandardPath" to 3,
        "org.apache.lucene.spatial3d.geom.GeoConvexPolygon" to 4,
        "org.apache.lucene.spatial3d.geom.GeoConcavePolygon" to 5,
        "org.apache.lucene.spatial3d.geom.GeoComplexPolygon" to 6,
        "org.apache.lucene.spatial3d.geom.GeoCompositePolygon" to 7,
        "org.apache.lucene.spatial3d.geom.GeoCompositeMembershipShape" to 8,
        "org.apache.lucene.spatial3d.geom.GeoCompositeAreaShape" to 9,
        "org.apache.lucene.spatial3d.geom.GeoDegeneratePoint" to 10,
        "org.apache.lucene.spatial3d.geom.GeoDegenerateHorizontalLine" to 11,
        "org.apache.lucene.spatial3d.geom.GeoDegenerateLatitudeZone" to 12,
        "org.apache.lucene.spatial3d.geom.GeoDegenerateLongitudeSlice" to 13,
        "org.apache.lucene.spatial3d.geom.GeoDegenerateVerticalLine" to 14,
        "org.apache.lucene.spatial3d.geom.GeoLatitudeZone" to 15,
        "org.apache.lucene.spatial3d.geom.GeoLongitudeSlice" to 16,
        "org.apache.lucene.spatial3d.geom.GeoNorthLatitudeZone" to 17,
        "org.apache.lucene.spatial3d.geom.GeoNorthRectangle" to 18,
        "org.apache.lucene.spatial3d.geom.GeoSouthLatitudeZone" to 19,
        "org.apache.lucene.spatial3d.geom.GeoSouthRectangle" to 20,
        "org.apache.lucene.spatial3d.geom.GeoWideDegenerateHorizontalLine" to 21,
        "org.apache.lucene.spatial3d.geom.GeoWideLongitudeSlice" to 22,
        "org.apache.lucene.spatial3d.geom.GeoWideNorthRectangle" to 23,
        "org.apache.lucene.spatial3d.geom.GeoWideRectangle" to 24,
        "org.apache.lucene.spatial3d.geom.GeoWideSouthRectangle" to 25,
        "org.apache.lucene.spatial3d.geom.GeoWorld" to 26,
        "org.apache.lucene.spatial3d.geom.dXdYdZSolid" to 27,
        "org.apache.lucene.spatial3d.geom.dXdYZSolid" to 28,
        "org.apache.lucene.spatial3d.geom.dXYdZSolid" to 29,
        "org.apache.lucene.spatial3d.geom.dXYZSolid" to 30,
        "org.apache.lucene.spatial3d.geom.XdYdZSolid" to 31,
        "org.apache.lucene.spatial3d.geom.XdYZSolid" to 32,
        "org.apache.lucene.spatial3d.geom.XYdZSolid" to 33,
        "org.apache.lucene.spatial3d.geom.StandardXYZSolid" to 34,
        "org.apache.lucene.spatial3d.geom.PlanetModel" to 35,
        "org.apache.lucene.spatial3d.geom.GeoDegeneratePath" to 36,
        "org.apache.lucene.spatial3d.geom.GeoExactCircle" to 37,
        "org.apache.lucene.spatial3d.geom.GeoS2Shape" to 38,
    )

    private val kClassToCode: Map<KClass<out SerializableObject>, Int> = mapOf(
        GeoPoint::class to 0,
        GeoRectangle::class to 1,
        GeoStandardCircle::class to 2,
        GeoStandardPath::class to 3,
        GeoConvexPolygon::class to 4,
        GeoConcavePolygon::class to 5,
        GeoComplexPolygon::class to 6,
        GeoCompositePolygon::class to 7,
        GeoCompositeMembershipShape::class to 8,
        GeoCompositeAreaShape::class to 9,
        GeoDegeneratePoint::class to 10,
        GeoDegenerateHorizontalLine::class to 11,
        GeoDegenerateLatitudeZone::class to 12,
        GeoDegenerateLongitudeSlice::class to 13,
        GeoDegenerateVerticalLine::class to 14,
        GeoLatitudeZone::class to 15,
        GeoLongitudeSlice::class to 16,
        GeoNorthLatitudeZone::class to 17,
        GeoNorthRectangle::class to 18,
        GeoSouthLatitudeZone::class to 19,
        GeoSouthRectangle::class to 20,
        GeoWideDegenerateHorizontalLine::class to 21,
        GeoWideLongitudeSlice::class to 22,
        GeoWideNorthRectangle::class to 23,
        GeoWideRectangle::class to 24,
        GeoWideSouthRectangle::class to 25,
        GeoWorld::class to 26,
        dXdYdZSolid::class to 27,
        dXdYZSolid::class to 28,
        dXYdZSolid::class to 29,
        dXYZSolid::class to 30,
        XdYdZSolid::class to 31,
        XdYZSolid::class to 32,
        XYdZSolid::class to 33,
        StandardXYZSolid::class to 34,
        PlanetModel::class to 35,
        GeoDegeneratePath::class to 36,
        GeoExactCircle::class to 37,
        GeoS2Shape::class to 38,
    )

    fun codeFor(obj: SerializableObject): Int? = when (obj) {
        // GeoDegeneratePoint subclasses GeoPoint and must precede it.
        is GeoDegeneratePoint -> 10
        is GeoPoint -> 0
        is GeoRectangle -> 1
        is GeoStandardCircle -> 2
        is GeoStandardPath -> 3
        is GeoConvexPolygon -> 4
        is GeoConcavePolygon -> 5
        is GeoComplexPolygon -> 6
        is GeoCompositePolygon -> 7
        is GeoCompositeMembershipShape -> 8
        is GeoCompositeAreaShape -> 9
        is GeoDegenerateHorizontalLine -> 11
        is GeoDegenerateLatitudeZone -> 12
        is GeoDegenerateLongitudeSlice -> 13
        is GeoDegenerateVerticalLine -> 14
        is GeoLatitudeZone -> 15
        is GeoLongitudeSlice -> 16
        is GeoNorthLatitudeZone -> 17
        is GeoNorthRectangle -> 18
        is GeoSouthLatitudeZone -> 19
        is GeoSouthRectangle -> 20
        is GeoWideDegenerateHorizontalLine -> 21
        is GeoWideLongitudeSlice -> 22
        is GeoWideNorthRectangle -> 23
        is GeoWideRectangle -> 24
        is GeoWideSouthRectangle -> 25
        is GeoWorld -> 26
        is dXdYdZSolid -> 27
        is dXdYZSolid -> 28
        is dXYdZSolid -> 29
        is dXYZSolid -> 30
        is XdYdZSolid -> 31
        is XdYZSolid -> 32
        is XYdZSolid -> 33
        is StandardXYZSolid -> 34
        is PlanetModel -> 35
        is GeoDegeneratePath -> 36
        is GeoExactCircle -> 37
        is GeoS2Shape -> 38
        else -> null
    }

    fun codeForClassName(className: String): Int? = luceneClassNameToCode[className]

    fun codeForClass(clazz: KClass<out SerializableObject>): Int? = kClassToCode[clazz]
}

/**
 * Binary wire serialization contract for Geo3D shapes, points, solids, and planet models,
 * byte-for-byte compatible with Apache Lucene 10.6's `SerializableObject`.
 */
public interface SerializableObject {
    /**
     * Write this object's payload (without its leading class tag) to [output].
     */
    public fun write(output: DataOutput)

    public companion object {
        /**
         * Write [obj]'s [PlanetModel] followed by its tagged [SerializableObject] payload to [output].
         */
        public fun writePlanetObject(output: DataOutput, obj: PlanetObject) {
            obj.getPlanetModel().write(output)
            writeObject(output, obj)
        }

        /**
         * Serialize [obj] (including its leading [PlanetModel]) to a byte array.
         */
        public fun writePlanetObject(obj: PlanetObject): ByteArray {
            val out = ByteArrayDataOutput()
            writePlanetObject(out, obj)
            return out.toByteArray()
        }

        /**
         * Read a [PlanetModel] and tagged [PlanetObject] from [input].
         *
         * @throws IllegalArgumentException if the decoded object is not a [PlanetObject] or uses an
         * unknown type tag.
         */
        public fun readPlanetObject(input: DataInput): PlanetObject {
            val pm = PlanetModel(readDouble(input), readDouble(input))
            val obj = readObject(pm, input)
            if (obj !is PlanetObject) {
                throw IllegalArgumentException(
                    "Type of object is not expected PlanetObject: ${obj::class}",
                )
            }
            return obj
        }

        /**
         * Deserialize a [PlanetObject] (with leading [PlanetModel]) from [bytes].
         */
        public fun readPlanetObject(bytes: ByteArray): PlanetObject =
            readPlanetObject(ByteArrayDataInput(bytes))

        /**
         * Write [obj] with its standard class header to [output].
         *
         * @throws IllegalArgumentException if [obj] is not one of the 39 registered standard types.
         */
        public fun writeObject(output: DataOutput, obj: SerializableObject) {
            writeClass(output, obj)
            obj.write(output)
        }

        /**
         * Write the class header for [clazz] to [output], matching Apache Lucene's
         * `SerializableObject.writeClass`.
         *
         * @throws IllegalArgumentException if [clazz] is not one of the 39 registered standard types.
         */
        public fun writeClass(output: DataOutput, clazz: KClass<out SerializableObject>) {
            val code = StandardObjects.codeForClass(clazz)
                ?: throw IllegalArgumentException("Unregistered SerializableObject class: $clazz")
            writeBoolean(output, true)
            output.writeByte(code.toByte())
        }

        /**
         * Write the class header for [obj] to [output], matching Apache Lucene's
         * `SerializableObject.writeClass`.
         *
         * @throws IllegalArgumentException if [obj] is not one of the 39 registered standard types.
         */
        public fun writeClass(output: DataOutput, obj: SerializableObject) {
            val code = StandardObjects.codeFor(obj)
                ?: throw IllegalArgumentException("Unregistered SerializableObject type: ${obj::class}")
            writeBoolean(output, true)
            output.writeByte(code.toByte())
        }

        /**
         * Write the class header for [className] to [output]: writes standard compact code when
         * registered in `StandardObjects`, or `false` followed by the UTF-8 class name otherwise.
         */
        public fun writeClass(output: DataOutput, className: String) {
            val code = StandardObjects.codeForClassName(className)
            if (code == null) {
                writeBoolean(output, false)
                writeString(output, className)
            } else {
                writeBoolean(output, true)
                output.writeByte(code.toByte())
            }
        }

        /**
         * Serialize [obj] (with class header, without leading [PlanetModel]) to a byte array.
         */
        public fun writeObject(obj: SerializableObject): ByteArray {
            val out = ByteArrayDataOutput()
            writeObject(out, obj)
            return out.toByteArray()
        }

        /**
         * Read a tagged [SerializableObject] bound to [planetModel] from [input].
         *
         * @throws IllegalArgumentException if the stream encodes an unknown type code or class name.
         */
        public fun readObject(planetModel: PlanetModel, input: DataInput): SerializableObject {
            val code = readCode(input)
            return readObjectByCode(planetModel, input, code)
        }

        /**
         * Deserialize a tagged [SerializableObject] bound to [planetModel] from [bytes].
         */
        public fun readObject(planetModel: PlanetModel, bytes: ByteArray): SerializableObject =
            readObject(planetModel, ByteArrayDataInput(bytes))

        /**
         * Read a tagged standalone [SerializableObject] that does not require a [PlanetModel]
         * (`GeoPoint` or `PlanetModel`) from [input].
         *
         * @throws IllegalArgumentException if the stream encodes a type requiring a [PlanetModel] or an
         * unknown type code.
         */
        public fun readObject(input: DataInput): SerializableObject {
            return when (val code = readCode(input)) {
                0 -> readGeoPoint(input)
                35 -> PlanetModel(readDouble(input), readDouble(input))
                else -> throw IllegalArgumentException(
                    "Cannot deserialize standard code $code without a PlanetModel",
                )
            }
        }

        /**
         * Deserialize a standalone [SerializableObject] (`GeoPoint` or `PlanetModel`) from [bytes].
         */
        public fun readObject(bytes: ByteArray): SerializableObject =
            readObject(ByteArrayDataInput(bytes))

        /**
         * Instantiate a registered [SerializableObject] of exact type [clazz] bound to [planetModel]
         * from raw wire payload in [input] (without reading a leading class header), matching
         * Apache Lucene's `SerializableObject.readObject(PlanetModel, InputStream, Class)`.
         *
         * @throws IllegalArgumentException if [clazz] is not a registered standard type or the
         * decoded instance cannot be assigned to [clazz].
         */
        @Suppress("UNCHECKED_CAST")
        public fun <T : SerializableObject> readObject(
            planetModel: PlanetModel,
            input: DataInput,
            clazz: KClass<T>,
        ): T {
            val code = StandardObjects.codeForClass(clazz)
                ?: throw IllegalArgumentException("Unregistered SerializableObject class: $clazz")
            val obj = readObjectByCode(planetModel, input, code)
            if (!clazz.isInstance(obj)) {
                throw IllegalArgumentException("Expected $clazz, got ${obj::class}")
            }
            return obj as T
        }

        /**
         * Instantiate a standalone [SerializableObject] of exact type [clazz] (`GeoPoint` or
         * `PlanetModel`) from raw wire payload in [input] (without reading a leading class header).
         *
         * @throws IllegalArgumentException if [clazz] requires a [PlanetModel] or is unregistered.
         */
        @Suppress("UNCHECKED_CAST")
        public fun <T : SerializableObject> readObject(
            input: DataInput,
            clazz: KClass<T>,
        ): T {
            val code = StandardObjects.codeForClass(clazz)
                ?: throw IllegalArgumentException("Unregistered SerializableObject class: $clazz")
            val obj: SerializableObject = when (code) {
                0 -> readGeoPoint(input)
                35 -> PlanetModel(readDouble(input), readDouble(input))
                else -> throw IllegalArgumentException(
                    "Cannot deserialize $clazz (code $code) without a PlanetModel",
                )
            }
            return obj as T
        }

        /** Write a single-byte boolean (`1` or `0`) to [output]. */
        public fun writeBoolean(output: DataOutput, value: Boolean) {
            output.writeByte(if (value) 1 else 0)
        }

        /** Read a single-byte boolean from [input]. */
        public fun readBoolean(input: DataInput): Boolean = input.readByte().toInt() != 0

        /** Write a little-endian 32-bit integer to [output]. */
        public fun writeInt(output: DataOutput, value: Int) {
            output.writeInt(value)
        }

        /** Read a little-endian 32-bit integer from [input]. */
        public fun readInt(input: DataInput): Int = input.readInt()

        /** Write a little-endian 64-bit integer to [output]. */
        public fun writeLong(output: DataOutput, value: Long) {
            output.writeLong(value)
        }

        /** Read a little-endian 64-bit integer from [input]. */
        public fun readLong(input: DataInput): Long = input.readLong()

        /** Write a canonical IEEE-754 double as 8 little-endian bytes to [output]. */
        public fun writeDouble(output: DataOutput, value: Double) {
            writeLong(output, value.toBits())
        }

        /** Read 8 little-endian bytes as an IEEE-754 double from [input]. */
        public fun readDouble(input: DataInput): Double = Double.fromBits(readLong(input))

        /** Write a length-prefixed [bytes] array (`int32` length + raw bytes) to [output]. */
        public fun writeByteArray(output: DataOutput, bytes: ByteArray) {
            writeInt(output, bytes.size)
            output.writeBytes(bytes)
        }

        /**
         * Read a length-prefixed byte array (`int32` length + raw bytes) from [input].
         */
        public fun readByteArray(input: DataInput): ByteArray {
            val length = readInt(input)
            require(length >= 0) { "Negative byte array length: $length" }
            if (length == 0) return ByteArray(0)
            val bytes = ByteArray(length)
            input.readBytes(bytes, 0, length)
            return bytes
        }

        /** Write a UTF-8 string prefixed with an `int32` byte length to [output]. */
        public fun writeString(output: DataOutput, value: String) {
            writeByteArray(output, value.encodeToByteArray())
        }

        /** Read a UTF-8 string prefixed with an `int32` byte length from [input]. */
        public fun readString(input: DataInput): String = readByteArray(input).decodeToString()

        /**
         * Write a homogeneous array of [GeoPoint] instances (count + raw payloads, without per-element
         * class headers) to [output].
         */
        public fun writePointArray(output: DataOutput, values: Array<GeoPoint>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    value.write(output)
                }
            }
        }

        /**
         * Write a homogeneous list of [GeoPoint] instances (count + raw payloads, without per-element
         * class headers) to [output].
         */
        public fun writePointArray(output: DataOutput, values: List<GeoPoint>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    value.write(output)
                }
            }
        }

        /**
         * Read a homogeneous array of [GeoPoint] instances from [input].
         */
        public fun readPointArray(
            @Suppress("UNUSED_PARAMETER") planetModel: PlanetModel,
            input: DataInput,
        ): Array<GeoPoint> {
            val count = readInt(input)
            require(count >= 0) { "Negative point array count: $count" }
            return Array(count) { readGeoPoint(input) }
        }

        /**
         * Write a heterogeneous array of [GeoPolygon] instances (each tagged with its class header)
         * to [output].
         */
        public fun writePolygonArray(output: DataOutput, values: Array<GeoPolygon>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    writeObject(output, value)
                }
            }
        }

        /**
         * Write a heterogeneous list of [GeoPolygon] instances (each tagged with its class header)
         * to [output].
         */
        public fun writePolygonArray(output: DataOutput, values: List<GeoPolygon>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    writeObject(output, value)
                }
            }
        }

        /**
         * Read a heterogeneous array of [GeoPolygon] instances from [input].
         */
        public fun readPolygonArray(planetModel: PlanetModel, input: DataInput): Array<GeoPolygon> {
            val count = readInt(input)
            require(count >= 0) { "Negative polygon array count: $count" }
            return Array(count) {
                val poly = readObject(planetModel, input)
                poly as? GeoPolygon
                    ?: throw IllegalArgumentException("Expected GeoPolygon, got ${poly::class}")
            }
        }

        /**
         * Write a homogeneous array of [SerializableObject] instances (element count followed by
         * each element's raw payload without per-element class headers) to [output], matching
         * Apache Lucene's `SerializableObject.writeHomogeneousArray`.
         */
        public fun writeHomogeneousArray(output: DataOutput, values: Array<out SerializableObject>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    value.write(output)
                }
            }
        }

        /**
         * Write a homogeneous list of [SerializableObject] instances (element count followed by
         * each element's raw payload without per-element class headers) to [output], matching
         * Apache Lucene's `SerializableObject.writeHomogeneousArray`.
         */
        public fun writeHomogeneousArray(output: DataOutput, values: List<SerializableObject>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    value.write(output)
                }
            }
        }

        /**
         * Read a homogeneous list of [clazz] instances from [input], matching Apache Lucene's
         * `SerializableObject.readHomogeneousArray`.
         *
         * @throws IllegalArgumentException if count is negative or [clazz] is unregistered.
         */
        public fun <T : SerializableObject> readHomogeneousArray(
            planetModel: PlanetModel,
            input: DataInput,
            clazz: KClass<T>,
        ): List<T> {
            val count = readInt(input)
            require(count >= 0) { "Negative homogeneous array count: $count" }
            if (count == 0) return emptyList()
            return List(count) { readObject(planetModel, input, clazz) }
        }

        /**
         * Read a homogeneous array of [T] instances from [input], matching Apache Lucene's
         * `SerializableObject.readHomogeneousArray`.
         */
        public inline fun <reified T : SerializableObject> readHomogeneousArray(
            planetModel: PlanetModel,
            input: DataInput,
        ): Array<T> = readHomogeneousArray(planetModel, input, T::class).toTypedArray()

        /**
         * Write a heterogeneous array of [SerializableObject] instances (each tagged with its class
         * header) to [output].
         */
        public fun writeHeterogeneousArray(output: DataOutput, values: Array<out SerializableObject>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    writeObject(output, value)
                }
            }
        }

        /**
         * Write a heterogeneous list of [SerializableObject] instances (each tagged with its class
         * header) to [output].
         */
        public fun writeHeterogeneousArray(output: DataOutput, values: List<SerializableObject>?) {
            if (values == null) {
                writeInt(output, 0)
            } else {
                writeInt(output, values.size)
                for (value in values) {
                    writeObject(output, value)
                }
            }
        }

        /**
         * Read a heterogeneous list of [clazz] instances (each element tagged with its class header)
         * from [input], matching Apache Lucene's `SerializableObject.readHeterogeneousArray`.
         *
         * @throws IllegalArgumentException if count is negative or any element is not an instance of
         * [clazz].
         */
        @Suppress("UNCHECKED_CAST")
        public fun <T : SerializableObject> readHeterogeneousArray(
            planetModel: PlanetModel,
            input: DataInput,
            clazz: KClass<T>,
        ): List<T> {
            val count = readInt(input)
            require(count >= 0) { "Negative heterogeneous array count: $count" }
            if (count == 0) return emptyList()
            return List(count) {
                val obj = readObject(planetModel, input)
                if (!clazz.isInstance(obj)) {
                    throw IllegalArgumentException("Expected $clazz, got ${obj::class}")
                }
                obj as T
            }
        }

        /**
         * Read a heterogeneous array of [T] instances (each element tagged with its class header)
         * from [input], matching Apache Lucene's `SerializableObject.readHeterogeneousArray`.
         */
        public inline fun <reified T : SerializableObject> readHeterogeneousArray(
            planetModel: PlanetModel,
            input: DataInput,
        ): Array<T> = readHeterogeneousArray(planetModel, input, T::class).toTypedArray()

        internal fun writeBitSet(output: DataOutput, bitSet: InternalEdgeSet) {
            writeByteArray(output, bitSet.toByteArray())
        }

        internal fun readBitSet(input: DataInput): InternalEdgeSet =
            InternalEdgeSet.fromByteArray(readByteArray(input))

        private fun readCode(input: DataInput): Int {
            val standard = readBoolean(input)
            return if (standard) {
                input.readByte().toInt() and 0xFF
            } else {
                val className = readString(input)
                StandardObjects.codeForClassName(className)
                    ?: throw IllegalArgumentException(
                        "Cannot find or decode SerializableObject class: $className",
                    )
            }
        }

        private fun readGeoPoint(input: DataInput): GeoPoint = GeoPoint(
            readDouble(input),
            readDouble(input),
            readDouble(input),
            readDouble(input),
            readDouble(input),
        )

        private fun readObjectByCode(
            planetModel: PlanetModel,
            input: DataInput,
            code: Int,
        ): SerializableObject = when (code) {
            0 -> readGeoPoint(input)
            1 -> GeoRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            2 -> GeoStandardCircle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            3 -> GeoStandardPath(
                planetModel,
                readDouble(input),
                readPointArray(planetModel, input),
            )
            4 -> {
                val pts = readPointArray(planetModel, input).toList()
                val holesArr = readPolygonArray(planetModel, input)
                val holes = if (holesArr.isEmpty()) null else holesArr.toList()
                val internalEdges = readBitSet(input)
                val returnEdgeInternal = if (pts.isEmpty()) false else internalEdges.get(pts.size - 1)
                GeoConvexPolygon(planetModel, pts, holes, internalEdges, returnEdgeInternal)
            }
            5 -> {
                val pts = readPointArray(planetModel, input).toList()
                val holesArr = readPolygonArray(planetModel, input)
                val holes = if (holesArr.isEmpty()) null else holesArr.toList()
                val internalEdges = readBitSet(input)
                val returnEdgeInternal = if (pts.isEmpty()) false else internalEdges.get(pts.size - 1)
                GeoConcavePolygon(planetModel, pts, holes, internalEdges, returnEdgeInternal)
            }
            6 -> {
                val count = readInt(input)
                require(count >= 0) { "Negative polygon ring count: $count" }
                val pointsList = List(count) { readPointArray(planetModel, input).toList() }
                val testPoint1 = readGeoPoint(input)
                val testPoint1InSet = readBoolean(input)
                GeoComplexPolygon(planetModel, pointsList, testPoint1, testPoint1InSet)
            }
            7 -> GeoCompositePolygon(planetModel).apply {
                val count = readInt(input)
                require(count >= 0) { "Negative composite size: $count" }
                repeat(count) {
                    val member = readObject(planetModel, input)
                    addShape(
                        member as? GeoPolygon
                            ?: throw IllegalArgumentException("Expected GeoPolygon, got ${member::class}"),
                    )
                }
            }
            8 -> GeoCompositeMembershipShape(planetModel).apply {
                val count = readInt(input)
                require(count >= 0) { "Negative composite size: $count" }
                repeat(count) {
                    val member = readObject(planetModel, input)
                    addShape(
                        member as? GeoMembershipShape
                            ?: throw IllegalArgumentException(
                                "Expected GeoMembershipShape, got ${member::class}",
                            ),
                    )
                }
            }
            9 -> GeoCompositeAreaShape(planetModel).apply {
                val count = readInt(input)
                require(count >= 0) { "Negative composite size: $count" }
                repeat(count) {
                    val member = readObject(planetModel, input)
                    addShape(
                        member as? GeoAreaShape
                            ?: throw IllegalArgumentException("Expected GeoAreaShape, got ${member::class}"),
                    )
                }
            }
            10 -> GeoDegeneratePoint(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            11 -> GeoDegenerateHorizontalLine(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            12 -> GeoDegenerateLatitudeZone(planetModel, readDouble(input))
            13 -> GeoDegenerateLongitudeSlice(planetModel, readDouble(input))
            14 -> GeoDegenerateVerticalLine(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            15 -> GeoLatitudeZone(planetModel, readDouble(input), readDouble(input))
            16 -> GeoLongitudeSlice(planetModel, readDouble(input), readDouble(input))
            17 -> GeoNorthLatitudeZone(planetModel, readDouble(input))
            18 -> GeoNorthRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            19 -> GeoSouthLatitudeZone(planetModel, readDouble(input))
            20 -> GeoSouthRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            21 -> GeoWideDegenerateHorizontalLine(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            22 -> GeoWideLongitudeSlice(planetModel, readDouble(input), readDouble(input))
            23 -> GeoWideNorthRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            24 -> GeoWideRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            25 -> GeoWideSouthRectangle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            26 -> GeoWorld(planetModel)
            27 -> dXdYdZSolid(planetModel, readDouble(input), readDouble(input), readDouble(input))
            28 -> dXdYZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            29 -> dXYdZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            30 -> dXYZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            31 -> XdYdZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            32 -> XdYZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            33 -> XYdZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            34 -> StandardXYZSolid(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            35 -> PlanetModel(readDouble(input), readDouble(input))
            36 -> GeoDegeneratePath(planetModel, readPointArray(planetModel, input))
            37 -> GeoExactCircle(
                planetModel,
                readDouble(input),
                readDouble(input),
                readDouble(input),
                readDouble(input),
            )
            38 -> GeoS2Shape(
                planetModel,
                readObject(input) as? GeoPoint
                    ?: throw IllegalArgumentException("Expected GeoPoint in GeoS2Shape"),
                readObject(input) as? GeoPoint
                    ?: throw IllegalArgumentException("Expected GeoPoint in GeoS2Shape"),
                readObject(input) as? GeoPoint
                    ?: throw IllegalArgumentException("Expected GeoPoint in GeoS2Shape"),
                readObject(input) as? GeoPoint
                    ?: throw IllegalArgumentException("Expected GeoPoint in GeoS2Shape"),
            )
            else -> throw IllegalArgumentException("No standard object found for index: $code")
        }
    }
}

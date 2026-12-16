package com.oddlyclever.kucene.compat.lucene.codecs.perfield

import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesProducer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.Terms

/**
 * [PostingsFormat] delegating each indexed field to a per-field [PostingsFormat] with isolated
 * segment suffixes, matching Apache Lucene's
 * `org.apache.lucene.codecs.perfield.PerFieldPostingsFormat`.
 */
public abstract class PerFieldPostingsFormat protected constructor() : PostingsFormat(PER_FIELD_NAME) {
    /** Returns the [PostingsFormat] selected to encode [field]. */
    public abstract fun getPostingsFormatForField(field: String): PostingsFormat

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer =
        PerFieldFieldsConsumer(state)

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer =
        PerFieldFieldsProducer(state)

    private inner class PerFieldFieldsConsumer(
        private val writeState: SegmentWriteState,
    ) : FieldsConsumer() {
        private val formatToGroup = LinkedHashMap<String, FormatGroup>()
        private var suffixId = 0

        override fun write(fields: Fields, norms: NormsProducer?) {
            val grouped = LinkedHashMap<PostingsFormat, MutableList<String>>()
            for (field in fields) {
                val fmt = getPostingsFormatForField(field)
                grouped.getOrPut(fmt) { ArrayList() }.add(field)
            }
            for ((fmt, fieldNames) in grouped) {
                val formatName = fmt.getName()
                val suffix = formatToGroup[formatName]?.suffix ?: getSuffix(formatName, (suffixId++).toString())
                val group = formatToGroup.getOrPut(formatName) {
                    val subSuffix = getFullSegmentSuffix(writeState.segmentSuffix, suffix)
                    FormatGroup(fmt.fieldsConsumer(SegmentWriteState(writeState, subSuffix)), suffix)
                }
                val filteredFields = object : Fields() {
                    override fun iterator(): Iterator<String> = fieldNames.iterator()
                    override fun terms(field: String): Terms? =
                        if (field in fieldNames) fields.terms(field) else null
                    override fun size(): Int = fieldNames.size
                }
                group.consumer.write(filteredFields, norms)
            }
        }

        override fun close() {
            var first: Throwable? = null
            for (g in formatToGroup.values) {
                try {
                    g.consumer.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    private class FormatGroup(
        val consumer: FieldsConsumer,
        val suffix: String,
    )

    private inner class PerFieldFieldsProducer(
        readState: SegmentReadState,
    ) : FieldsProducer() {
        private val fieldsByName = LinkedHashMap<String, FieldsProducer>()
        private val producers = LinkedHashSet<FieldsProducer>()

        init {
            val bySuffix = LinkedHashMap<String, FieldsProducer>()
            for (fi in readState.fieldInfos) {
                val fmtName = fi.attributes[PER_FIELD_FORMAT_KEY] ?: continue
                val suffix = fi.attributes[PER_FIELD_SUFFIX_KEY] ?: continue
                val key = "$fmtName::$suffix"
                val producer = bySuffix.getOrPut(key) {
                    val fmt = forName(fmtName)
                    val fullSuffix = getFullSegmentSuffix(readState.segmentSuffix, suffix)
                    fmt.fieldsProducer(SegmentReadState(readState, fullSuffix)).also { producers.add(it) }
                }
                fieldsByName[fi.name] = producer
            }
        }

        override fun iterator(): Iterator<String> = fieldsByName.keys.iterator()

        override fun terms(field: String): Terms? = fieldsByName[field]?.terms(field)

        override fun size(): Int = fieldsByName.size

        override fun checkIntegrity() {
            for (p in producers) p.checkIntegrity()
        }

        override fun close() {
            var first: Throwable? = null
            for (p in producers) {
                try {
                    p.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    public companion object {
        /** Codec SPI identifier for per-field postings dispatch (`"PerField40"`). */
        public const val PER_FIELD_NAME: String = "PerField40"

        /** [FieldInfo.attributes] key storing the selected postings format name. */
        public const val PER_FIELD_FORMAT_KEY: String = "PerFieldPostingsFormat.format"

        /** [FieldInfo.attributes] key storing the disambiguating file suffix. */
        public const val PER_FIELD_SUFFIX_KEY: String = "PerFieldPostingsFormat.suffix"

        /** Combines [formatName] and numeric [suffix] into a per-format suffix segment tag. */
        public fun getSuffix(formatName: String, suffix: String): String = "${formatName}_$suffix"

        /** Appends [outerSegmentSuffix] onto [segmentSuffix] when non-empty. */
        public fun getFullSegmentSuffix(outerSegmentSuffix: String, segmentSuffix: String): String =
            if (outerSegmentSuffix.isEmpty()) segmentSuffix else "${outerSegmentSuffix}_$segmentSuffix"
    }
}

/**
 * [DocValuesFormat] delegating each doc-values field to a per-field [DocValuesFormat], matching
 * Apache Lucene's `org.apache.lucene.codecs.perfield.PerFieldDocValuesFormat`.
 */
public abstract class PerFieldDocValuesFormat protected constructor() : DocValuesFormat(PER_FIELD_NAME) {
    /** Returns the [DocValuesFormat] selected to encode [field]. */
    public abstract fun getDocValuesFormatForField(field: String): DocValuesFormat

    override fun fieldsConsumer(state: SegmentWriteState): DocValuesConsumer =
        PerFieldDVConsumer(state)

    override fun fieldsProducer(state: SegmentReadState): DocValuesProducer =
        PerFieldDVProducer(state)

    private inner class PerFieldDVConsumer(
        private val writeState: SegmentWriteState,
    ) : DocValuesConsumer() {
        private val consumers = LinkedHashMap<String, DocValuesConsumer>()
        private var nextSuffix = 0

        private fun consumerFor(field: FieldInfo): DocValuesConsumer {
            val fmt = getDocValuesFormatForField(field.name)
            return consumers.getOrPut(fmt.getName()) {
                val suffix = getSuffix(fmt.getName(), (nextSuffix++).toString())
                val full = getFullSegmentSuffix(writeState.segmentSuffix, suffix)
                fmt.fieldsConsumer(SegmentWriteState(writeState, full))
            }
        }

        override fun addNumericField(field: FieldInfo, valuesProducer: DocValuesProducer): Unit =
            consumerFor(field).addNumericField(field, valuesProducer)

        override fun addBinaryField(field: FieldInfo, valuesProducer: DocValuesProducer): Unit =
            consumerFor(field).addBinaryField(field, valuesProducer)

        override fun addSortedField(field: FieldInfo, valuesProducer: DocValuesProducer): Unit =
            consumerFor(field).addSortedField(field, valuesProducer)

        override fun addSortedNumericField(field: FieldInfo, valuesProducer: DocValuesProducer): Unit =
            consumerFor(field).addSortedNumericField(field, valuesProducer)

        override fun addSortedSetField(field: FieldInfo, valuesProducer: DocValuesProducer): Unit =
            consumerFor(field).addSortedSetField(field, valuesProducer)

        override fun close() {
            var first: Throwable? = null
            for (c in consumers.values) {
                try {
                    c.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    private inner class PerFieldDVProducer(
        readState: SegmentReadState,
    ) : DocValuesProducer() {
        private val byField = LinkedHashMap<String, DocValuesProducer>()
        private val producers = LinkedHashSet<DocValuesProducer>()

        init {
            val bySuffix = LinkedHashMap<String, DocValuesProducer>()
            for (fi in readState.fieldInfos) {
                val fmtName = fi.attributes[PER_FIELD_FORMAT_KEY] ?: continue
                val suffix = fi.attributes[PER_FIELD_SUFFIX_KEY] ?: continue
                val key = "$fmtName::$suffix"
                val producer = bySuffix.getOrPut(key) {
                    val fmt = forName(fmtName)
                    val full = getFullSegmentSuffix(readState.segmentSuffix, suffix)
                    fmt.fieldsProducer(SegmentReadState(readState, full)).also { producers.add(it) }
                }
                byField[fi.name] = producer
            }
        }

        override fun getNumeric(field: FieldInfo): NumericDocValues? = byField[field.name]?.getNumeric(field)
        override fun getBinary(field: FieldInfo): BinaryDocValues? = byField[field.name]?.getBinary(field)
        override fun getSorted(field: FieldInfo): SortedDocValues? = byField[field.name]?.getSorted(field)
        override fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? = byField[field.name]?.getSortedNumeric(field)
        override fun getSortedSet(field: FieldInfo): SortedSetDocValues? = byField[field.name]?.getSortedSet(field)
        override fun checkIntegrity() {
            for (p in producers) p.checkIntegrity()
        }
        override fun close() {
            var first: Throwable? = null
            for (p in producers) {
                try {
                    p.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    public companion object {
        /** Codec SPI identifier for per-field doc-values dispatch (`"PerFieldDV40"`). */
        public const val PER_FIELD_NAME: String = "PerFieldDV40"

        /** [FieldInfo.attributes] key storing the selected doc-values format name. */
        public const val PER_FIELD_FORMAT_KEY: String = "PerFieldDocValuesFormat.format"

        /** [FieldInfo.attributes] key storing the disambiguating file suffix. */
        public const val PER_FIELD_SUFFIX_KEY: String = "PerFieldDocValuesFormat.suffix"

        /** Combines [formatName] and numeric [suffix] into a per-format suffix segment tag. */
        public fun getSuffix(formatName: String, suffix: String): String = "${formatName}_$suffix"

        /** Appends [outerSegmentSuffix] onto [segmentSuffix] when non-empty. */
        public fun getFullSegmentSuffix(outerSegmentSuffix: String, segmentSuffix: String): String =
            if (outerSegmentSuffix.isEmpty()) segmentSuffix else "${outerSegmentSuffix}_$segmentSuffix"
    }
}

/**
 * [KnnVectorsFormat] delegating each vector field to a per-field [KnnVectorsFormat], matching Apache
 * Lucene's `org.apache.lucene.codecs.perfield.PerFieldKnnVectorsFormat`.
 */
public abstract class PerFieldKnnVectorsFormat protected constructor() : KnnVectorsFormat(PER_FIELD_NAME) {
    /** Returns the [KnnVectorsFormat] selected to encode [field]. */
    public abstract fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat

    override fun getMaxDimensions(fieldName: String): Int =
        getKnnVectorsFormatForField(fieldName).getMaxDimensions(fieldName)

    override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter =
        PerFieldVectorsWriter(state)

    override fun fieldsReader(state: SegmentReadState): KnnVectorsReader =
        FieldsReader(state)

    private inner class PerFieldVectorsWriter(
        private val writeState: SegmentWriteState,
    ) : KnnVectorsWriter() {
        private val writers = LinkedHashMap<String, KnnVectorsWriter>()
        private var nextSuffix = 0

        private fun writerFor(field: FieldInfo): KnnVectorsWriter {
            val fmt = getKnnVectorsFormatForField(field.name)
            return writers.getOrPut(fmt.getName()) {
                val suffix = getSuffix(fmt.getName(), (nextSuffix++).toString())
                val full = getFullSegmentSuffix(writeState.segmentSuffix, suffix)
                fmt.fieldsWriter(SegmentWriteState(writeState, full))
            }
        }

        override fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*> =
            writerFor(fieldInfo).addField(fieldInfo)

        override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
            for (w in writers.values) w.flush(maxDoc, sortMap)
        }

        override fun mergeOneField(fieldInfo: FieldInfo, mergeState: MergeState) {
            writerFor(fieldInfo).mergeOneField(fieldInfo, mergeState)
        }

        override fun finish() {
            for (w in writers.values) w.finish()
        }

        override fun ramBytesUsed(): Long = writers.values.sumOf { it.ramBytesUsed() }

        override fun close() {
            var first: Throwable? = null
            for (w in writers.values) {
                try {
                    w.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    /**
     * Per-field dispatching [KnnVectorsReader] delegating each vector field to the codec reader
     * recorded in [FieldInfo.attributes], matching Lucene's `PerFieldKnnVectorsFormat.FieldsReader`.
     */
    public inner class FieldsReader(
        readState: SegmentReadState,
    ) : KnnVectorsReader() {
        private val byField = LinkedHashMap<String, KnnVectorsReader>()
        private val readers = LinkedHashSet<KnnVectorsReader>()

        init {
            val bySuffix = LinkedHashMap<String, KnnVectorsReader>()
            for (fi in readState.fieldInfos) {
                val fmtName = fi.attributes[PER_FIELD_FORMAT_KEY] ?: continue
                val suffix = fi.attributes[PER_FIELD_SUFFIX_KEY] ?: continue
                val key = "$fmtName::$suffix"
                val reader = bySuffix.getOrPut(key) {
                    val fmt = forName(fmtName)
                    val full = getFullSegmentSuffix(readState.segmentSuffix, suffix)
                    fmt.fieldsReader(SegmentReadState(readState, full)).also { readers.add(it) }
                }
                byField[fi.name] = reader
            }
        }

        /** Returns the delegating [KnnVectorsReader] for [field], or `null` if absent. */
        public fun getFieldReader(field: String): KnnVectorsReader? = byField[field]

        override fun checkIntegrity() {
            for (r in readers) r.checkIntegrity()
        }

        override fun getFloatVectorValues(field: String): FloatVectorValues? =
            byField[field]?.getFloatVectorValues(field)

        override fun getByteVectorValues(field: String): ByteVectorValues? =
            byField[field]?.getByteVectorValues(field)

        override fun getFloat16VectorValues(field: String): Float16VectorValues? =
            byField[field]?.getFloat16VectorValues(field)

        override fun getVectorCount(fieldInfo: FieldInfo): Int =
            byField[fieldInfo.name]?.getVectorCount(fieldInfo) ?: 0

        override fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long>? =
            byField[fieldInfo.name]?.getOffHeapByteSize(fieldInfo)

        override fun search(
            field: String,
            target: FloatArray,
            acceptDocs: Bits?,
            collect: (docId: Int, score: Float) -> Boolean,
        ) {
            byField[field]?.search(field, target, acceptDocs, collect)
        }

        override fun search(
            field: String,
            target: ByteArray,
            acceptDocs: Bits?,
            collect: (docId: Int, score: Float) -> Boolean,
        ) {
            byField[field]?.search(field, target, acceptDocs, collect)
        }

        override fun search(
            field: String,
            target: ShortArray,
            acceptDocs: Bits?,
            collect: (docId: Int, score: Float) -> Boolean,
        ) {
            byField[field]?.search(field, target, acceptDocs, collect)
        }

        override fun finishMerge() {
            for (r in readers) r.finishMerge()
        }

        override fun close() {
            var first: Throwable? = null
            for (r in readers) {
                try {
                    r.close()
                } catch (t: Throwable) {
                    if (first == null) first = t else first.addSuppressed(t)
                }
            }
            if (first != null) throw first
        }
    }

    public companion object {
        /** Codec SPI identifier for per-field kNN vectors dispatch (`"PerFieldKnnVectorsFormat"`). */
        public const val PER_FIELD_NAME: String = "PerFieldKnnVectorsFormat"

        /** [FieldInfo.attributes] key storing the selected kNN vectors format name. */
        public const val PER_FIELD_FORMAT_KEY: String = "PerFieldKnnVectorsFormat.format"

        /** [FieldInfo.attributes] key storing the disambiguating file suffix. */
        public const val PER_FIELD_SUFFIX_KEY: String = "PerFieldKnnVectorsFormat.suffix"

        /** Combines [formatName] and numeric [suffix] into a per-format suffix segment tag. */
        public fun getSuffix(formatName: String, suffix: String): String = "${formatName}_$suffix"

        /** Appends [outerSegmentSuffix] onto [segmentSuffix] when non-empty. */
        public fun getFullSegmentSuffix(outerSegmentSuffix: String, segmentSuffix: String): String =
            if (outerSegmentSuffix.isEmpty()) segmentSuffix else "${outerSegmentSuffix}_$segmentSuffix"
    }
}

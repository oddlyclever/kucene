package com.oddlyclever.kucene.compat.lucene.codecs.bloom

import com.oddlyclever.kucene.compat.lucene.BloomFilterCodec
import com.oddlyclever.kucene.compat.lucene.BloomFilterFactory
import com.oddlyclever.kucene.compat.lucene.BloomFilteredTerms
import com.oddlyclever.kucene.compat.lucene.DefaultBloomFilterFactory
import com.oddlyclever.kucene.compat.lucene.FuzzySet
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import kotlin.jvm.JvmOverloads

/**
 * Delegating [PostingsFormat] adding per-field `.blm` [FuzzySet] Bloom filters for fast negative
 * `seekExact` short-circuiting while delegating all postings storage to [delegatePostingsFormat]
 * (or, on read, resolving the delegate name recorded in `.blm` via [PostingsFormat.forName]),
 * matching Apache Lucene's `org.apache.lucene.codecs.bloom.BloomFilteringPostingsFormat`.
 */
public class BloomFilteringPostingsFormat @JvmOverloads constructor(
    private val delegatePostingsFormat: PostingsFormat? = null,
    private val bloomFilterFactory: BloomFilterFactory = DefaultBloomFilterFactory(),
) : PostingsFormat(BLOOM_CODEC_NAME) {

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val delegate = delegatePostingsFormat ?: throw UnsupportedOperationException(
            "Error - ${this::class.simpleName} has been constructed without a choice of PostingsFormat",
        )
        val delegateConsumer = delegate.fieldsConsumer(state)
        return BloomFilteredFieldsConsumer(delegate, delegateConsumer, state)
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val bloomData = BloomFilterCodec.read(
            directory = state.directory,
            segmentName = state.segmentInfo.name,
            segmentId = state.segmentInfo.id,
            fieldInfos = state.fieldInfos,
            segmentSuffix = state.segmentSuffix,
        )
        val delegate = delegatePostingsFormat ?: PostingsFormat.forName(bloomData.delegatePostingsFormatName)
        val delegateProducer = delegate.fieldsProducer(state)
        return object : FieldsProducer() {
            override fun iterator(): Iterator<String> = delegateProducer.iterator()

            override fun terms(field: String): Terms? {
                val base = delegateProducer.terms(field) ?: return null
                val filter = bloomData.filtersByFieldName[field] ?: return base
                return BloomFilteredTerms(base, filter)
            }

            override fun size(): Int = delegateProducer.size()

            override fun checkIntegrity() {
                delegateProducer.checkIntegrity()
            }

            override fun close() {
                delegateProducer.close()
            }

            override fun toString(): String =
                "BloomFilteredFieldsProducer(fields=${bloomData.filtersByFieldName.size},delegate=$delegateProducer)"
        }
    }

    private inner class BloomFilteredFieldsConsumer(
        private val delegate: PostingsFormat,
        private val delegateConsumer: FieldsConsumer,
        private val state: SegmentWriteState,
    ) : FieldsConsumer() {
        private val bloomFilters = LinkedHashMap<String, FuzzySet>()
        private var closed = false

        override fun write(fields: Fields, norms: NormsProducer?) {
            delegateConsumer.write(fields, norms)
            val maxDoc = state.segmentInfo.maxDoc
            for (fieldName in fields) {
                val terms = fields.terms(fieldName) ?: continue
                val fieldInfo = state.fieldInfos.fieldInfo(fieldName) ?: continue
                val te = terms.iterator()
                var bloomFilter: FuzzySet? = null
                while (true) {
                    if (te.next() == null) break
                    if (bloomFilter == null) {
                        bloomFilter = bloomFilterFactory.getSetForField(maxDoc, fieldInfo)
                        if (bloomFilter == null) break
                        bloomFilters[fieldName] = bloomFilter
                    }
                    val pe = te.postings(PostingsEnum.NONE)
                    if (pe.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                        bloomFilter.addValue(BytesRef(te.termBytes()))
                    }
                }
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            delegateConsumer.close()
            val nonSaturatedBlooms = LinkedHashMap<String, FuzzySet>()
            for ((fieldName, bloomFilter) in bloomFilters) {
                val info = state.fieldInfos.fieldInfo(fieldName) ?: continue
                if (!bloomFilterFactory.isSaturated(bloomFilter, info)) {
                    val rightSized = bloomFilterFactory.downsize(info, bloomFilter) ?: bloomFilter
                    nonSaturatedBlooms[fieldName] = rightSized
                }
            }
            BloomFilterCodec.write(
                directory = state.directory,
                segmentName = state.segmentInfo.name,
                segmentId = state.segmentInfo.id,
                fieldInfos = state.fieldInfos,
                delegatePostingsFormatName = delegate.getName(),
                filtersByFieldName = nonSaturatedBlooms,
                segmentSuffix = state.segmentSuffix,
            )
            bloomFilters.clear()
        }
    }

    override fun toString(): String = "BloomFilteringPostingsFormat($delegatePostingsFormat)"

    public companion object {
        /** Codec header name (`"BloomFilter"`). */
        public const val BLOOM_CODEC_NAME: String = BloomFilterCodec.BLOOM_CODEC_NAME

        /** Earliest supported `.blm` format version (`3`). */
        public const val VERSION_START: Int = BloomFilterCodec.VERSION_START

        /** Current `.blm` format version (`3`). */
        public const val VERSION_CURRENT: Int = BloomFilterCodec.VERSION_CURRENT

        internal const val BLOOM_EXTENSION: String = BloomFilterCodec.BLOOM_EXTENSION
    }
}

package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene10.TermLookup
import com.oddlyclever.kucene.compat.lucene10.TermPostings
import com.oddlyclever.kucene.compat.lucene10.TermHit
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.Terms

/**
 * [TermLookup] backed by a Lucene 8.x `Lucene40BlockTreeTermsReader`.
 */
internal class BlockTree40Lookup(
    private val readers: Map<Pair<String, String>, Lucene40BlockTreeTermsReader>,
) : TermLookup {
    constructor(reader: Lucene40BlockTreeTermsReader) : this(mapOf(("" to "") to reader))

    private fun readerFor(field: String): Lucene40BlockTreeTermsReader? =
        readers.values.firstOrNull { it.terms(field) != null }

    override fun stats(field: String): Pair<Int, Long>? =
        readerFor(field)?.terms(field)?.let { it.docCount() to it.sumTotalTermFreq() }

    override fun lookup(field: FieldInfo, term: ByteArray): TermHit? {
        val terms = readerFor(field.name)?.terms(field.name) ?: return null
        val te = terms.iterator()
        if (!te.seekExactBytes(term)) return null
        val hasFreqs = field.indexOptions.hasFreqs
        val pe = te.postings(if (hasFreqs) PostingsEnum.FREQS else PostingsEnum.NONE)
        val docs = ArrayList<Int>()
        val freqs = ArrayList<Int>()
        while (true) {
            val doc = pe.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            docs += doc
            if (hasFreqs) freqs += pe.freq()
        }
        return TermHit(
            docFreq = te.docFreq(),
            postings = TermPostings(
                docs = docs.toIntArray(),
                freqs = if (hasFreqs) freqs.toIntArray() else null,
                positions = null,
                startOffsets = null,
                endOffsets = null,
                payloads = null,
            ),
        )
    }

    override fun allTerms(field: FieldInfo): List<Pair<ByteArray, TermPostings>> {
        val terms = readerFor(field.name)?.terms(field.name) ?: return emptyList()
        val hasFreqs = field.indexOptions.hasFreqs
        val hasPositions = field.indexOptions.hasPositions
        val hasOffsets = field.indexOptions.hasOffsets
        val hasPayloads = field.storePayloads && hasPositions
        val flags = when {
            hasOffsets || hasPayloads -> PostingsEnum.ALL
            hasPositions -> PostingsEnum.POSITIONS
            hasFreqs -> PostingsEnum.FREQS
            else -> PostingsEnum.NONE
        }
        val out = ArrayList<Pair<ByteArray, TermPostings>>()
        val te = terms.iterator()
        while (te.nextBytes() != null) {
            val pe = te.postings(flags)
            val docs = ArrayList<Int>()
            val freqs = ArrayList<Int>()
            val positions = ArrayList<Int>()
            val starts = ArrayList<Int>()
            val ends = ArrayList<Int>()
            val payloads = ArrayList<ByteArray?>()
            while (true) {
                val doc = pe.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                docs += doc
                if (hasFreqs) {
                    val freq = pe.freq()
                    freqs += freq
                    if (hasPositions) {
                        repeat(freq) {
                            positions += pe.nextPosition()
                            if (hasOffsets) {
                                starts += pe.startOffset()
                                ends += pe.endOffset()
                            }
                            if (hasPayloads) payloads += pe.payload()?.takeIf { it.isNotEmpty() }
                        }
                    }
                }
            }
            out += te.termBytes() to TermPostings(
                docs = docs.toIntArray(),
                freqs = if (hasFreqs) freqs.toIntArray() else null,
                positions = if (hasPositions) positions.toIntArray() else null,
                startOffsets = if (hasOffsets) starts.toIntArray() else null,
                endOffsets = if (hasOffsets) ends.toIntArray() else null,
                payloads = if (hasPayloads) payloads else null,
            )
        }
        return out
    }

    override fun storeTerms(field: FieldInfo): Terms? = readerFor(field.name)?.terms(field.name)

    override fun close() {
        var firstErr: Throwable? = null
        for (reader in readers.values) {
            try {
                reader.close()
            } catch (t: Throwable) {
                if (firstErr == null) firstErr = t else firstErr.addSuppressed(t)
            }
        }
        if (firstErr != null) throw firstErr
    }
}

/**
 * Entry point for opening Lucene 8.x BlockTree + postings dictionaries (`Lucene80` through `Lucene87`).
 */
internal object Lucene8xTerms {
    /**
     * Opens the Lucene 8.x terms dictionary and postings reader(s) for [si] in [dir], selecting
     * `Lucene50PostingsReader` for `Lucene80` segments and `Lucene84PostingsReader` for newer 8.x
     * codecs, grouped by `PerFieldPostingsFormat` attributes when present.
     */
    fun open(dir: Directory, si: SegmentInfo, fieldInfos: FieldInfos): TermLookup {
        val defaultFormat = if (si.codecName == "Lucene80") "Lucene50" else "Lucene84"
        val groups = fieldInfos.filter { it.indexOptions != IndexOptions.None }.groupBy { f ->
            val format = f.attributes["PerFieldPostingsFormat.format"] ?: defaultFormat
            val suffix = f.attributes["PerFieldPostingsFormat.suffix"] ?: "0"
            format to suffix
        }
        if (groups.isEmpty()) {
            return BlockTree40Lookup(emptyMap())
        }
        val opened = LinkedHashMap<Pair<String, String>, Lucene40BlockTreeTermsReader>()
        try {
            for ((key, _) in groups) {
                val (format, suffix) = key
                val segSuffix = if (suffix.isEmpty()) "" else "${format}_$suffix"
                val postings = when (format) {
                    "Lucene50" -> Lucene50PostingsReader(dir, si, fieldInfos, segSuffix)
                    else -> Lucene84PostingsReader(dir, si, fieldInfos, segSuffix)
                }
                opened[key] = Lucene40BlockTreeTermsReader(dir, si, fieldInfos, postings, segSuffix)
            }
            return BlockTree40Lookup(opened)
        } catch (t: Throwable) {
            for (r in opened.values) {
                try { r.close() } catch (s: Throwable) { t.addSuppressed(s) }
            }
            throw t
        }
    }
}

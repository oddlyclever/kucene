package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.compat.lucene.LiveDocs
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Snapshot [IndexReader] over the latest committed `segments_N` of a native index directory.
 *
 * Each committed segment is opened through [NativeCodecRegistry] according to its stored codec name,
 * and paired with its generational `.liv` tombstone bitset when deletions exist.
 */
public class NativeIndexReader private constructor(
    public val segmentInfos: SegmentInfos,
    private val leafReaders: List<LeafReader>,
) : IndexReader() {
    private val contexts: List<LeafReaderContext> = buildList(leafReaders.size) {
        var docBase = 0
        for (i in leafReaders.indices) {
            val r = leafReaders[i]
            add(LeafReaderContext(r, i, docBase))
            docBase += r.maxDoc
        }
    }
    private var closed = false

    /** Commit generation of `segments_N` opened by this reader snapshot. */
    public val generation: Long get() = segmentInfos.generation

    /** User metadata map stored in the commit point. */
    public val userData: Map<String, String> get() = segmentInfos.userData

    override fun leaves(): List<LeafReaderContext> = contexts

    override fun doClose() {
        if (closed) return
        closed = true
        var firstErr: Throwable? = null
        for (leaf in leafReaders) {
            try {
                leaf.close()
            } catch (t: Throwable) {
                if (firstErr == null) firstErr = t else firstErr.addSuppressed(t)
            }
        }
        if (firstErr != null) throw firstErr
    }

    public companion object {
        /** Opens the latest committed snapshot in [directory] using [registry]. */
        public fun open(directory: Directory, registry: NativeCodecRegistry): NativeIndexReader {
            val infos = SegmentInfos.readLatestCommit(
                directory,
                registry.segmentInfoReader,
                maxFormat = SegmentInfos.VERSION_10_6,
            )
            val leaves = ArrayList<LeafReader>(infos.segments.size)
            var ok = false
            try {
                for (commit in infos.segments) {
                    val liveBits: Bits? = if (commit.delGen != -1L) {
                        val liveDocs = Lucene90LiveDocsFormat.read(directory, commit)
                        LiveDocsBitsAdapter(liveDocs)
                    } else {
                        null
                    }
                    val codec = registry.codecFor(commit.info.codecName)
                    leaves += codec.openLeafReader(directory, commit, liveBits)
                }
                ok = true
                return NativeIndexReader(infos, leaves)
            } finally {
                if (!ok) {
                    for (leaf in leaves) runCatching { leaf.close() }
                }
            }
        }
    }
}

internal class LiveDocsBitsAdapter(private val liveDocs: LiveDocs) : Bits {
    override val length: Int get() = liveDocs.maxDoc
    override fun get(index: Int): Boolean = liveDocs.isLive(index)
}

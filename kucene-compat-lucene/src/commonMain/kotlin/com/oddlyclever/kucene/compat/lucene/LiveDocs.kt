package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory

/**
 * Which documents of a segment are still live, one bit per document, set for live.
 *
 * @property maxDoc the number of documents the bits cover.
 */
public class LiveDocs(public val maxDoc: Int, internal val words: LongArray = LongArray(wordCount(maxDoc)) { -1L }) {
    init {
        require(words.size == wordCount(maxDoc)) { "Expected ${wordCount(maxDoc)} words for $maxDoc docs" }
        val tailBits = maxDoc and 63
        if (tailBits != 0) words[words.size - 1] = words[words.size - 1] and ((1L shl tailBits) - 1)
    }

    /** Returns whether [doc] is live. */
    public fun isLive(doc: Int): Boolean {
        require(doc in 0 until maxDoc) { "doc $doc out of range 0..<$maxDoc" }
        return words[doc ushr 6] and (1L shl (doc and 63)) != 0L
    }

    /** Marks [doc] deleted. */
    public fun delete(doc: Int) {
        require(doc in 0 until maxDoc) { "doc $doc out of range 0..<$maxDoc" }
        words[doc ushr 6] = words[doc ushr 6] and (1L shl (doc and 63)).inv()
    }

    /** Number of deleted documents. */
    public val deletedCount: Int get() = maxDoc - words.sumOf { it.countOneBits() }

    internal companion object {
        fun wordCount(bits: Int): Int = (bits + 63) ushr 6
    }
}

/**
 * The `.liv` live-docs format used by Lucene 9.x and 10.x, byte-compatible with Lucene's
 * `Lucene90LiveDocsFormat`: a header, the live bits as little-endian longs, and a footer.
 */
public object Lucene90LiveDocsFormat {
    /** File extension of a live-docs file. */
    public const val EXTENSION: String = "liv"

    internal const val CODEC_NAME = "Lucene90LiveDocs"
    internal const val VERSION_CURRENT = 0

    /**
     * Reads the live docs of [commit] at its current deletion generation.
     *
     * @throws IllegalArgumentException if the segment has no deletions.
     * @throws CorruptIndexException if the file is damaged or its deletions disagree with the commit.
     */
    public fun read(dir: Directory, commit: SegmentCommitInfo): LiveDocs {
        require(commit.delGen != -1L) { "Segment ${commit.info.name} has no deletions" }
        val name = IndexFileNames.fileNameFromGeneration(commit.info.name, EXTENSION, commit.delGen)!!
        val maxDoc = commit.info.maxDoc
        dir.openChecksumInput(name).use { input ->
            CodecUtil.checkIndexHeader(input, CODEC_NAME, VERSION_CURRENT, VERSION_CURRENT, commit.info.id, commit.delGen.toString(36))
            val words = LongArray(LiveDocs.wordCount(maxDoc)) { input.readLong() }
            val liveDocs = LiveDocs(maxDoc, words)
            if (liveDocs.deletedCount != commit.delCount) {
                throw CorruptIndexException("bits.deleted=${liveDocs.deletedCount} info.delcount=${commit.delCount}")
            }
            CodecUtil.checkFooter(input)
            return liveDocs
        }
    }

    /**
     * Writes [liveDocs] as deletion generation [generation] of [segment], and returns the file name.
     * The caller records the generation and deleted count in the next commit.
     */
    public fun write(dir: Directory, segment: SegmentInfo, liveDocs: LiveDocs, generation: Long): String {
        require(liveDocs.maxDoc == segment.maxDoc) { "Live docs cover ${liveDocs.maxDoc} docs, segment has ${segment.maxDoc}" }
        require(generation > 0) { "Deletion generations start at 1" }
        val name = IndexFileNames.fileNameFromGeneration(segment.name, EXTENSION, generation)!!
        dir.createOutput(name).use { out ->
            CodecUtil.writeIndexHeader(out, CODEC_NAME, VERSION_CURRENT, segment.id, generation.toString(36))
            for (word in liveDocs.words) out.writeLong(word)
            CodecUtil.writeFooter(out)
        }
        return name
    }
}

/**
 * Lucene's `Lucene50LiveDocsFormat` (read-only), the `.liv` format of every Lucene 8.x codec: the same bit set
 * as [Lucene90LiveDocsFormat] under another codec name, with big-endian words.
 */
public object Lucene50LiveDocsFormat {
    internal const val CODEC_NAME = "Lucene50LiveDocs"

    /**
     * Reads [commit]'s deletions of its current generation.
     *
     * @throws CorruptIndexException if the file is damaged or its deleted count differs from the commit's.
     */
    public fun read(dir: Directory, commit: SegmentCommitInfo): LiveDocs {
        require(commit.delGen != -1L) { "Segment ${commit.info.name} has no deletions" }
        val name = IndexFileNames.fileNameFromGeneration(commit.info.name, "liv", commit.delGen)!!
        val maxDoc = commit.info.maxDoc
        dir.openChecksumInput(name).use { input ->
            CodecUtil.checkIndexHeader(input, CODEC_NAME, 0, 0, commit.info.id, commit.delGen.toString(36))
            val words = LongArray(LiveDocs.wordCount(maxDoc)) { input.readBELong() }
            val liveDocs = LiveDocs(maxDoc, words)
            if (liveDocs.deletedCount != commit.delCount) {
                throw CorruptIndexException("bits.deleted=${liveDocs.deletedCount} info.delcount=${commit.delCount}")
            }
            CodecUtil.checkFooter(input)
            return liveDocs
        }
    }
}

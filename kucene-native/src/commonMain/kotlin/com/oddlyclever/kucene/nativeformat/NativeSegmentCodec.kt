package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.SegmentCodec
import com.oddlyclever.kucene.store.index.SegmentWriteData

/**
 * Versioned native segment codec contract implemented by format version modules (e.g., `:kucene-native-v1`).
 */
public interface NativeSegmentCodec : SegmentCodec {
    /** Container/format version written by this codec (e.g., `1` for `KuceneNative1`). */
    public val formatVersion: Int

    /** Reads the `.si` metadata section from the segment named [segmentName] inside [directory]. */
    public fun readSegmentInfo(directory: Directory, segmentName: String, segmentId: ByteArray): ApacheSegmentInfo

    /**
     * Writes an immutable native segment container from [data], with its points and doc values from [values], into
     * [directory] and returns its [SegmentCommitInfo] ready for `SegmentInfos`.
     *
     * A codec stores everything it is given or throws [IllegalArgumentException] before it writes anything.
     */
    public fun writeNativeSegment(
        directory: Directory,
        data: SegmentWriteData,
        values: NativeSegmentValues = NativeSegmentValues.NONE,
    ): SegmentCommitInfo

    /** Opens a [LeafReader] over [commit] with optional tombstone bitset [liveDocs]. */
    public fun openLeafReader(directory: Directory, commit: SegmentCommitInfo, liveDocs: Bits?): LeafReader
}

/**
 * Maps codec names stored in `segments_N` to their [NativeSegmentCodec] implementation so multiple
 * native format versions can coexist in the same index across upgrades.
 */
public class NativeCodecRegistry(codecs: List<NativeSegmentCodec>) {
    private val byName: Map<String, NativeSegmentCodec>

    init {
        require(codecs.isNotEmpty()) { "NativeCodecRegistry requires at least one codec" }
        val map = LinkedHashMap<String, NativeSegmentCodec>(codecs.size)
        for (codec in codecs) {
            require(map.put(codec.name, codec) == null) { "Duplicate codec name in registry: ${codec.name}" }
        }
        byName = map
    }

    /** [SegmentInfoReader] delegating each segment to its named [NativeSegmentCodec]. */
    public val segmentInfoReader: SegmentInfoReader = SegmentInfoReader { dir, codecName, segName, segId ->
        codecFor(codecName).readSegmentInfo(dir, segName, segId)
    }

    /** Returns the [NativeSegmentCodec] registered for [name], or throws [CorruptIndexException]. */
    public fun codecFor(name: String): NativeSegmentCodec =
        byName[name] ?: throw CorruptIndexException("Unsupported native codec: '$name'")
}

package com.oddlyclever.kucene.replicator.nrt

import com.oddlyclever.kucene.compat.lucene.SegmentInfos

/**
 * Holds incRef'd file level details for one point-in-time segment infos on the primary node, like Lucene's
 * `org.apache.lucene.replicator.nrt.CopyState`.
 *
 * @property files every file of the point, with its metadata.
 * @property version the segment infos version of the point.
 * @property gen the segment infos generation of the point.
 * @property infosBytes the segment infos, serialized.
 * @property completedMergeFiles files of merged segments the primary pre-copied that this point now uses.
 * @property primaryGen the generation of the primary that published the point.
 * @property infos the segment infos themselves, on the primary; replicas rebuild them from [infosBytes].
 */
public class CopyState(
    files: Map<String, FileMetaData>,
    public val version: Long,
    public val gen: Long,
    public val infosBytes: ByteArray,
    completedMergeFiles: Set<String>,
    public val primaryGen: Long,
    public val infos: SegmentInfos?,
) {
    public val files: Map<String, FileMetaData> = files.toMap()
    public val completedMergeFiles: Set<String> = completedMergeFiles.toSet()

    override fun toString(): String = "CopyState(version=$version)"
}

/**
 * The header, footer, length and checksum of one index file, which together identify it, like Lucene's
 * `org.apache.lucene.replicator.nrt.FileMetaData`.
 */
public class FileMetaData(
    public val header: ByteArray,
    public val footer: ByteArray,
    public val length: Long,
    public val checksum: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is FileMetaData && length == other.length && checksum == other.checksum &&
            header.contentEquals(other.header) && footer.contentEquals(other.footer)

    override fun hashCode(): Int = (31 * header.contentHashCode() + footer.contentHashCode()) * 31 + checksum.hashCode()

    override fun toString(): String = "FileMetaData(length=$length checksum=$checksum)"
}

/** A failure talking to another node, like Lucene's `org.apache.lucene.replicator.nrt.NodeCommunicationException`. */
public class NodeCommunicationException(`when`: String, cause: Throwable) : RuntimeException(`when`, cause)

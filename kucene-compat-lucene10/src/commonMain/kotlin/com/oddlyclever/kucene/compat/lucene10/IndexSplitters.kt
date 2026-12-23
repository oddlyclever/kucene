package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.Directory

/**
 * Inspects segments in a Lucene 10 index directory, removes segments from the commit, or copies
 * selected segments into another [Directory], matching Apache Lucene's
 * `org.apache.lucene.misc.index.IndexSplitter`.
 */
public class IndexSplitter(
    private val dir: Directory,
) {
    /** Summary metadata for one committed segment reported by [listSegments]. */
    public data class SegmentSummary(
        public val name: String,
        public val maxDoc: Int,
        public val delCount: Int,
        public val sizeInBytes: Long,
    )

    /** Latest committed [SegmentInfos] loaded from [dir]. */
    public val infos: SegmentInfos = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)

    /** Returns summary information (name, doc count, deletes, total byte size) for each segment. */
    public fun listSegments(): List<SegmentSummary> = infos.segments.map { sci ->
        val totalBytes = segmentFiles(sci).sumOf { file ->
            if (file in dir.listAll()) dir.fileLength(file) else 0L
        }
        SegmentSummary(
            name = sci.info.name,
            maxDoc = sci.info.maxDoc,
            delCount = sci.delCount,
            sizeInBytes = totalBytes,
        )
    }

    /** Removes [segmentNames] from the index commit metadata in [dir] and commits a new generation. */
    public fun remove(vararg segmentNames: String): Unit = remove(segmentNames.toList())

    /** Removes [segmentNames] from the index commit metadata in [dir] and commits a new generation. */
    public fun remove(segmentNames: Collection<String>) {
        if (segmentNames.isEmpty()) return
        val toRemove = segmentNames.toHashSet()
        infos.segments.removeAll { it.info.name in toRemove }
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
    }

    /** Copies the files belonging to [segmentNames] into [destDir] and writes a new commit. */
    public fun split(destDir: Directory, vararg segmentNames: String): Unit = split(destDir, segmentNames.toList())

    /** Copies the files belonging to [segmentNames] into [destDir] and writes a new commit. */
    public fun split(destDir: Directory, segmentNames: Collection<String>) {
        val destInfos = SegmentInfos(infos.indexCreatedVersionMajor).apply {
            counter = infos.counter
        }
        val available = infos.segments.associateBy { it.info.name }
        for (name in segmentNames) {
            val sci = available[name]
                ?: throw IllegalArgumentException("segment \"$name\" does not exist in index")
            for (fileName in segmentFiles(sci)) {
                copyFile(dir, destDir, fileName)
            }
            destInfos.segments.add(
                SegmentCommitInfo(
                    info = sci.info,
                    delCount = sci.delCount,
                    softDelCount = sci.softDelCount,
                    delGen = sci.delGen,
                    fieldInfosGen = sci.fieldInfosGen,
                    docValuesGen = sci.docValuesGen,
                    id = sci.id?.copyOf(),
                    fieldInfosFiles = sci.fieldInfosFiles.toSet(),
                    docValuesUpdatesFiles = sci.docValuesUpdatesFiles.mapValues { (_, v) -> v.toSet() },
                    docValuesOverlays = sci.docValuesOverlays.mapValues { (_, v) -> v.copyOf() },
                ),
            )
        }
        destInfos.commit(destDir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
    }

    private fun segmentFiles(sci: SegmentCommitInfo): Set<String> = buildSet {
        addAll(sci.info.files)
        add(IndexFileNames.segmentFileName(sci.info.name, "", "si"))
        if (sci.delGen > 0) {
            IndexFileNames.fileNameFromGeneration(sci.info.name, Lucene90LiveDocsFormat.EXTENSION, sci.delGen)
                ?.let { add(it) }
        }
        addAll(sci.fieldInfosFiles)
        sci.docValuesUpdatesFiles.values.forEach { addAll(it) }
    }

    private fun copyFile(srcDir: Directory, destDir: Directory, fileName: String) {
        srcDir.openInput(fileName).use { inp ->
            destDir.createOutput(fileName).use { out ->
                val buf = ByteArray(8192)
                var remaining = inp.length
                while (remaining > 0L) {
                    val chunk = minOf(buf.size.toLong(), remaining).toInt()
                    inp.readBytes(buf, 0, chunk)
                    out.writeBytes(buf, 0, chunk)
                    remaining -= chunk
                }
            }
        }
    }
}

/**
 * Splits one or more committed Lucene 10 source indexes into multiple equal parts (sequentially
 * or round-robin), matching Apache Lucene's `org.apache.lucene.misc.index.MultiPassIndexSplitter`.
 */
public object MultiPassIndexSplitter {
    /**
     * Splits [srcDir] across [outputs] (`outputs.size >= 2`), assigning documents sequentially when
     * [sequential] is `true` or round-robin otherwise.
     */
    public fun split(
        srcDir: Directory,
        outputs: List<Directory>,
        sequential: Boolean = false,
        configFactory: () -> Lucene10IndexWriterConfig = { Lucene10IndexWriterConfig() },
    ): Unit = split(listOf(srcDir), outputs, sequential, configFactory)

    /**
     * Splits committed segments from [srcDirs] across [outputs] (`outputs.size >= 2`), assigning
     * documents sequentially when [sequential] is `true` or round-robin otherwise.
     */
    public fun split(
        srcDirs: List<Directory>,
        outputs: List<Directory>,
        sequential: Boolean = false,
        configFactory: () -> Lucene10IndexWriterConfig = { Lucene10IndexWriterConfig() },
    ) {
        require(outputs.size >= 2) { "Invalid number of outputs: ${outputs.size} (must be >= 2)" }
        var totalLive = 0
        var maxDoc = 0
        val validDirs = ArrayList<Directory>()
        for (srcDir in srcDirs) {
            if (SegmentInfos.lastCommitGeneration(srcDir.listAll()) == -1L) continue
            val srcInfos = SegmentInfos.readLatestCommit(srcDir, Lucene104Codec.segmentInfoReader)
            validDirs += srcDir
            for (sci in srcInfos.segments) {
                totalLive += sci.info.maxDoc - sci.delCount
                maxDoc += sci.info.maxDoc
            }
        }
        require(totalLive >= 2) { "Not enough documents for splitting (numDocs=$totalLive)" }

        val numParts = outputs.size
        val partLen = maxDoc / numParts
        for (part in 0 until numParts) {
            Lucene10IndexWriter(outputs[part], configFactory()).use { writer ->
                writer.deleteAll()
                writer.addIndexesWithDocFilter(validDirs) { globalDocBase, localDoc ->
                    val globalDoc = globalDocBase + localDoc
                    if (sequential) {
                        val lo = partLen * part
                        val hi = lo + partLen
                        globalDoc >= lo && (part == numParts - 1 || globalDoc < hi)
                    } else {
                        (globalDoc + numParts - part) % numParts == 0
                    }
                }
                writer.commit()
            }
        }
    }
}

/**
 * Splits a committed Lucene 10 [input] index into two destination directories ([dir1] and [dir2])
 * either by primary-key boundary [Term] or by an explicit global document-ID set, matching Apache
 * Lucene's `org.apache.lucene.misc.index.PKIndexSplitter`.
 */
public class PKIndexSplitter private constructor(
    private val input: Directory,
    private val dir1: Directory,
    private val dir2: Directory,
    private val midTerm: Term?,
    private val docsInFirstIndex: Set<Int>?,
    private val config1: Lucene10IndexWriterConfig,
    private val config2: Lucene10IndexWriterConfig,
) {
    /**
     * Splits [input] by primary key: live documents with a term strictly less than [midTerm] (in
     * unsigned byte order) go to [dir1], and all remaining live documents go to [dir2].
     */
    public constructor(
        input: Directory,
        dir1: Directory,
        dir2: Directory,
        midTerm: Term,
        config1: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
        config2: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
    ) : this(input, dir1, dir2, midTerm, null, config1, config2)

    /**
     * Splits [input] by document set: live documents whose global doc ID is in [docsInFirstIndex]
     * go to [dir1], and all remaining live documents go to [dir2].
     */
    public constructor(
        input: Directory,
        dir1: Directory,
        dir2: Directory,
        docsInFirstIndex: Set<Int>,
        config1: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
        config2: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
    ) : this(input, dir1, dir2, null, docsInFirstIndex.toHashSet(), config1, config2)

    /** Executes the two-way split and commits both [dir1] and [dir2]. */
    public fun split() {
        val firstSet = docsInFirstIndex ?: resolveDocsBeforeMidTerm()
        writeSplit(dir1, config1) { globalBase, localDoc -> (globalBase + localDoc) in firstSet }
        writeSplit(dir2, config2) { globalBase, localDoc -> (globalBase + localDoc) !in firstSet }
    }

    private fun writeSplit(
        target: Directory,
        config: Lucene10IndexWriterConfig,
        filter: (globalDocBase: Int, localDoc: Int) -> Boolean,
    ) {
        Lucene10IndexWriter(target, config).use { writer ->
            writer.deleteAll()
            writer.addIndexesWithDocFilter(listOf(input), filter)
            writer.commit()
        }
    }

    private fun resolveDocsBeforeMidTerm(): Set<Int> {
        val term = requireNotNull(midTerm)
        val matched = HashSet<Int>()
        if (SegmentInfos.lastCommitGeneration(input.listAll()) == -1L) return matched
        val srcInfos = SegmentInfos.readLatestCommit(input, Lucene104Codec.segmentInfoReader)
        var base = 0
        for (sci in srcInfos.segments) {
            Lucene10IndexReader.openSegment(input, sci).use { seg ->
                val info = seg.fieldInfos[term.field]
                val segTerms = seg.terms
                if (info != null && info.indexOptions != IndexOptions.None && segTerms != null) {
                    val live = seg.liveDocs
                    for ((termBytes, postings) in segTerms.allTerms(info)) {
                        if (TrieWriter.compareUnsigned(termBytes, term.bytes) < 0) {
                            for (doc in postings.docs) {
                                if (live == null || live.isLive(doc)) {
                                    matched.add(base + doc)
                                }
                            }
                        }
                    }
                }
            }
            base += sci.info.maxDoc
        }
        return matched
    }
}

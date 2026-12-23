package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.codecs.Codec
import com.oddlyclever.kucene.compat.lucene.codecs.CompoundFormat
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.codecs.FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.NormsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PointsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.codecs.StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.FileNotFoundStoreException
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Human-readable plain-text index codec matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextCodec`.
 *
 * Intended for debugging, diagnostics, and format interoperability testing rather than production
 * performance.
 */
public class SimpleTextCodec : Codec(NAME) {
    private val postings: PostingsFormat = SimpleTextPostingsFormat()
    private val storedFields: StoredFieldsFormat = SimpleTextStoredFieldsFormat()
    private val segmentInfos: SegmentInfoFormat = SimpleTextSegmentInfoFormat()
    private val fieldInfosFmt: FieldInfosFormat = SimpleTextFieldInfosFormat()
    private val vectorsFmt: TermVectorsFormat = SimpleTextTermVectorsFormat()
    private val normsFmt: NormsFormat = SimpleTextNormsFormat()
    private val liveDocs: LiveDocsFormat = SimpleTextLiveDocsFormat()
    private val dvFormat: DocValuesFormat = SimpleTextDocValuesFormat()
    private val compoundFmt: CompoundFormat = SimpleTextCompoundFormat()
    private val pointsFmt: PointsFormat = SimpleTextPointsFormat()
    private val knnVectorsFmt: KnnVectorsFormat = SimpleTextKnnVectorsFormat()

    override fun postingsFormat(): PostingsFormat = postings
    override fun docValuesFormat(): DocValuesFormat = dvFormat
    override fun storedFieldsFormat(): StoredFieldsFormat = storedFields
    override fun termVectorsFormat(): TermVectorsFormat = vectorsFmt
    override fun fieldInfosFormat(): FieldInfosFormat = fieldInfosFmt
    override fun segmentInfoFormat(): SegmentInfoFormat = segmentInfos
    override fun normsFormat(): NormsFormat = normsFmt
    override fun liveDocsFormat(): LiveDocsFormat = liveDocs
    override fun compoundFormat(): CompoundFormat = compoundFmt
    override fun pointsFormat(): PointsFormat = pointsFmt
    override fun knnVectorsFormat(): KnnVectorsFormat = knnVectorsFmt

    public companion object {
        /** Registered codec name (`"SimpleText"`). */
        public const val NAME: String = "SimpleText"
    }
}

/**
 * Plain-text `.scf` compound segment archive format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextCompoundFormat`.
 */
public open class SimpleTextCompoundFormat : CompoundFormat() {
    override fun getCompoundReader(dir: Directory, si: SegmentInfo): Directory {
        val dataFile = IndexFileNames.segmentFileName(si.name, "", DATA_EXTENSION)
        val input = dir.openInput(dataFile, IOContext.DEFAULT)
        return try {
            val trailerStart = input.length - TABLEPOS.size - OFFSET_WIDTH - 1L
            if (trailerStart < 0L) {
                throw CorruptIndexException("SimpleText compound trailer truncated in $dataFile")
            }
            input.seek(trailerStart)
            val trailerLine = SimpleTextUtil.readLine(input)
            val tablePosStr = SimpleTextUtil.stripPrefixString(trailerLine, TABLEPOS)
            val tablePos = tablePosStr.toLongOrNull()
                ?: throw CorruptIndexException("Cannot parse CFS trailer offset: '$tablePosStr'")

            input.seek(tablePos)
            val tocLine = SimpleTextUtil.readLine(input)
            val numEntries = SimpleTextUtil.stripPrefixString(tocLine, TABLE).toInt()
            val fileNames = ArrayList<String>(numEntries)
            val ranges = LinkedHashMap<String, Pair<Long, Long>>(numEntries)
            for (i in 0 until numEntries) {
                val rawName = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), TABLENAME)
                val mappedName = si.name + Lucene90CompoundFormat.stripSegmentName(rawName)
                val startOffset = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), TABLESTART).toLong()
                val endOffset = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), TABLEEND).toLong()
                fileNames.add(mappedName)
                ranges[mappedName] = startOffset to (endOffset - startOffset)
            }
            fileNames.sort()
            SimpleTextCompoundDirectory(input, fileNames, ranges)
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    override fun write(dir: Directory, si: SegmentInfo, context: IOContext) {
        val dataFile = IndexFileNames.segmentFileName(si.name, "", DATA_EXTENSION)
        val names = si.files.sorted()
        val startOffsets = LongArray(names.size)
        val endOffsets = LongArray(names.size)

        dir.createOutput(dataFile, context).use { out ->
            for (i in names.indices) {
                val fileName = names[i]
                SimpleTextUtil.writeLine(out, HEADER, fileName)
                startOffsets[i] = out.filePointer
                dir.openInput(fileName, IOContext.READONCE).use { inp ->
                    out.copyBytes(inp, inp.length)
                }
                endOffsets[i] = out.filePointer
            }
            val tocPos = out.filePointer
            SimpleTextUtil.writeLine(out, TABLE, names.size.toString())
            for (i in names.indices) {
                SimpleTextUtil.writeLine(out, TABLENAME, names[i])
                SimpleTextUtil.writeLine(out, TABLESTART, startOffsets[i].toString())
                SimpleTextUtil.writeLine(out, TABLEEND, endOffsets[i].toString())
            }
            SimpleTextUtil.writeLine(out, TABLEPOS, tocPos.toString().padStart(OFFSET_WIDTH, '0'))
        }
    }

    private class SimpleTextCompoundDirectory(
        private val handle: IndexInput,
        private val sortedNames: List<String>,
        private val ranges: Map<String, Pair<Long, Long>>,
    ) : Directory() {
        override fun listAll(): List<String> = sortedNames

        override fun fileLength(name: String): Long =
            ranges[name]?.second ?: throw FileNotFoundStoreException(name)

        override fun openInput(name: String): IndexInput {
            val (offset, len) = ranges[name] ?: throw FileNotFoundStoreException(name)
            return handle.slice(name, offset, len)
        }

        override fun deleteFile(name: String): Unit = throw UnsupportedOperationException("Read-only compound directory")
        override fun createOutput(name: String): IndexOutput = throw UnsupportedOperationException("Read-only compound directory")
        override fun createTempOutput(prefix: String, suffix: String): IndexOutput =
            throw UnsupportedOperationException("Read-only compound directory")
        override fun rename(source: String, dest: String): Unit = throw UnsupportedOperationException("Read-only compound directory")
        override fun sync(names: Collection<String>) {}
        override fun syncMetaData() {}
        override fun obtainLock(name: String): DirectoryLock = throw UnsupportedOperationException("Read-only compound directory")
        override fun close() {
            handle.close()
        }
    }

    internal companion object {
        const val DATA_EXTENSION: String = "scf"
        private const val OFFSET_WIDTH: Int = 19 // Long.MAX_VALUE.toString().length
        private val HEADER = "cfs entry for: ".encodeToByteArray()
        private val TABLE = "table of contents, size: ".encodeToByteArray()
        private val TABLENAME = "  filename: ".encodeToByteArray()
        private val TABLESTART = "    start: ".encodeToByteArray()
        private val TABLEEND = "    end: ".encodeToByteArray()
        private val TABLEPOS = "table of contents begins at offset: ".encodeToByteArray()
    }
}

/**
 * Plain-text `.inf` field-schema format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextFieldInfosFormat`.
 */
public open class SimpleTextFieldInfosFormat : FieldInfosFormat() {
    override fun read(
        directory: Directory,
        segmentInfo: SegmentInfo,
        segmentSuffix: String,
        context: IOContext,
    ): FieldInfos {
        val fileName = IndexFileNames.segmentFileName(segmentInfo.name, segmentSuffix, FIELD_INFOS_EXTENSION)
        directory.openChecksumInput(fileName).use { input ->
            val size = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), NUMFIELDS).toInt()
            val infos = ArrayList<FieldInfo>(size)
            for (i in 0 until size) {
                val name = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), NAME)
                val number = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), NUMBER).toInt()
                val indexOptions = IndexOptions.valueOf(
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), INDEXOPTIONS),
                )
                val storeTermVector = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), STORETV).toBooleanStrict()
                val storePayloads = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), PAYLOADS).toBooleanStrict()
                val omitNorms = !SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), NORMS).toBooleanStrict()
                val dvType = docValuesType(SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), DOCVALUES))
                val dvSkip = docValuesSkipIndexType(
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), DOCVALUES_SKIP_INDEX),
                )
                val dvGen = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), DOCVALUES_GEN).toLong()
                val numAtts = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), NUM_ATTS).toInt()
                val attributes = LinkedHashMap<String, String>(numAtts)
                for (j in 0 until numAtts) {
                    val key = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), ATT_KEY)
                    val value = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), ATT_VALUE)
                    attributes[key] = value
                }
                val dataDims = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), DATA_DIM_COUNT).toInt()
                val indexDims = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), INDEX_DIM_COUNT).toInt()
                val dimBytes = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), DIM_NUM_BYTES).toInt()
                val vecDims = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), VECTOR_NUM_DIMS).toInt()
                val vecEncoding = vectorEncoding(SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), VECTOR_ENCODING))
                val vecSimilarity = distanceFunction(SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), VECTOR_SIMILARITY))
                val softDeletes = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SOFT_DELETES).toBooleanStrict()
                val parent = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), PARENT).toBooleanStrict()

                infos.add(
                    FieldInfo(
                        name = name,
                        number = number,
                        indexOptions = indexOptions,
                        storeTermVector = storeTermVector,
                        omitNorms = omitNorms,
                        storePayloads = storePayloads,
                        docValuesType = dvType,
                        vectorDimension = vecDims,
                        vectorEncoding = vecEncoding,
                        vectorSimilarity = vecSimilarity,
                        attributes = attributes,
                        docValuesSkipIndex = dvSkip,
                        docValuesGen = dvGen,
                        pointDimensionCount = dataDims,
                        pointIndexDimensionCount = indexDims,
                        pointNumBytes = dimBytes,
                        isSoftDeletesField = softDeletes,
                        isParentField = parent,
                    ),
                )
            }
            SimpleTextUtil.checkFooter(input)
            return FieldInfos(infos)
        }
    }

    override fun write(
        directory: Directory,
        segmentInfo: SegmentInfo,
        segmentSuffix: String,
        infos: FieldInfos,
        context: IOContext,
    ) {
        val fileName = IndexFileNames.segmentFileName(segmentInfo.name, segmentSuffix, FIELD_INFOS_EXTENSION)
        directory.createOutput(fileName, context).use { out ->
            SimpleTextUtil.writeLine(out, NUMFIELDS, infos.size.toString())
            for (fi in infos) {
                SimpleTextUtil.writeLine(out, NAME, fi.name)
                SimpleTextUtil.writeLine(out, NUMBER, fi.number.toString())
                SimpleTextUtil.writeLine(out, INDEXOPTIONS, fi.indexOptions.name)
                SimpleTextUtil.writeLine(out, STORETV, fi.storeTermVector.toString())
                SimpleTextUtil.writeLine(out, PAYLOADS, fi.storePayloads.toString())
                SimpleTextUtil.writeLine(out, NORMS, (!fi.omitNorms).toString())
                SimpleTextUtil.writeLine(out, DOCVALUES, fi.docValuesType.name)
                SimpleTextUtil.writeLine(out, DOCVALUES_SKIP_INDEX, fi.docValuesSkipIndex.name)
                SimpleTextUtil.writeLine(out, DOCVALUES_GEN, fi.docValuesGen.toString())
                SimpleTextUtil.writeLine(out, NUM_ATTS, fi.attributes.size.toString())
                for ((k, v) in fi.attributes) {
                    SimpleTextUtil.writeLine(out, ATT_KEY, k)
                    SimpleTextUtil.writeLine(out, ATT_VALUE, v)
                }
                SimpleTextUtil.writeLine(out, DATA_DIM_COUNT, fi.pointDimensionCount.toString())
                SimpleTextUtil.writeLine(out, INDEX_DIM_COUNT, fi.pointIndexDimensionCount.toString())
                SimpleTextUtil.writeLine(out, DIM_NUM_BYTES, fi.pointNumBytes.toString())
                SimpleTextUtil.writeLine(out, VECTOR_NUM_DIMS, fi.vectorDimension.toString())
                SimpleTextUtil.writeLine(out, VECTOR_ENCODING, fi.vectorEncoding.name)
                SimpleTextUtil.writeLine(out, VECTOR_SIMILARITY, fi.vectorSimilarity.name)
                SimpleTextUtil.writeLine(out, SOFT_DELETES, fi.isSoftDeletesField.toString())
                SimpleTextUtil.writeLine(out, PARENT, fi.isParentField.toString())
            }
            SimpleTextUtil.writeChecksum(out)
        }
    }

    /** Parses a doc-values type name [dvType]. */
    public open fun docValuesType(dvType: String): DocValuesType = DocValuesType.valueOf(dvType)

    /** Parses a doc-values skip-index type name [dvSkipIndexType]. */
    public open fun docValuesSkipIndexType(dvSkipIndexType: String): DocValuesSkipIndex =
        DocValuesSkipIndex.valueOf(dvSkipIndexType)

    /** Parses a vector encoding name [vectorEncoding]. */
    public open fun vectorEncoding(vectorEncoding: String): VectorEncoding =
        VectorEncoding.valueOf(vectorEncoding)

    /** Parses a vector similarity function name [scoreFunction]. */
    public open fun distanceFunction(scoreFunction: String): VectorSimilarityKind =
        VectorSimilarityKind.valueOf(scoreFunction)

    internal companion object {
        const val FIELD_INFOS_EXTENSION: String = "inf"
        private val NUMFIELDS = "number of fields ".encodeToByteArray()
        private val NAME = "  name ".encodeToByteArray()
        private val NUMBER = "  number ".encodeToByteArray()
        private val STORETV = "  term vectors ".encodeToByteArray()
        private val PAYLOADS = "  payloads ".encodeToByteArray()
        private val NORMS = "  norms ".encodeToByteArray()
        private val DOCVALUES = "  doc values ".encodeToByteArray()
        private val DOCVALUES_SKIP_INDEX = "  doc values skip index".encodeToByteArray()
        private val DOCVALUES_GEN = "  doc values gen ".encodeToByteArray()
        private val INDEXOPTIONS = "  index options ".encodeToByteArray()
        private val NUM_ATTS = "  attributes ".encodeToByteArray()
        private val ATT_KEY = "    key ".encodeToByteArray()
        private val ATT_VALUE = "    value ".encodeToByteArray()
        private val DATA_DIM_COUNT = "  data dimensional count ".encodeToByteArray()
        private val INDEX_DIM_COUNT = "  index dimensional count ".encodeToByteArray()
        private val DIM_NUM_BYTES = "  dimensional num bytes ".encodeToByteArray()
        private val VECTOR_NUM_DIMS = "  vector number of dimensions ".encodeToByteArray()
        private val VECTOR_ENCODING = "  vector encoding ".encodeToByteArray()
        private val VECTOR_SIMILARITY = "  vector similarity ".encodeToByteArray()
        private val SOFT_DELETES = "  soft-deletes ".encodeToByteArray()
        private val PARENT = "  parent ".encodeToByteArray()
    }
}

/**
 * Plain-text `.si` segment metadata format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextSegmentInfoFormat`.
 */
public open class SimpleTextSegmentInfoFormat : SegmentInfoFormat() {
    override fun read(
        directory: Directory,
        segmentName: String,
        segmentID: ByteArray,
        context: IOContext,
    ): SegmentInfo {
        val fileName = IndexFileNames.segmentFileName(segmentName, "", SI_EXTENSION)
        directory.openChecksumInput(fileName).use { input ->
            val version = parseLuceneVersion(SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_VERSION))
            val minVersionStr = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_MIN_VERSION)
            if (minVersionStr != "null") {
                parseLuceneVersion(minVersionStr)
            }
            val docCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_DOCCOUNT).toInt()
            val isCompound = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_USECOMPOUND).toBooleanStrict()
            val hasBlocks = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_HAS_BLOCKS).toBooleanStrict()

            val numDiag = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_NUM_DIAG).toInt()
            val diagnostics = LinkedHashMap<String, String>(numDiag)
            for (i in 0 until numDiag) {
                val key = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_DIAG_KEY)
                val value = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_DIAG_VALUE)
                diagnostics[key] = value
            }

            val numAtt = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_NUM_ATT).toInt()
            val attributes = LinkedHashMap<String, String>(numAtt)
            for (i in 0 until numAtt) {
                val key = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_ATT_KEY)
                val value = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_ATT_VALUE)
                attributes[key] = value
            }

            val numFiles = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_NUM_FILES).toInt()
            val files = LinkedHashSet<String>(numFiles)
            for (i in 0 until numFiles) {
                files.add(SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_FILE))
            }

            val id = SimpleTextUtil.fromBytesRefString(
                SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_ID),
            )
            if (!segmentID.contentEquals(id)) {
                throw CorruptIndexException("Segment ID mismatch in $fileName")
            }

            val numSortFields = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_SORT).toInt()
            if (numSortFields > 0) {
                for (i in 0 until numSortFields) {
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_SORT_NAME)
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_SORT_TYPE)
                    val sortBytes = SimpleTextUtil.fromBytesRefString(
                        SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SI_SORT_BYTES),
                    )
                    val byteIn = ByteBuffersDataInput(listOf(sortBytes))
                    IndexSortField.read(byteIn)
                }
            }
            SimpleTextUtil.checkFooter(input)
            val effectiveAttrs = if (attributes.containsKey(VERSION_ATTR)) {
                attributes
            } else {
                attributes + (VERSION_ATTR to version.toString())
            }
            return SegmentInfo(
                name = segmentName,
                id = id,
                maxDoc = docCount,
                codecName = SimpleTextCodec.NAME,
                files = files,
                diagnostics = diagnostics,
                attributes = effectiveAttrs,
                useCompoundFile = isCompound,
                hasBlocks = hasBlocks,
            )
        }
    }

    override fun write(dir: Directory, info: SegmentInfo, context: IOContext) {
        val fileName = IndexFileNames.segmentFileName(info.name, "", SI_EXTENSION)
        val outFiles = LinkedHashSet<String>(info.files.size + 1).apply {
            addAll(info.files)
            add(fileName)
        }
        val versionStr = info.attributes[VERSION_ATTR] ?: LuceneVersion.LUCENE_10_6_0.toString()
        val attrsToWrite = info.attributes.filterKeys { it != VERSION_ATTR }
        dir.createOutput(fileName, context).use { out ->
            SimpleTextUtil.writeLine(out, SI_VERSION, versionStr)
            SimpleTextUtil.writeLine(out, SI_MIN_VERSION, versionStr)
            SimpleTextUtil.writeLine(out, SI_DOCCOUNT, info.maxDoc.toString())
            SimpleTextUtil.writeLine(out, SI_USECOMPOUND, info.useCompoundFile.toString())
            SimpleTextUtil.writeLine(out, SI_HAS_BLOCKS, info.hasBlocks.toString())

            SimpleTextUtil.writeLine(out, SI_NUM_DIAG, info.diagnostics.size.toString())
            for ((k, v) in info.diagnostics) {
                SimpleTextUtil.writeLine(out, SI_DIAG_KEY, k)
                SimpleTextUtil.writeLine(out, SI_DIAG_VALUE, v)
            }

            SimpleTextUtil.writeLine(out, SI_NUM_ATT, attrsToWrite.size.toString())
            for ((k, v) in attrsToWrite) {
                SimpleTextUtil.writeLine(out, SI_ATT_KEY, k)
                SimpleTextUtil.writeLine(out, SI_ATT_VALUE, v)
            }

            SimpleTextUtil.writeLine(out, SI_NUM_FILES, outFiles.size.toString())
            for (f in outFiles) {
                SimpleTextUtil.writeLine(out, SI_FILE, f)
            }

            SimpleTextUtil.writeLine(out, SI_ID, SimpleTextUtil.bytesToHexString(info.id))
            SimpleTextUtil.writeLine(out, SI_SORT, "0")
            SimpleTextUtil.writeChecksum(out)
        }
    }

    public companion object {
        /** File extension for SimpleText segment info files (`"si"`). */
        public const val SI_EXTENSION: String = "si"
        private const val VERSION_ATTR: String = "simpletext.version"

        private fun parseLuceneVersion(s: String): LuceneVersion {
            val parts = s.split('.')
            if (parts.size != 3) {
                throw CorruptIndexException("Unable to parse version string: '$s'")
            }
            return LuceneVersion(
                parts[0].toIntOrNull() ?: throw CorruptIndexException("Invalid major version in '$s'"),
                parts[1].toIntOrNull() ?: throw CorruptIndexException("Invalid minor version in '$s'"),
                parts[2].toIntOrNull() ?: throw CorruptIndexException("Invalid bugfix version in '$s'"),
            )
        }

        private val SI_VERSION = "    version ".encodeToByteArray()
        private val SI_MIN_VERSION = "    min version ".encodeToByteArray()
        private val SI_DOCCOUNT = "    number of documents ".encodeToByteArray()
        private val SI_USECOMPOUND = "    uses compound file ".encodeToByteArray()
        private val SI_HAS_BLOCKS = "    has blocks ".encodeToByteArray()
        private val SI_NUM_DIAG = "    diagnostics ".encodeToByteArray()
        private val SI_DIAG_KEY = "      key ".encodeToByteArray()
        private val SI_DIAG_VALUE = "      value ".encodeToByteArray()
        private val SI_NUM_ATT = "    attributes ".encodeToByteArray()
        private val SI_ATT_KEY = "      key ".encodeToByteArray()
        private val SI_ATT_VALUE = "      value ".encodeToByteArray()
        private val SI_NUM_FILES = "    files ".encodeToByteArray()
        private val SI_FILE = "      file ".encodeToByteArray()
        private val SI_ID = "    id ".encodeToByteArray()
        private val SI_SORT = "    sort ".encodeToByteArray()
        private val SI_SORT_TYPE = "      type ".encodeToByteArray()
        private val SI_SORT_NAME = "      name ".encodeToByteArray()
        private val SI_SORT_BYTES = "      bytes ".encodeToByteArray()
    }
}

/**
 * Plain-text `.liv` live-document tombstone format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextLiveDocsFormat`.
 */
public open class SimpleTextLiveDocsFormat : LiveDocsFormat() {
    override fun readLiveDocs(
        dir: Directory,
        info: SegmentInfo,
        delGen: Long,
        context: IOContext,
    ): Bits {
        val fileName = requireNotNull(IndexFileNames.fileNameFromGeneration(info.name, LIVEDOCS_EXTENSION, delGen)) {
            "No live-docs file for delGen=$delGen on segment ${info.name}"
        }
        dir.openChecksumInput(fileName).use { input ->
            val size = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(input), SIZE).toInt()
            val bits = FixedBitSet(size)
            while (true) {
                val line = SimpleTextUtil.readLine(input)
                if (SimpleTextUtil.contentEquals(line, END)) break
                val docId = SimpleTextUtil.stripPrefixString(line, DOC).toInt()
                bits.set(docId)
            }
            SimpleTextUtil.checkFooter(input)
            return bits
        }
    }

    override fun writeLiveDocs(
        bits: Bits,
        dir: Directory,
        info: SegmentInfo,
        newDelCount: Int,
        delGen: Long,
        context: IOContext,
    ) {
        val fileName = requireNotNull(IndexFileNames.fileNameFromGeneration(info.name, LIVEDOCS_EXTENSION, delGen)) {
            "Cannot write live-docs file for delGen=$delGen on segment ${info.name}"
        }
        val size = bits.length
        dir.createOutput(fileName, context).use { out ->
            SimpleTextUtil.writeLine(out, SIZE, size.toString())
            for (i in 0 until size) {
                if (bits.get(i)) {
                    SimpleTextUtil.writeLine(out, DOC, i.toString())
                }
            }
            SimpleTextUtil.write(out, END)
            SimpleTextUtil.writeNewline(out)
            SimpleTextUtil.writeChecksum(out)
        }
    }

    override fun files(info: SegmentInfo, delGen: Long, files: MutableCollection<String>) {
        IndexFileNames.fileNameFromGeneration(info.name, LIVEDOCS_EXTENSION, delGen)?.let { files.add(it) }
    }

    internal companion object {
        const val LIVEDOCS_EXTENSION: String = "liv"
        private val SIZE = "size ".encodeToByteArray()
        private val DOC = "  doc ".encodeToByteArray()
        private val END = "END".encodeToByteArray()
    }
}

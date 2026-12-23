package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.PriorityQueue

/**
 * External on-disk merge sorter for variable- or fixed-length byte sequences, wire-compatible
 * with Apache Lucene 10.6's `org.apache.lucene.util.OfflineSorter`.
 *
 * Each record in a sortable file is encoded as a 2-byte length (`writeShort`) followed by that many
 * raw bytes, terminated by a standard Lucene `CodecUtil` footer (`16` bytes with CRC-32 checksum).
 */
public open class OfflineSorter(
    private val dir: Directory,
    private val tempFileNamePrefix: String,
    private val comparator: Comparator<BytesRef> = DEFAULT_COMPARATOR,
    private val ramBufferSize: BufferSize = BufferSize.automatic(),
    private val maxTempFiles: Int = MAX_TEMPFILES,
    private val valueLength: Int = -1,
) {
    init {
        require(ramBufferSize.bytes >= 1) { "ramBufferSize must be positive: ${ramBufferSize.bytes}" }
        require(maxTempFiles >= 2) { "maxTempFiles must be >= 2" }
        require(valueLength == -1 || valueLength in 1..Short.MAX_VALUE) {
            "valueLength must be 1 .. ${Short.MAX_VALUE}; got: $valueLength"
        }
    }

    /**
     * Memory budget configuration for [OfflineSorter].
     */
    public class BufferSize internal constructor(
        public val bytes: Int,
    ) {
        public companion object {
            /** Creates a [BufferSize] representing [mb] megabytes (`0.5..2047` MB). */
            public fun megabytes(mb: Long): BufferSize {
                val bytes = mb * MB
                require(bytes <= Int.MAX_VALUE) {
                    "Buffer too large (${Int.MAX_VALUE / MB}MB max): $bytes"
                }
                require(bytes >= ABSOLUTE_MIN_SORT_BUFFER_SIZE) {
                    "At least 0.5MB RAM buffer is needed: $bytes"
                }
                return BufferSize(bytes.toInt())
            }

            /** Returns a default in-memory partition buffer size (`32` MB). */
            public fun automatic(): BufferSize = BufferSize((MIN_BUFFER_SIZE_MB * MB).toInt())

            internal fun ofBytesUnchecked(bytes: Int): BufferSize {
                require(bytes > 0) { "bytes must be positive: $bytes" }
                return BufferSize(bytes)
            }
        }
    }

    /** Diagnostic counters populated during [sort]. */
    public class SortInfo(
        public val bufferSize: Long,
    ) {
        /** Number of intermediate and output temporary partition files created. */
        public var tempMergeFiles: Int = 0

        /** Number of k-way partition merge rounds executed. */
        public var mergeRounds: Int = 0

        /** Total number of sorted byte sequences. */
        public var lineCount: Long = 0L

        override fun toString(): String =
            "lines=$lineCount, temp files=$tempMergeFiles, merges=$mergeRounds, bufferSize=$bufferSize"
    }

    /**
     * Length-prefixed byte sequence writer matching Lucene's
     * `OfflineSorter.ByteSequencesWriter`.
     */
    public open class ByteSequencesWriter(
        protected val out: IndexOutput,
    ) : AutoCloseable {
        internal val output: IndexOutput get() = out

        /** Writes all bytes referenced by [ref]. */
        public fun write(ref: BytesRef) {
            write(ref.bytes, ref.offset, ref.length)
        }

        /** Writes all bytes of [bytes]. */
        public fun write(bytes: ByteArray) {
            write(bytes, 0, bytes.size)
        }

        /**
         * Writes [len] bytes from [bytes] starting at [off], prefixed by a 2-byte length.
         *
         * @throws IllegalArgumentException if [len] exceeds `Short.MAX_VALUE` or bounds are invalid.
         */
        public open fun write(bytes: ByteArray, off: Int, len: Int) {
            require(off >= 0 && len >= 0 && off + len <= bytes.size) {
                "Invalid slice: off=$off, len=$len, size=${bytes.size}"
            }
            require(len <= Short.MAX_VALUE) { "len must be <= ${Short.MAX_VALUE}; got $len" }
            out.writeShort(len.toShort())
            out.writeBytes(bytes, off, len)
        }

        override fun close() {
            out.close()
        }
    }

    /**
     * Length-prefixed byte sequence reader matching Lucene's
     * `OfflineSorter.ByteSequencesReader`.
     */
    public open class ByteSequencesReader(
        protected val input: ChecksumIndexInput,
        protected val name: String,
    ) : BytesRefIterator, AutoCloseable {
        internal val checksumInput: ChecksumIndexInput get() = input
        internal val fileName: String get() = name
        protected val end: Long = input.length - CodecUtil.FOOTER_LENGTH
        protected val ref: BytesRefBuilder = BytesRefBuilder()

        override fun next(): BytesRef? {
            if (input.filePointer >= end) {
                return null
            }
            val length = input.readShort().toInt()
            if (length < 0) {
                throw CorruptIndexException("Invalid negative record length $length in $name")
            }
            ref.growNoCopy(length)
            ref.setLength(length)
            input.readBytes(ref.bytes(), 0, length)
            return ref.get()
        }

        override fun close() {
            input.close()
        }
    }

    private class Partition(
        val fileName: String,
        val count: Long,
    )

    private class FileAndTop(
        val fd: Int,
        var current: BytesRef?,
    )

    /** Diagnostic metrics from the most recent [sort] call, or `null` if never sorted. */
    public var sortInfo: SortInfo? = null
        private set

    /** Returns the [Directory] containing input, temporary, and sorted output files. */
    public fun getDirectory(): Directory = dir

    /** Returns the filename prefix used for sorted temporary files. */
    public fun getTempFileNamePrefix(): String = tempFileNamePrefix

    /** Returns the [Comparator] used to order sorted byte sequences. */
    public fun getComparator(): Comparator<BytesRef> = comparator

    /** Factory hook creating a [ByteSequencesWriter] over [out] for approximately [itemCount] entries. */
    protected open fun getWriter(out: IndexOutput, itemCount: Long): ByteSequencesWriter =
        ByteSequencesWriter(out)

    /** Factory hook creating a [ByteSequencesReader] over [input]. */
    protected open fun getReader(input: ChecksumIndexInput, name: String): ByteSequencesReader =
        ByteSequencesReader(input, name)

    /**
     * Reads length-prefixed records from [inputFileName] (with a valid `CodecUtil` footer), sorts
     * them using [comparator], cleans up intermediate temporary files, and returns the name of the
     * sorted output file written in [dir].
     */
    public fun sort(inputFileName: String): String {
        val info = SortInfo(ramBufferSize.bytes.toLong())
        sortInfo = info
        val createdFiles = LinkedHashSet<String>()
        val partitions = ArrayList<Partition>()
        var levelCounts = IntArray(1)

        try {
            getReader(dir.openChecksumInput(inputFileName), inputFileName).use { reader ->
                while (true) {
                    val (array, exhausted) = readPartition(reader)
                    val count = array.size().toLong()
                    if (count == 0L) {
                        check(exhausted) { "Unexpected empty non-exhausted partition" }
                        break
                    }
                    val sortedPart = writeSortedPartition(array, count, createdFiles)
                    array.clear()
                    partitions += sortedPart
                    info.tempMergeFiles++
                    info.lineCount += count
                    levelCounts[0]++

                    var mergeLevel = 0
                    while (levelCounts[mergeLevel] == maxTempFiles) {
                        mergePartitions(partitions, info, createdFiles)
                        if (mergeLevel + 2 > levelCounts.size) {
                            levelCounts = levelCounts.copyOf(mergeLevel + 2)
                        }
                        levelCounts[mergeLevel + 1]++
                        levelCounts[mergeLevel] = 0
                        mergeLevel++
                    }

                    if (exhausted) break
                }

                while (partitions.size > 1) {
                    mergePartitions(partitions, info, createdFiles)
                }

                val result = if (partitions.isEmpty()) {
                    val out = dir.createTempOutput(tempFileNamePrefix, "sort")
                    val name = out.name
                    createdFiles += name
                    out.use { CodecUtil.writeFooter(it) }
                    name
                } else {
                    partitions.single().fileName
                }

                CodecUtil.checkFooter(reader.checksumInput)
                return result
            }
        } catch (t: Throwable) {
            for (f in createdFiles) {
                try {
                    dir.deleteFile(f)
                } catch (_: Throwable) {
                }
            }
            throw t
        }
    }

    private fun readPartition(reader: ByteSequencesReader): Pair<SortableBytesRefArray, Boolean> {
        var exhausted = false
        val buffer: SortableBytesRefArray = if (valueLength != -1) {
            FixedLengthBytesRefArray(valueLength).also { fixed ->
                val limit = maxOf(1, ramBufferSize.bytes / valueLength)
                for (i in 0 until limit) {
                    val item = readNextCheckingChecksum(reader)
                    if (item == null) {
                        exhausted = true
                        break
                    }
                    fixed.append(item)
                }
            }
        } else {
            val counter = ByteCounter()
            BytesRefArray(counter).also { variable ->
                while (true) {
                    val item = readNextCheckingChecksum(reader)
                    if (item == null) {
                        exhausted = true
                        break
                    }
                    variable.append(item)
                    if (counter.get() > ramBufferSize.bytes.toLong()) {
                        break
                    }
                }
            }
        }
        return buffer to exhausted
    }

    private fun readNextCheckingChecksum(reader: ByteSequencesReader): BytesRef? =
        try {
            reader.next()
        } catch (t: Throwable) {
            try {
                dir.openChecksumInput(reader.fileName).use { checksumIn ->
                    CodecUtil.checkFooter(checksumIn)
                }
            } catch (_: Throwable) {
            }
            throw t
        }

    private fun writeSortedPartition(
        array: SortableBytesRefArray,
        count: Long,
        createdFiles: MutableSet<String>,
    ): Partition {
        val tempOut = dir.createTempOutput(tempFileNamePrefix, "sort")
        val name = tempOut.name
        createdFiles += name
        getWriter(tempOut, count).use { writer ->
            val iter = array.iterator(comparator)
            while (true) {
                val item = iter.next() ?: break
                writer.write(item)
            }
            CodecUtil.writeFooter(writer.output)
        }
        return Partition(name, count)
    }

    private fun mergePartitions(
        partitions: MutableList<Partition>,
        info: SortInfo,
        createdFiles: MutableSet<String>,
    ) {
        val startIdx = if (partitions.size > maxTempFiles) partitions.size - maxTempFiles else 0
        val toMerge = ArrayList(partitions.subList(startIdx, partitions.size))
        partitions.subList(startIdx, partitions.size).clear()
        info.mergeRounds++

        var totalCount = 0L
        for (p in toMerge) totalCount += p.count

        val queue = PriorityQueue.usingComparator<FileAndTop>(
            toMerge.size,
            compareBy<FileAndTop, BytesRef>(comparator) { it.current!! },
        )
        val streams = arrayOfNulls<ByteSequencesReader>(toMerge.size)
        val outFile = dir.createTempOutput(tempFileNamePrefix, "sort")
        val newName = outFile.name
        createdFiles += newName

        try {
            getWriter(outFile, totalCount).use { writer ->
                for (i in toMerge.indices) {
                    val part = toMerge[i]
                    val reader = getReader(dir.openChecksumInput(part.fileName), part.fileName)
                    streams[i] = reader
                    val first = readNextCheckingChecksum(reader)
                    if (first != null) {
                        queue.insertWithOverflow(FileAndTop(i, first))
                    }
                }
                while (true) {
                    val top = queue.top() ?: break
                    writer.write(top.current!!)
                    val nextItem = readNextCheckingChecksum(streams[top.fd]!!)
                    if (nextItem != null) {
                        top.current = nextItem
                        queue.updateTop()
                    } else {
                        queue.pop()
                    }
                }
                CodecUtil.writeFooter(writer.output)
                for (reader in streams) {
                    if (reader != null) {
                        CodecUtil.checkFooter(reader.checksumInput)
                    }
                }
            }
        } finally {
            for (reader in streams) {
                if (reader != null) {
                    try {
                        reader.close()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        for (part in toMerge) {
            dir.deleteFile(part.fileName)
            createdFiles.remove(part.fileName)
        }

        partitions += Partition(newName, totalCount)
        info.tempMergeFiles++
    }

    public companion object {
        /** Convenience constant for one megabyte (`1024 * 1024`). */
        public const val MB: Long = 1024L * 1024L

        /** Convenience constant for one gigabyte (`1024 * MB`). */
        public const val GB: Long = MB * 1024L

        /** Recommended default partition buffer size in megabytes (`32`). */
        public const val MIN_BUFFER_SIZE_MB: Long = 32L

        /** Absolute minimum buffer size required by [BufferSize.megabytes] (`0.5` MB). */
        public const val ABSOLUTE_MIN_SORT_BUFFER_SIZE: Long = MB / 2L

        /** Default maximum fan-in temporary files per merge round (`10`). */
        public const val MAX_TEMPFILES: Int = 10

        /** Default unsigned lexicographical byte-sequence comparator. */
        public val DEFAULT_COMPARATOR: Comparator<BytesRef> = naturalOrder()
    }
}

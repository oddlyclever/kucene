package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.StoreException

/** Thrown when an index file was written by a format version older than this reader supports. */
public class IndexFormatTooOldException private constructor(
    fullMessage: String,
    private val resourceDescriptionValue: String?,
    private val reasonValue: String?,
    private val versionValue: Int?,
    private val minVersionValue: Int?,
    private val maxVersionValue: Int?,
    cause: Throwable?,
) : StoreException(fullMessage, cause) {
    /** Creates an exception with [message] and optional [cause]. */
    public constructor(message: String, cause: Throwable? = null) : this(
        fullMessage = message,
        resourceDescriptionValue = null,
        reasonValue = message,
        versionValue = null,
        minVersionValue = null,
        maxVersionValue = null,
        cause = cause,
    )

    /** Creates an exception with [resourceDescription] and [reason] when version metadata is unavailable. */
    public constructor(resourceDescription: String, reason: String) : this(
        fullMessage = "Format version is not supported (resource $resourceDescription): $reason.",
        resourceDescriptionValue = resourceDescription,
        reasonValue = reason,
        versionValue = null,
        minVersionValue = null,
        maxVersionValue = null,
        cause = null,
    )

    /** Creates an exception for [input] with [reason]. */
    public constructor(input: DataInput, reason: String) : this(input.toString(), reason)

    /** Creates an exception describing an out-of-date format [version] against `[minVersion, maxVersion]`. */
    public constructor(resourceDescription: String, version: Int, minVersion: Int, maxVersion: Int) : this(
        fullMessage = "Format version is not supported (resource $resourceDescription): $version (needs to be between $minVersion and $maxVersion).",
        resourceDescriptionValue = resourceDescription,
        reasonValue = null,
        versionValue = version,
        minVersionValue = minVersion,
        maxVersionValue = maxVersion,
        cause = null,
    )

    /** Creates an exception for [input] with [version] outside `[minVersion, maxVersion]`. */
    public constructor(input: DataInput, version: Int, minVersion: Int, maxVersion: Int) : this(
        resourceDescription = input.toString(),
        version = version,
        minVersion = minVersion,
        maxVersion = maxVersion,
    )

    /** Returns a description of the file that was too old, or `null`. */
    public fun getResourceDescription(): String? = resourceDescriptionValue

    /** Returns the optional textual reason when version numbers were unavailable, or `null`. */
    public fun getReason(): String? = reasonValue

    /** Returns the file's recorded format version, or `null`. */
    public fun getVersion(): Int? = versionValue

    /** Returns the minimum supported format version, or `null`. */
    public fun getMinVersion(): Int? = minVersionValue

    /** Returns the maximum supported format version, or `null`. */
    public fun getMaxVersion(): Int? = maxVersionValue
}

/** Thrown when an index file was written by a format version newer than this reader supports. */
public class IndexFormatTooNewException private constructor(
    fullMessage: String,
    private val resourceDescriptionValue: String?,
    private val versionValue: Int?,
    private val minVersionValue: Int?,
    private val maxVersionValue: Int?,
    cause: Throwable?,
) : StoreException(fullMessage, cause) {
    /** Creates an exception with [message] and optional [cause]. */
    public constructor(message: String, cause: Throwable? = null) : this(
        fullMessage = message,
        resourceDescriptionValue = null,
        versionValue = null,
        minVersionValue = null,
        maxVersionValue = null,
        cause = cause,
    )

    /** Creates an exception describing a too-new format [version] against `[minVersion, maxVersion]`. */
    public constructor(resourceDescription: String, version: Int, minVersion: Int, maxVersion: Int) : this(
        fullMessage = "Format version is not supported (resource $resourceDescription): $version (needs to be between $minVersion and $maxVersion).",
        resourceDescriptionValue = resourceDescription,
        versionValue = version,
        minVersionValue = minVersion,
        maxVersionValue = maxVersion,
        cause = null,
    )

    /** Creates an exception for [input] with [version] above [maxVersion]. */
    public constructor(input: DataInput, version: Int, minVersion: Int, maxVersion: Int) : this(
        resourceDescription = input.toString(),
        version = version,
        minVersion = minVersion,
        maxVersion = maxVersion,
    )

    /** Returns a description of the file that was too new, or `null`. */
    public fun getResourceDescription(): String? = resourceDescriptionValue

    /** Returns the file's recorded format version, or `null`. */
    public fun getVersion(): Int? = versionValue

    /** Returns the minimum supported format version, or `null`. */
    public fun getMinVersion(): Int? = minVersionValue

    /** Returns the maximum supported format version, or `null`. */
    public fun getMaxVersion(): Int? = maxVersionValue
}

/**
 * Headers and footers that frame every Lucene index file, byte-compatible with Lucene's `CodecUtil`.
 *
 * A header is a big-endian magic number, the codec name and a big-endian format version; an index header
 * adds the segment's 16-byte id and a short suffix. A footer is a big-endian footer magic, an algorithm
 * id of 0 and the big-endian CRC-32 of every byte before it. The big-endian fields are deliberate:
 * Lucene keeps them big-endian even though the rest of its files are little-endian since 9.0.
 */
public object CodecUtil {
    /** Magic number at the start of every Lucene file header. */
    public const val CODEC_MAGIC: Int = 0x3fd76c17

    /** Magic number at the start of every Lucene file footer: the bitwise complement of [CODEC_MAGIC]. */
    public const val FOOTER_MAGIC: Int = CODEC_MAGIC.inv()

    /** Length in bytes of a segment or object id. */
    public const val ID_LENGTH: Int = 16

    /** Length in bytes of a footer. */
    public const val FOOTER_LENGTH: Int = 16

    /** Returns the byte length of every codec footer ([FOOTER_LENGTH]), matching Lucene's `footerLength()`. */
    public fun footerLength(): Int = FOOTER_LENGTH

    /** Reads a big-endian 32-bit signed int from [input], matching Lucene's `CodecUtil.readBEInt`. */
    public fun readBEInt(input: DataInput): Int = input.readBEInt()

    /** Reads a big-endian 64-bit signed long from [input], matching Lucene's `CodecUtil.readBELong`. */
    public fun readBELong(input: DataInput): Long = input.readBELong()

    /** Writes a big-endian 32-bit int [v] to [out], matching Lucene's `CodecUtil.writeBEInt`. */
    public fun writeBEInt(out: DataOutput, v: Int): Unit = out.writeBEInt(v)

    /** Writes a big-endian 64-bit long [v] to [out], matching Lucene's `CodecUtil.writeBELong`. */
    public fun writeBELong(out: DataOutput, v: Long): Unit = out.writeBELong(v)

    /**
     * Writes a codec header.
     *
     * @throws IllegalArgumentException if [codec] is not ASCII or is 128 characters or longer.
     */
    public fun writeHeader(out: DataOutput, codec: String, version: Int) {
        require(codec.length < 128 && codec.all { it.code < 128 }) {
            "codec must be simple ASCII, less than 128 characters in length [got $codec]"
        }
        out.writeBEInt(CODEC_MAGIC)
        out.writeString(codec)
        out.writeBEInt(version)
    }

    /**
     * Writes a codec header followed by the segment [id] and a [suffix], as Lucene's `writeIndexHeader`.
     *
     * @throws IllegalArgumentException if [id] is not 16 bytes, or [suffix] is not ASCII or is 256
     * characters or longer.
     */
    public fun writeIndexHeader(out: DataOutput, codec: String, version: Int, id: ByteArray, suffix: String) {
        require(id.size == ID_LENGTH) { "Invalid id: ${id.size} bytes" }
        writeHeader(out, codec, version)
        out.writeBytes(id, 0, id.size)
        val suffixBytes = suffix.encodeToByteArray()
        require(suffixBytes.size < 256 && suffix.all { it.code < 128 }) {
            "suffix must be simple ASCII, less than 256 characters in length [got $suffix]"
        }
        out.writeByte(suffixBytes.size.toByte())
        out.writeBytes(suffixBytes, 0, suffixBytes.size)
    }

    /** Length in bytes of the header [writeHeader] writes for [codec]. */
    public fun headerLength(codec: String): Int = 9 + codec.length

    /** Length in bytes of the header [writeIndexHeader] writes for [codec] and [suffix]. */
    public fun indexHeaderLength(codec: String, suffix: String): Int = headerLength(codec) + ID_LENGTH + 1 + suffix.length

    /**
     * Reads and checks a codec header, returning the file's format version.
     *
     * @throws CorruptIndexException if the magic number or codec name does not match.
     * @throws IndexFormatTooOldException if the version is below [minVersion].
     * @throws IndexFormatTooNewException if the version is above [maxVersion].
     */
    public fun checkHeader(input: DataInput, codec: String, minVersion: Int, maxVersion: Int): Int {
        val actualMagic = input.readBEInt()
        if (actualMagic != CODEC_MAGIC) {
            throw CorruptIndexException("codec header mismatch: actual header=$actualMagic vs expected header=$CODEC_MAGIC")
        }
        return checkHeaderNoMagic(input, codec, minVersion, maxVersion)
    }

    /** Like [checkHeader], for when the caller has already read and checked the magic number. */
    public fun checkHeaderNoMagic(input: DataInput, codec: String, minVersion: Int, maxVersion: Int): Int {
        val actualCodec = input.readString()
        if (actualCodec != codec) {
            throw CorruptIndexException("codec mismatch: actual codec=$actualCodec vs expected codec=$codec")
        }
        val actualVersion = input.readBEInt()
        if (actualVersion < minVersion) {
            throw IndexFormatTooOldException(input, actualVersion, minVersion, maxVersion)
        }
        if (actualVersion > maxVersion) {
            throw IndexFormatTooNewException(input, actualVersion, minVersion, maxVersion)
        }
        return actualVersion
    }

    /**
     * Reads and checks an index header written by [writeIndexHeader], returning the format version.
     *
     * @throws CorruptIndexException if the magic, codec name, id or suffix does not match.
     * @throws IndexFormatTooOldException if the version is below [minVersion].
     * @throws IndexFormatTooNewException if the version is above [maxVersion].
     */
    public fun checkIndexHeader(
        input: DataInput,
        codec: String,
        minVersion: Int,
        maxVersion: Int,
        expectedId: ByteArray,
        expectedSuffix: String,
    ): Int {
        val version = checkHeader(input, codec, minVersion, maxVersion)
        checkIndexHeaderId(input, expectedId)
        checkIndexHeaderSuffix(input, expectedSuffix)
        return version
    }

    /** Reads a 16-byte id and checks it equals [expectedId]. */
    public fun checkIndexHeaderId(input: DataInput, expectedId: ByteArray): ByteArray {
        val id = ByteArray(ID_LENGTH)
        input.readBytes(id, 0, id.size)
        if (!id.contentEquals(expectedId)) {
            throw CorruptIndexException("file mismatch, expected id=${idToString(expectedId)}, got=${idToString(id)}")
        }
        return id
    }

    /** Lucene-named alias for [checkIndexHeaderId]. */
    public fun checkIndexHeaderID(input: DataInput, expectedID: ByteArray): ByteArray =
        checkIndexHeaderId(input, expectedID)

    /**
     * Reads the full binary index header from [input] (rewinding to `0`), matching Lucene's
     * `CodecUtil.readIndexHeader(IndexInput)`.
     */
    public fun readIndexHeader(input: IndexInput): ByteArray {
        input.seek(0L)
        val actualHeader = readBEInt(input)
        if (actualHeader != CODEC_MAGIC) {
            throw CorruptIndexException("codec header mismatch: actual header=$actualHeader vs expected header=$CODEC_MAGIC")
        }
        val codec = input.readString()
        readBEInt(input)
        input.seek(input.filePointer + ID_LENGTH)
        val suffixLength = input.readByte().toInt() and 0xFF
        val bytes = ByteArray(indexHeaderLength(codec, "") + suffixLength)
        input.seek(0L)
        input.readBytes(bytes, 0, bytes.size)
        return bytes
    }

    /**
     * Verifies [input]'s index header magic and 16-byte [expectedID] and copies the full index
     * header into [out], matching Lucene's `CodecUtil.verifyAndCopyIndexHeader`.
     */
    public fun verifyAndCopyIndexHeader(input: IndexInput, out: DataOutput, expectedID: ByteArray) {
        if (input.length < FOOTER_LENGTH + headerLength("")) {
            throw CorruptIndexException(
                "compound sub-files must have a valid codec header and footer: file is too small (${input.length} bytes)",
            )
        }
        val actualHeader = readBEInt(input)
        if (actualHeader != CODEC_MAGIC) {
            throw CorruptIndexException(
                "compound sub-files must have a valid codec header and footer: codec header mismatch: actual header=$actualHeader vs expected header=$CODEC_MAGIC",
            )
        }
        val codec = input.readString()
        val version = readBEInt(input)
        checkIndexHeaderID(input, expectedID)
        val suffixLength = input.readByte().toInt() and 0xFF
        val suffixBytes = ByteArray(suffixLength)
        input.readBytes(suffixBytes, 0, suffixLength)

        writeBEInt(out, CODEC_MAGIC)
        out.writeString(codec)
        writeBEInt(out, version)
        out.writeBytes(expectedID, 0, expectedID.size)
        out.writeByte(suffixLength.toByte())
        out.writeBytes(suffixBytes, 0, suffixLength)
    }

    /** Reads a length-prefixed suffix and checks it equals [expectedSuffix]. */
    public fun checkIndexHeaderSuffix(input: DataInput, expectedSuffix: String): String {
        val length = input.readByte().toInt() and 0xFF
        val bytes = ByteArray(length)
        input.readBytes(bytes, 0, length)
        val suffix = bytes.decodeToString()
        if (suffix != expectedSuffix) {
            throw CorruptIndexException("file mismatch, expected suffix=$expectedSuffix, got=$suffix")
        }
        return suffix
    }

    /**
     * Writes a footer: footer magic, algorithm id 0 and the output's CRC-32 so far.
     *
     * @throws IllegalStateException if the checksum does not fit in 32 bits.
     */
    public fun writeFooter(out: IndexOutput) {
        out.writeBEInt(FOOTER_MAGIC)
        out.writeBEInt(0)
        val value = out.checksum
        check(value and 0xFFFFFFFF00000000uL.toLong() == 0L) { "Illegal CRC-32 checksum: $value" }
        out.writeBELong(value)
    }

    /**
     * Reads and checks the footer at the current position of a checksumming input, which must be exactly
     * [FOOTER_LENGTH] bytes from the end, and returns the stored checksum.
     *
     * @throws CorruptIndexException if the footer is misplaced or malformed, or the checksum does not
     * match the bytes read.
     */
    public fun checkFooter(input: ChecksumIndexInput): Long {
        validateFooter(input)
        val actual = input.checksum
        val expected = readCrc(input)
        if (expected != actual) {
            throw CorruptIndexException(
                "checksum failed (hardware problem?) : expected=${expected.toString(16)} actual=${actual.toString(16)}",
            )
        }
        return actual
    }

    /**
     * Reads and validates the 16-byte codec footer from [input], returning the raw footer bytes,
     * matching Lucene's `CodecUtil.readFooter(IndexInput)`.
     */
    public fun readFooter(input: IndexInput): ByteArray {
        if (input.length < FOOTER_LENGTH) {
            throw CorruptIndexException("misplaced codec footer (file truncated?): length=${input.length} but footerLength==$FOOTER_LENGTH")
        }
        input.seek(input.length - FOOTER_LENGTH)
        validateFooter(input)
        input.seek(input.length - FOOTER_LENGTH)
        return ByteArray(FOOTER_LENGTH).also { input.readBytes(it, 0, it.size) }
    }

    /**
     * Reads the stored checksum from the footer of [input], checking only the footer's structure, not
     * the file's contents. Leaves the input positioned at its end.
     */
    public fun retrieveChecksum(input: IndexInput): Long {
        if (input.length < FOOTER_LENGTH) {
            throw CorruptIndexException("misplaced codec footer (file truncated?): length=${input.length} but footerLength==$FOOTER_LENGTH")
        }
        input.seek(input.length - FOOTER_LENGTH)
        validateFooter(input)
        return readCrc(input)
    }

    /**
     * Reads every byte of [input] from the start, through a clone so its position is left alone, and
     * checks the footer's checksum against them. Returns the checksum.
     */
    public fun checksumEntireFile(input: IndexInput): Long {
        val clone = input.clone()
        clone.seek(0)
        val checksummed = ChecksumIndexInput(clone)
        if (checksummed.length < FOOTER_LENGTH) {
            throw CorruptIndexException("misplaced codec footer (file truncated?): length=${checksummed.length} but footerLength==$FOOTER_LENGTH")
        }
        checksummed.seek(checksummed.length - FOOTER_LENGTH)
        return checkFooter(checksummed)
    }

    /** Reads a stored CRC-32 value, rejecting one with any of its upper 32 bits set. */
    public fun readCrc(input: DataInput): Long {
        val value = input.readBELong()
        if (value and 0xFFFFFFFF00000000uL.toLong() != 0L) {
            throw CorruptIndexException("Illegal CRC-32 checksum: $value")
        }
        return value
    }

    private fun validateFooter(input: IndexInput) {
        val remaining = input.length - input.filePointer
        if (remaining < FOOTER_LENGTH) {
            throw CorruptIndexException("misplaced codec footer (file truncated?): remaining=$remaining, expected=$FOOTER_LENGTH")
        } else if (remaining > FOOTER_LENGTH) {
            throw CorruptIndexException("misplaced codec footer (file extended?): remaining=$remaining, expected=$FOOTER_LENGTH")
        }
        val magic = input.readBEInt()
        if (magic != FOOTER_MAGIC) {
            throw CorruptIndexException("codec footer mismatch (file truncated?): actual footer=$magic vs expected footer=$FOOTER_MAGIC")
        }
        val algorithmId = input.readBEInt()
        if (algorithmId != 0) {
            throw CorruptIndexException("codec footer mismatch: unknown algorithmID: $algorithmId")
        }
    }

    private fun idToString(id: ByteArray): String =
        id.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

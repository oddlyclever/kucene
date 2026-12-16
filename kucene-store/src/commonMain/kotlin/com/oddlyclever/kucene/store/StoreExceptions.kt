package com.oddlyclever.kucene.store

/** Base exception for storage I/O and format errors in `:kucene-store`. */
public open class StoreException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Thrown when a requested file does not exist in a [Directory]. */
public open class FileNotFoundStoreException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

/** Thrown when creating a file that already exists in a [Directory]. */
public class FileAlreadyExistsStoreException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

/** Thrown when an index file fails magic, version, checksum, or structural validation. */
public open class CorruptIndexException protected constructor(
    fullMessage: String,
    private val originalMessage: String,
    private val resourceDescriptionValue: String?,
    cause: Throwable?,
) : StoreException(fullMessage, cause) {
    /** Creates an exception with [message] and optional [cause]. */
    public constructor(message: String, cause: Throwable? = null) : this(
        fullMessage = message,
        originalMessage = message,
        resourceDescriptionValue = null,
        cause = cause,
    )

    /** Creates an exception describing corrupted [resourceDescription]. */
    public constructor(message: String, resourceDescription: String, cause: Throwable? = null) : this(
        fullMessage = "$message (resource=$resourceDescription)",
        originalMessage = message,
        resourceDescriptionValue = resourceDescription,
        cause = cause,
    )

    /** Creates an exception describing corrupted [input]. */
    public constructor(message: String, input: DataInput, cause: Throwable? = null) : this(
        message = message,
        resourceDescription = input.toString(),
        cause = cause,
    )

    /** Creates an exception describing corrupted [output]. */
    public constructor(message: String, output: DataOutput, cause: Throwable? = null) : this(
        message = message,
        resourceDescription = output.toString(),
        cause = cause,
    )

    /** Returns a description of the corrupted resource if provided, or `null`. */
    public fun getResourceDescription(): String? = resourceDescriptionValue

    /** Returns the original exception message without the resource description suffix. */
    public fun getOriginalMessage(): String = originalMessage
}

/** Thrown when a directory write lock is already held or cannot be acquired. */
public class LockObtainFailedException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

/** Thrown when reading past the end of an input stream or slice. */
public class EndOfFileException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

/** Thrown when accessing a [Directory] or [IndexInput] that has already been closed. */
public open class AlreadyClosedException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Thrown when releasing an exclusive directory lock fails unexpectedly. */
public open class LockReleaseFailedException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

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
public open class CorruptIndexException(
    message: String,
    cause: Throwable? = null,
) : StoreException(message, cause)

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

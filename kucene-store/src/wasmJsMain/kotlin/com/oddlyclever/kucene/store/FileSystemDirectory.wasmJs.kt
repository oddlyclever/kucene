package com.oddlyclever.kucene.store

public actual fun openFileSystemDirectory(path: String): Directory =
    throw UnsupportedOperationException(
        "Direct synchronous filesystem Directory is unavailable on WasmJS main thread ('$path'); use ByteArrayDirectory or an OPFS worker backend",
    )

internal actual fun tryCreateHardLink(
    srcDirPath: String,
    srcFile: String,
    destDirPath: String,
    destFile: String,
): Boolean = false

internal actual fun openRafDirectory(path: String): Directory =
    throw UnsupportedOperationException(
        "RAFDirectory is not available on WasmJS main thread ('$path'); use ByteArrayDirectory or an OPFS worker backend",
    )

internal actual fun openDirectInput(dirPath: String, name: String, mergeBufferSize: Int): IndexInput? = null

internal actual fun createDirectOutput(dirPath: String, name: String, mergeBufferSize: Int): IndexOutput? = null

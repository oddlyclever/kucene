package com.oddlyclever.kucene.compat.lucene

/**
 * Rounds [x] to IEEE single precision. On the JVM, Android, native and Wasm targets a `Float` already is
 * one and this returns [x] unchanged. Kotlin/JS represents `Float` as a JavaScript double, so arithmetic and
 * conversions on it keep double precision. Formats that must reproduce Java's float arithmetic bit for bit
 * round each float operation through this function. Rounding a double result of `+ - * /` on two floats to
 * float32 gives exactly the float32 result, so this restores Java's semantics.
 */
internal fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

/** [f32] of a double narrowed to float, which Kotlin/JS also leaves at double precision. */
internal fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

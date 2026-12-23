package com.oddlyclever.kucene.store

/**
 * Marker interface for wrapper types exposing their wrapped delegate instance, matching Apache
 * Lucene's `org.apache.lucene.util.Unwrappable`.
 */
public interface Unwrappable<T> {
    /** Returns the wrapped delegate instance. */
    public fun unwrap(): T

    public companion object {
        /**
         * Repeatedly unwraps nested [Unwrappable] wrappers until reaching the innermost object,
         * matching Lucene's `Unwrappable.unwrapAll`.
         */
        public fun unwrapAll(o: Any): Any {
            var cur = o
            while (cur is Unwrappable<*>) {
                cur = cur.unwrap() ?: break
            }
            return cur
        }
    }
}

/**
 * Pure-Kotlin boolean supplier callback matching Apache Lucene's
 * `org.apache.lucene.util.IOBooleanSupplier`.
 */
public fun interface IOBooleanSupplier {
    /** Evaluates and returns a boolean value. */
    public fun get(): Boolean
}

/**
 * Pure-Kotlin single-argument consumer callback matching Apache Lucene's
 * `org.apache.lucene.util.IOConsumer`.
 */
public fun interface IOConsumer<T> {
    /** Consumes [input]. */
    public fun accept(input: T)
}

/**
 * Pure-Kotlin single-argument function matching Apache Lucene's
 * `org.apache.lucene.util.IOFunction`.
 */
public fun interface IOFunction<T, R> {
    /** Applies this function to [t]. */
    public fun apply(t: T): R
}

/**
 * Pure-Kotlin runnable action matching Apache Lucene's `org.apache.lucene.util.IORunnable`.
 */
public fun interface IORunnable {
    /** Executes the action. */
    public fun run()
}

/**
 * Pure-Kotlin value supplier matching Apache Lucene's `org.apache.lucene.util.IOSupplier`.
 */
public fun interface IOSupplier<T> {
    /** Computes and returns a value. */
    public fun get(): T
}

/**
 * Primitive `float -> float` unary function matching Apache Lucene's
 * `org.apache.lucene.util.FloatToFloatFunction`.
 */
public fun interface FloatToFloatFunction {
    /** Applies this function to [value]. */
    public fun apply(value: Float): Float
}

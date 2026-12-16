package com.oddlyclever.kucene.store.index

/**
 * Typed payload for a stored field value inside a [StoredDocument].
 */
public sealed interface StoredValue {
    /** Enumerated storage variants matching Apache Lucene's `StoredValue.Type`. */
    public enum class Type {
        INTEGER,
        LONG,
        FLOAT,
        DOUBLE,
        BINARY,
        STRING,
        DATA_INPUT,
    }

    /** Storage type discriminant of this value. */
    public val type: Type

    /** UTF-8 text value. */
    public data class Text(public val value: String) : StoredValue {
        override val type: Type get() = Type.STRING
    }

    /** Raw binary payload. */
    public class Binary(public val value: ByteArray) : StoredValue {
        override val type: Type get() = Type.BINARY

        override fun equals(other: Any?): Boolean =
            this === other || (other is Binary && value.contentEquals(other.value))

        override fun hashCode(): Int = value.contentHashCode()
    }

    /** 32-bit signed integer value. */
    public data class IntVal(public val value: Int) : StoredValue {
        override val type: Type get() = Type.INTEGER
    }

    /** 64-bit signed integer value. */
    public data class LongVal(public val value: Long) : StoredValue {
        override val type: Type get() = Type.LONG
    }

    /** 32-bit IEEE 754 float value. */
    public data class FloatVal(public val value: Float) : StoredValue {
        override val type: Type get() = Type.FLOAT
    }

    /** 64-bit IEEE 754 double value. */
    public data class DoubleVal(public val value: Double) : StoredValue {
        override val type: Type get() = Type.DOUBLE
    }
}

/** A named stored field entry in a [StoredDocument]. */
public data class StoredFieldEntry(
    public val name: String,
    public val value: StoredValue,
)

/** A document's stored fields retrieved from a [StoredFields] reader. */
public data class StoredDocument(
    public val fields: List<StoredFieldEntry> = emptyList(),
) {
    /** Returns the first text value for [name], or `null` if absent or non-text. */
    public fun get(name: String): String? =
        (fields.firstOrNull { it.name == name }?.value as? StoredValue.Text)?.value

    /** Returns all text values for [name] in field order. */
    public fun getValues(name: String): List<String> =
        fields.filter { it.name == name }.mapNotNull { (it.value as? StoredValue.Text)?.value }
}

/**
 * Streaming visitor invoked as stored fields are decoded for a document, matching Apache Lucene's
 * `org.apache.lucene.index.StoredFieldVisitor`.
 */
public abstract class StoredFieldVisitor {
    /** Decision returned from [needsField] controlling how subsequent fields are handled. */
    public enum class Status {
        /** Deliver this field's value to the corresponding callback. */
        YES,

        /** Skip this field and continue inspecting later fields. */
        NO,

        /** Stop reading stored fields for the current document immediately. */
        STOP,
    }

    /** Processes a binary stored field. */
    public open fun binaryField(fieldInfo: FieldInfo, value: ByteArray) {}

    /** Processes a UTF-8 string stored field. */
    public open fun stringField(fieldInfo: FieldInfo, value: String) {}

    /** Processes a 32-bit integer stored field. */
    public open fun intField(fieldInfo: FieldInfo, value: Int) {}

    /** Processes a 64-bit integer stored field. */
    public open fun longField(fieldInfo: FieldInfo, value: Long) {}

    /** Processes a 32-bit float stored field. */
    public open fun floatField(fieldInfo: FieldInfo, value: Float) {}

    /** Processes a 64-bit double stored field. */
    public open fun doubleField(fieldInfo: FieldInfo, value: Double) {}

    /** Returns whether [fieldInfo] should be read, skipped, or terminate visitation. */
    public abstract fun needsField(fieldInfo: FieldInfo): Status
}

/** Random-access reader for stored documents within a segment or index. */
public interface StoredFields {
    /** Returns the stored fields for segment-local [docId]. */
    public fun document(docId: Int): StoredDocument

    /** Hints that [docId] will be read soon, like Lucene's `StoredFields.prefetch`; does nothing by default. */
    public fun prefetch(docId: Int) {}

    /** Dispatches stored fields for [docId] through [visitor]. */
    public fun document(docId: Int, visitor: StoredFieldVisitor) {
        val doc = document(docId)
        for ((idx, entry) in doc.fields.withIndex()) {
            val info = FieldInfo(entry.name, idx)
            when (visitor.needsField(info)) {
                StoredFieldVisitor.Status.YES -> when (val v = entry.value) {
                    is StoredValue.Text -> visitor.stringField(info, v.value)
                    is StoredValue.Binary -> visitor.binaryField(info, v.value)
                    is StoredValue.IntVal -> visitor.intField(info, v.value)
                    is StoredValue.LongVal -> visitor.longField(info, v.value)
                    is StoredValue.FloatVal -> visitor.floatField(info, v.value)
                    is StoredValue.DoubleVal -> visitor.doubleField(info, v.value)
                }
                StoredFieldVisitor.Status.NO -> Unit
                StoredFieldVisitor.Status.STOP -> return
            }
        }
    }
}

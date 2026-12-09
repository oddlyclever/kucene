package com.oddlyclever.kucene.queryparser.flexible.core.config

/**
 * Typed key identifying entries stored in an [AbstractQueryConfig], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.config.ConfigurationKey`.
 */
public class ConfigurationKey<T> private constructor() {
    public companion object {
        /** Allocates a fresh unique [ConfigurationKey]. */
        public fun <T> newInstance(): ConfigurationKey<T> = ConfigurationKey()
    }
}

/**
 * Map storing typed configuration entries keyed by [ConfigurationKey], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.core.config.AbstractQueryConfig`.
 */
public abstract class AbstractQueryConfig internal constructor() {
    private val configMap = HashMap<ConfigurationKey<*>, Any?>()

    /** Returns the stored value for [key], or `null` if absent. */
    @Suppress("UNCHECKED_CAST")
    public fun <T> get(key: ConfigurationKey<T>): T? = configMap[key] as T?

    /** Returns `true` if [key] has an entry in this configuration. */
    public fun <T> has(key: ConfigurationKey<T>): Boolean = key in configMap

    /** Stores [value] under [key] (or unsets [key] if [value] is `null`). */
    public fun <T> set(key: ConfigurationKey<T>, value: T) {
        if (value == null) {
            unset(key)
        } else {
            configMap[key] = value
        }
    }

    /** Removes [key] and returns `true` if it was previously present. */
    public fun <T> unset(key: ConfigurationKey<T>): Boolean = configMap.remove(key) != null
}

/**
 * Per-field configuration snapshot populated by [FieldConfigListener] instances, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.core.config.FieldConfig`.
 */
public open class FieldConfig(
    private val fieldName: String,
) : AbstractQueryConfig() {
    /** Returns the target field name. */
    public fun getField(): String = fieldName

    override fun toString(): String = "<fieldconfig name=\"$fieldName\"/>"
}

/**
 * Hook invoked by [QueryConfigHandler.getFieldConfig] to populate field-level config attributes,
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.core.config.FieldConfigListener`.
 */
public fun interface FieldConfigListener {
    /** Populates [fieldConfig] for its target field. */
    public fun buildFieldConfig(fieldConfig: FieldConfig)
}

/**
 * Root query configuration container managing registered [FieldConfigListener] hooks, matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.core.config.QueryConfigHandler`.
 */
public abstract class QueryConfigHandler : AbstractQueryConfig() {
    private val listeners = ArrayList<FieldConfigListener>()

    /** Builds a [FieldConfig] for [fieldName] by invoking every registered listener in order. */
    public fun getFieldConfig(fieldName: String): FieldConfig {
        val fc = FieldConfig(fieldName)
        for (listener in listeners) {
            listener.buildFieldConfig(fc)
        }
        return fc
    }

    /** Registers [listener] to populate generated [FieldConfig] objects. */
    public fun addFieldConfigListener(listener: FieldConfigListener) {
        listeners.add(listener)
    }
}

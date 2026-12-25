package com.oddlyclever.kucene.queryparser.flexible.standard.config

import io.github.aughtone.types.locale.Locale
import kotlinx.datetime.TimeZone
import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.queryparser.PointsConfig as KucenePointsConfig
import com.oddlyclever.kucene.queryparser.flexible.core.config.ConfigurationKey
import com.oddlyclever.kucene.queryparser.flexible.core.config.FieldConfig
import com.oddlyclever.kucene.queryparser.flexible.core.config.FieldConfigListener
import com.oddlyclever.kucene.queryparser.flexible.core.config.QueryConfigHandler

/** Alias for [KucenePointsConfig] matching `org.apache.lucene.queryparser.flexible.standard.config.PointsConfig`. */
public typealias PointsConfig = KucenePointsConfig

/**
 * Stores fuzzy query matching parameters (`prefixLength` and `minSimilarity`), matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.config.FuzzyConfig`.
 */
public class FuzzyConfig {
    private var prefixLength: Int = 0
    private var minSimilarity: Float = 2f

    /** Returns the common prefix length required before edit matching (`0` by default). */
    public fun getPrefixLength(): Int = prefixLength

    /** Updates [prefixLength]. */
    public fun setPrefixLength(prefixLength: Int) {
        this.prefixLength = prefixLength
    }

    /** Returns minimum fuzzy similarity / edit distance (`2.0f` by default). */
    public fun getMinSimilarity(): Float = minSimilarity

    /** Updates [minSimilarity]. */
    public fun setMinSimilarity(minSimilarity: Float) {
        this.minSimilarity = minSimilarity
    }
}

/**
 * Pure-Kotlin bidirectional numeric-date converter formatting epoch milliseconds as ISO UTC dates and
 * parsing ISO `YYYY-MM-DD` / compact `yyyyMMdd[HHmmss]` strings to `Long`, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.config.NumberDateFormat`.
 */
public class NumberDateFormat(
    public val resolution: DateTools.Resolution = DateTools.Resolution.DAY,
) {
    /** Formats epoch milliseconds [value] as an ISO-8601 UTC date string (`yyyy-MM-dd`). */
    public fun format(value: Long): String {
        val compact = DateTools.timeToString(value, resolution)
        return when {
            compact.length >= 14 ->
                "${compact.substring(0, 4)}-${compact.substring(4, 6)}-${compact.substring(6, 8)}T${compact.substring(8, 10)}:${compact.substring(10, 12)}:${compact.substring(12, 14)}Z"
            compact.length >= 8 ->
                "${compact.substring(0, 4)}-${compact.substring(4, 6)}-${compact.substring(6, 8)}"
            else -> compact
        }
    }

    /** Parses [source] into epoch milliseconds matching `Long`. */
    public fun parse(source: String): Long {
        val digits = buildString(17) {
            for (c in source.trim()) {
                if (c in '0'..'9') append(c)
            }
        }
        return DateTools.stringToTime(digits)
    }
}

/**
 * Populates [FieldConfig] `BOOST` entries from [StandardQueryConfigHandler.ConfigurationKeys.FIELD_BOOST_MAP],
 * matching Apache Lucene's `FieldBoostMapFCListener`.
 */
public class FieldBoostMapFCListener(
    private val config: QueryConfigHandler,
) : FieldConfigListener {
    override fun buildFieldConfig(fieldConfig: FieldConfig) {
        val fieldBoostMap = config.get(StandardQueryConfigHandler.ConfigurationKeys.FIELD_BOOST_MAP) ?: return
        val boost = fieldBoostMap[fieldConfig.getField()]
        if (boost != null) {
            fieldConfig.set(StandardQueryConfigHandler.ConfigurationKeys.BOOST, boost)
        }
    }
}

/**
 * Populates [FieldConfig] `DATE_RESOLUTION` entries from [FIELD_DATE_RESOLUTION_MAP] or global
 * `DATE_RESOLUTION`, matching Apache Lucene's `FieldDateResolutionFCListener`.
 */
public class FieldDateResolutionFCListener(
    private val config: QueryConfigHandler,
) : FieldConfigListener {
    override fun buildFieldConfig(fieldConfig: FieldConfig) {
        var dateRes = config.get(StandardQueryConfigHandler.ConfigurationKeys.FIELD_DATE_RESOLUTION_MAP)
            ?.get(fieldConfig.getField())
        if (dateRes == null) {
            dateRes = config.get(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION)
        }
        if (dateRes != null) {
            fieldConfig.set(StandardQueryConfigHandler.ConfigurationKeys.DATE_RESOLUTION, dateRes)
        }
    }
}

/**
 * Populates [FieldConfig] `POINTS_CONFIG` entries from [POINTS_CONFIG_MAP], matching Apache
 * Lucene's `PointsConfigListener`.
 */
public class PointsConfigListener(
    private val config: QueryConfigHandler,
) : FieldConfigListener {
    override fun buildFieldConfig(fieldConfig: FieldConfig) {
        val pointsConfigMap = config.get(StandardQueryConfigHandler.ConfigurationKeys.POINTS_CONFIG_MAP) ?: return
        val pointsConfig = pointsConfigMap[fieldConfig.getField()]
        if (pointsConfig != null) {
            fieldConfig.set(StandardQueryConfigHandler.ConfigurationKeys.POINTS_CONFIG, pointsConfig)
        }
    }
}

/**
 * Standard configuration handler holding typed defaults and field listeners for `StandardQueryParser`,
 * matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler`.
 */
public open class StandardQueryConfigHandler : QueryConfigHandler() {
    /** Boolean operator selector matching `StandardQueryConfigHandler.Operator`. */
    public enum class Operator {
        /** Clauses default to required conjunctions (`Occur.Must`). */
        AND,

        /** Clauses default to optional disjunctions (`Occur.Should`). */
        OR,
    }

    /** Typed configuration keys matching `StandardQueryConfigHandler.ConfigurationKeys`. */
    public object ConfigurationKeys {
        /** Enables position increments (`Boolean`). */
        public val ENABLE_POSITION_INCREMENTS: ConfigurationKey<Boolean> = ConfigurationKey.newInstance()

        /** Allows leading `*` / `?` wildcards (`Boolean`). */
        public val ALLOW_LEADING_WILDCARD: ConfigurationKey<Boolean> = ConfigurationKey.newInstance()

        /** Term analysis [Analyzer]. */
        public val ANALYZER: ConfigurationKey<Analyzer> = ConfigurationKey.newInstance()

        /** Default conjunction operator ([Operator]). */
        public val DEFAULT_OPERATOR: ConfigurationKey<Operator> = ConfigurationKey.newInstance()

        /** Default phrase slop (`Int`). */
        public val PHRASE_SLOP: ConfigurationKey<Int> = ConfigurationKey.newInstance()

        /** Multi-term query rewrite method ([MultiTermRewrite]). */
        public val MULTI_TERM_REWRITE_METHOD: ConfigurationKey<MultiTermRewrite> = ConfigurationKey.newInstance()

        /** Default multi-fields array (`Array<CharSequence>`). */
        public val MULTI_FIELDS: ConfigurationKey<Array<CharSequence>> = ConfigurationKey.newInstance()

        /** Field boost map (`Map<String, Float>`). */
        public val FIELD_BOOST_MAP: ConfigurationKey<Map<String, Float>> = ConfigurationKey.newInstance()

        /** Per-field date resolution map (`Map<CharSequence, DateTools.Resolution>`). */
        public val FIELD_DATE_RESOLUTION_MAP: ConfigurationKey<Map<CharSequence, DateTools.Resolution>> =
            ConfigurationKey.newInstance()

        /** Fuzzy query settings ([FuzzyConfig]). */
        public val FUZZY_CONFIG: ConfigurationKey<FuzzyConfig> = ConfigurationKey.newInstance()

        /** Locale whose short date format range bounds are read in ([Locale]); the current locale when unset, or `en-US` where the platform reports none. */
        public val LOCALE: ConfigurationKey<Locale> = ConfigurationKey.newInstance()

        /** Time zone inclusive upper date bounds end their day in ([TimeZone]); the system zone when unset. */
        public val TIMEZONE: ConfigurationKey<TimeZone> = ConfigurationKey.newInstance()

        /** Default [DateTools.Resolution]. */
        public val DATE_RESOLUTION: ConfigurationKey<DateTools.Resolution> = ConfigurationKey.newInstance()

        /** Resolved per-field boost (`Float`). */
        public val BOOST: ConfigurationKey<Float> = ConfigurationKey.newInstance()

        /** Resolved per-field [PointsConfig]. */
        public val POINTS_CONFIG: ConfigurationKey<PointsConfig> = ConfigurationKey.newInstance()

        /** Field-to-[PointsConfig] lookup map (`Map<String, PointsConfig>`). */
        public val POINTS_CONFIG_MAP: ConfigurationKey<Map<String, PointsConfig>> = ConfigurationKey.newInstance()
    }

    init {
        addFieldConfigListener(FieldBoostMapFCListener(this))
        addFieldConfigListener(FieldDateResolutionFCListener(this))
        addFieldConfigListener(PointsConfigListener(this))

        set(ConfigurationKeys.ALLOW_LEADING_WILDCARD, false)
        set(ConfigurationKeys.ENABLE_POSITION_INCREMENTS, false)
        set(ConfigurationKeys.DEFAULT_OPERATOR, Operator.OR)
        set(ConfigurationKeys.PHRASE_SLOP, 0)
        set(ConfigurationKeys.ANALYZER, StandardAnalyzer)
        set(ConfigurationKeys.FUZZY_CONFIG, FuzzyConfig())
        set(ConfigurationKeys.FIELD_BOOST_MAP, emptyMap())
        set(ConfigurationKeys.FIELD_DATE_RESOLUTION_MAP, emptyMap())
        set(ConfigurationKeys.POINTS_CONFIG_MAP, emptyMap())
    }
}

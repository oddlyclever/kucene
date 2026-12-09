package com.oddlyclever.kucene

/**
 * Describes the score computation for one document and query, matching Lucene's `Explanation`.
 *
 * @property isMatch `true` if the explained document matches the query.
 * @property value numeric score contribution of this node (`0.0` when [isMatch] is `false`).
 * @property description human-readable explanation of how [value] was computed.
 * @property details sub-explanations contributing to this node.
 */
public data class Explanation(
    public val isMatch: Boolean,
    public val value: Double,
    public val description: String,
    public val details: List<Explanation> = emptyList(),
) {
    override fun toString(): String = buildString { appendTree(this, 0) }

    private fun appendTree(sb: StringBuilder, depth: Int) {
        repeat(depth) { sb.append("  ") }
        sb.append(value).append(" = ").append(description).append('\n')
        for (detail in details) detail.appendTree(sb, depth + 1)
    }

    public companion object {
        /** Creates a matching [Explanation] with [value], [description], and optional [details]. */
        public fun match(
            value: Double,
            description: String,
            details: List<Explanation> = emptyList(),
        ): Explanation = Explanation(isMatch = true, value = value, description = description, details = details)

        /** Creates a matching [Explanation] with [value], [description], and vararg [details]. */
        public fun match(
            value: Double,
            description: String,
            vararg details: Explanation,
        ): Explanation = Explanation(isMatch = true, value = value, description = description, details = details.toList())

        /** Creates a non-matching [Explanation] with value `0.0`, [description], and optional [details]. */
        public fun noMatch(
            description: String,
            details: List<Explanation> = emptyList(),
        ): Explanation = Explanation(isMatch = false, value = 0.0, description = description, details = details)

        /** Creates a non-matching [Explanation] with value `0.0`, [description], and vararg [details]. */
        public fun noMatch(
            description: String,
            vararg details: Explanation,
        ): Explanation = Explanation(isMatch = false, value = 0.0, description = description, details = details.toList())
    }
}

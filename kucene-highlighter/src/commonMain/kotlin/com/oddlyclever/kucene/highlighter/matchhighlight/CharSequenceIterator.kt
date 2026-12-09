package com.oddlyclever.kucene.highlighter.matchhighlight

/**
 * Character iterator over a [CharSequence] compatible with `BreakIterator` contracts in pure Kotlin
 * Multiplatform, matching Apache Lucene's
 * `org.apache.lucene.search.matchhighlight.CharSequenceIterator`.
 */
public class CharSequenceIterator(
    private val text: CharSequence,
) {
    private val begin: Int = 0
    private val end: Int = text.length
    private var pos: Int = 0

    /** Moves to the beginning index and returns the character there (or [DONE] if empty). */
    public fun first(): Char {
        pos = begin
        return current()
    }

    /** Moves to the last valid character (or `end` if empty) and returns it (or [DONE]). */
    public fun last(): Char {
        pos = if (end != begin) end - 1 else end
        return current()
    }

    /** Moves to [position] within `beginIndex..endIndex` and returns the character there. */
    public fun setIndex(position: Int): Char {
        require(position in begin..end) { "Invalid index" }
        pos = position
        return current()
    }

    /** Returns the character at the current index, or [DONE] if at [end]. */
    public fun current(): Char = if (pos in begin until end) text[pos] else DONE

    /** Advances by one character and returns the new character (or [DONE] upon reaching [end]). */
    public fun next(): Char = if (pos < end - 1) {
        pos++
        text[pos]
    } else {
        pos = end
        DONE
    }

    /** Moves backward by one character and returns it, or [DONE] if already at [begin]. */
    public fun previous(): Char = if (pos > begin) {
        pos--
        text[pos]
    } else {
        DONE
    }

    /** Returns the inclusive start index (`0`). */
    public fun getBeginIndex(): Int = begin

    /** Returns the exclusive end index (`text.length`). */
    public fun getEndIndex(): Int = end

    /** Returns the current cursor index. */
    public fun getIndex(): Int = pos

    /** Returns an independent copy preserving the underlying [CharSequence] and current position. */
    public fun copy(): CharSequenceIterator = CharSequenceIterator(text).also { it.pos = pos }

    public companion object {
        /** Sentinel character returned at end of iteration (`\uFFFF`). */
        public const val DONE: Char = '\uFFFF'
    }
}

package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Extension of StandardTokenizer aware of Wikipedia markup syntax, matching Apache Lucene's
 * `WikipediaTokenizer`.
 *
 * Recognizes internal links (`il`), external links (`el`) and external link URLs (`elu`), citations
 * (`ci`), categories (`c`), bold (`b`), italics (`i`), bold-italics (`bi`), headings (`h`),
 * sub-headings (`sh`), and standard alphanumeric/email/host/number/CJ tokens.
 *
 * @property tokenOutput Tokenization mode: [TOKENS_ONLY] (`0`), [UNTOKENIZED_ONLY] (`1`), or
 *   [BOTH] (`2`).
 * @property untokenizedTypes Token type names (such as [CATEGORY] or [ITALICS]) to collapse when
 *   [tokenOutput] is [UNTOKENIZED_ONLY] or [BOTH].
 */
public class WikipediaTokenizer(
    public val tokenOutput: Int = TOKENS_ONLY,
    public val untokenizedTypes: Set<String> = emptySet(),
) : Analyzer {

    init {
        require(tokenOutput == TOKENS_ONLY || tokenOutput == UNTOKENIZED_ONLY || tokenOutput == BOTH) {
            "tokenOutput must be TOKENS_ONLY, UNTOKENIZED_ONLY or BOTH"
        }
    }

    override fun tokenize(field: String, text: String): List<Token> =
        tokenizeAttributed(field, text).map { it.token }

    /**
     * Tokenizes [text] into [AttributedToken]s carrying Lucene token `type`, `flags` (with
     * [UNTOKENIZED_TOKEN_FLAG] set on collapsed untokenized spans), exact character offsets, and
     * token positions.
     */
    public fun tokenizeAttributed(field: String, text: String): List<AttributedToken> {
        if (text.isEmpty()) return emptyList()
        val scanner = Scanner(text)
        val out = ArrayList<AttributedToken>()
        val pending = ArrayDeque<RawAttributed>()
        var currentPos = -1
        var first = true

        while (true) {
            if (pending.isNotEmpty()) {
                val saved = pending.removeFirst()
                val posInc = saved.posInc
                currentPos += posInc
                out.add(
                    AttributedToken(
                        token = Token(
                            term = saved.term,
                            position = currentPos,
                            startOffset = saved.startOffset,
                            endOffset = saved.endOffset,
                            positionLength = 1,
                        ),
                        type = saved.type,
                        flags = saved.flags,
                    ),
                )
                continue
            }

            val tokenType = scanner.getNextToken()
            if (tokenType == YYEOF) break

            val type = TOKEN_TYPES[tokenType]
            val emitRaw: RawAttributed = if (tokenOutput == TOKENS_ONLY || !untokenizedTypes.contains(type)) {
                val start = scanner.tokenStart
                val term = scanner.currentText()
                RawAttributed(
                    term = term,
                    startOffset = start,
                    endOffset = start + term.length,
                    posInc = 0, // overwritten below from scanner.positionInc
                    type = type,
                    flags = 0,
                )
            } else if (tokenOutput == UNTOKENIZED_ONLY) {
                collapseTokens(scanner, tokenType, type)
            } else {
                collapseAndSaveTokens(scanner, tokenType, type, pending)
            }

            var posInc = scanner.positionInc
            if (first && posInc == 0) {
                posInc = 1
            }
            first = false
            currentPos += posInc
            out.add(
                AttributedToken(
                    token = Token(
                        term = emitRaw.term,
                        position = currentPos,
                        startOffset = emitRaw.startOffset,
                        endOffset = emitRaw.endOffset,
                        positionLength = 1,
                    ),
                    type = emitRaw.type,
                    flags = emitRaw.flags,
                ),
            )
        }
        return out
    }

    private fun collapseTokens(scanner: Scanner, tokenType: Int, type: String): RawAttributed {
        val buffer = StringBuilder(32)
        val firstTerm = scanner.currentText()
        buffer.append(firstTerm)
        val theStart = scanner.tokenStart
        var lastPos = theStart + firstTerm.length
        var numSeen = 0
        var tmpTokType: Int

        while (true) {
            tmpTokType = scanner.getNextToken()
            if (tmpTokType == YYEOF || tmpTokType != tokenType || scanner.numWikiTokensSeen <= numSeen) {
                break
            }
            val currPos = scanner.tokenStart
            for (i in 0 until (currPos - lastPos)) {
                buffer.append(' ')
            }
            val term = scanner.currentText()
            buffer.append(term)
            numSeen++
            lastPos = currPos + term.length
        }

        val collapsed = trimAsciiSpaces(buffer.toString())
        if (tmpTokType != YYEOF) {
            scanner.pushbackCurrentToken()
        }
        return RawAttributed(
            term = collapsed,
            startOffset = theStart,
            endOffset = theStart + collapsed.length,
            posInc = 0,
            type = type,
            flags = UNTOKENIZED_TOKEN_FLAG,
        )
    }

    private fun collapseAndSaveTokens(
        scanner: Scanner,
        tokenType: Int,
        type: String,
        pending: ArrayDeque<RawAttributed>,
    ): RawAttributed {
        val buffer = StringBuilder(32)
        val firstTerm = scanner.currentText()
        buffer.append(firstTerm)
        val theStart = scanner.tokenStart
        var lastPos = theStart + firstTerm.length
        var numSeen = 0
        pending.addLast(
            RawAttributed(
                term = firstTerm,
                startOffset = theStart,
                endOffset = theStart + firstTerm.length,
                posInc = 0,
                type = type,
                flags = 0,
            ),
        )

        var tmpTokType: Int
        while (true) {
            tmpTokType = scanner.getNextToken()
            if (tmpTokType == YYEOF || tmpTokType != tokenType || scanner.numWikiTokensSeen <= numSeen) {
                break
            }
            val currPos = scanner.tokenStart
            for (i in 0 until (currPos - lastPos)) {
                buffer.append(' ')
            }
            val term = scanner.currentText()
            buffer.append(term)
            pending.addLast(
                RawAttributed(
                    term = term,
                    startOffset = currPos,
                    endOffset = currPos + term.length,
                    posInc = scanner.positionInc,
                    type = type,
                    flags = 0,
                ),
            )
            numSeen++
            lastPos = currPos + term.length
        }

        val collapsed = trimAsciiSpaces(buffer.toString())
        if (tmpTokType != YYEOF) {
            scanner.pushbackCurrentToken()
        }
        return RawAttributed(
            term = collapsed,
            startOffset = theStart,
            endOffset = theStart + collapsed.length,
            posInc = 0,
            type = type,
            flags = UNTOKENIZED_TOKEN_FLAG,
        )
    }

    private fun trimAsciiSpaces(s: String): String {
        // Matches String.trim() behavior (code <= ' ')
        var start = 0
        var end = s.length
        while (start < end && s[start].code <= 0x20) start++
        while (end > start && s[end - 1].code <= 0x20) end--
        return s.substring(start, end)
    }

    private class RawAttributed(
        val term: String,
        val startOffset: Int,
        val endOffset: Int,
        val posInc: Int,
        val type: String,
        val flags: Int,
    )

    /**
     * Direct state-machine port of Lucene's JFlex `WikipediaTokenizerImpl` specification.
     */
    private class Scanner(private val text: String) {
        private var state: Int = YYINITIAL
        private var cursor: Int = 0
        var tokenStart: Int = 0
            private set
        var tokenEnd: Int = 0
            private set

        var currentTokType: Int = 0
        var numBalanced: Int = 0
        var positionInc: Int = 1
        var numLinkToks: Int = 0
        var numWikiTokensSeen: Int = 0

        fun currentText(): String = text.substring(tokenStart, tokenEnd)

        fun pushbackCurrentToken() {
            cursor = tokenStart
            tokenEnd = tokenStart
        }

        fun getNextToken(): Int {
            val len = text.length
            while (cursor < len) {
                tokenStart = cursor
                var bestEnd = cursor + 1
                var bestRule = RULE_FALLBACK_CHAR

                fun consider(candidateEnd: Int, ruleId: Int) {
                    if (candidateEnd > bestEnd || (candidateEnd == bestEnd && ruleId < bestRule)) {
                        bestEnd = candidateEnd
                        bestRule = ruleId
                    }
                }

                when (state) {
                    YYINITIAL -> {
                        consider(matchAlphanum(text, cursor), 0)
                        consider(matchApostrophe(text, cursor), 1)
                        consider(matchAcronym(text, cursor), 2)
                        consider(matchCompany(text, cursor), 3)
                        consider(matchEmail(text, cursor), 4)
                        consider(matchNum(text, cursor), 5)
                        consider(matchHost(text, cursor), 6)
                        if (isCJ(text[cursor])) consider(cursor + 1, 7)
                        if (text.startsWith("[[", cursor)) consider(cursor + 2, 8)
                        if (text.startsWith("[[Category:", cursor)) consider(cursor + 11, 9)
                        if (text.startsWith("[[:Category:", cursor)) consider(cursor + 12, 9)
                        if (text[cursor] == '[') consider(cursor + 1, 10)
                        if (text.startsWith("''", cursor)) consider(cursor + 2, 11)
                        if (text.startsWith("==", cursor)) consider(cursor + 2, 12)
                        if (text.startsWith("{{", cursor)) consider(cursor + 2, 13)
                        if (text.startsWith("<ref>", cursor)) consider(cursor + 5, 14)
                        consider(cursor + 1, 15) // [^] in <YYINITIAL>
                        if (text.startsWith("{{Infobox_", cursor) || text.startsWith("{{infobox_", cursor)) {
                            consider(cursor + 10, 15)
                        }
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    INTERNAL_LINK_STATE -> {
                        consider(matchAlphanum(text, cursor), 20)
                        if (text.startsWith("]]", cursor)) consider(cursor + 2, 21)
                        consider(cursor + 1, 22)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    EXTERNAL_LINK_STATE -> {
                        consider(matchExternalUrl(text, cursor), 30)
                        consider(matchAlphanum(text, cursor), 31)
                        if (text[cursor] == ']') consider(cursor + 1, 32)
                        consider(matchWhitespace(text, cursor), 33)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    CATEGORY_STATE -> {
                        consider(matchAlphanum(text, cursor), 40)
                        if (text.startsWith("]]", cursor)) consider(cursor + 2, 41)
                        consider(cursor + 1, 42)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    TWO_SINGLE_QUOTES_STATE -> {
                        if (text[cursor] == '\'') consider(cursor + 1, 50)
                        if (text.startsWith("'''", cursor)) consider(cursor + 3, 51)
                        consider(matchAlphanum(text, cursor), 52)
                        if (text.startsWith("[[", cursor)) consider(cursor + 2, 53)
                        if (text.startsWith("[[Category:", cursor)) consider(cursor + 11, 54)
                        if (text.startsWith("[[:Category:", cursor)) consider(cursor + 12, 54)
                        if (text[cursor] == '[') consider(cursor + 1, 55)
                        consider(cursor + 1, 56)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    THREE_SINGLE_QUOTES_STATE -> {
                        consider(matchAlphanum(text, cursor), 60)
                        if (text.startsWith("[[", cursor)) consider(cursor + 2, 61)
                        if (text.startsWith("[[Category:", cursor)) consider(cursor + 11, 62)
                        if (text.startsWith("[[:Category:", cursor)) consider(cursor + 12, 62)
                        if (text[cursor] == '[') consider(cursor + 1, 63)
                        consider(cursor + 1, 64)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    FIVE_SINGLE_QUOTES_STATE -> {
                        consider(matchAlphanum(text, cursor), 70)
                        if (text.startsWith("[[", cursor)) consider(cursor + 2, 71)
                        if (text.startsWith("[[Category:", cursor)) consider(cursor + 11, 72)
                        if (text.startsWith("[[:Category:", cursor)) consider(cursor + 12, 72)
                        if (text[cursor] == '[') consider(cursor + 1, 73)
                        consider(cursor + 1, 74)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    DOUBLE_EQUALS_STATE -> {
                        if (text[cursor] == '=') consider(cursor + 1, 80)
                        consider(matchAlphanum(text, cursor), 81)
                        if (text.startsWith("==", cursor)) consider(cursor + 2, 82)
                        consider(cursor + 1, 83)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    DOUBLE_BRACE_STATE -> {
                        consider(matchAlphanum(text, cursor), 90)
                        if (text.startsWith("}}", cursor)) consider(cursor + 2, 91)
                        if (text.startsWith("</ref>", cursor)) consider(cursor + 6, 92)
                        consider(cursor + 1, 93)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }

                    STRING -> {
                        if (text.startsWith("'''''", cursor)) consider(cursor + 5, 100)
                        if (text.startsWith("'''", cursor)) consider(cursor + 3, 101)
                        if (text.startsWith("''", cursor)) consider(cursor + 2, 102)
                        if (text.startsWith("===", cursor)) consider(cursor + 3, 103)
                        consider(matchAlphanum(text, cursor), 104)
                        if (text.startsWith("[[", cursor)) consider(cursor + 2, 105)
                        if (text.startsWith("[[Category:", cursor)) consider(cursor + 11, 106)
                        if (text.startsWith("[[:Category:", cursor)) consider(cursor + 12, 106)
                        if (text[cursor] == '[') consider(cursor + 1, 107)
                        if (text[cursor] == '|') consider(cursor + 1, 108)
                        consider(cursor + 1, 109)
                        consider(matchTags(text, cursor), RULE_FALLBACK_TAGS)
                    }
                }

                tokenEnd = bestEnd
                cursor = bestEnd

                when (bestRule) {
                    // YYINITIAL
                    0 -> { positionInc = 1; return ALPHANUM_ID }
                    1 -> { positionInc = 1; return APOSTROPHE_ID }
                    2 -> { positionInc = 1; return ACRONYM_ID }
                    3 -> { positionInc = 1; return COMPANY_ID }
                    4 -> { positionInc = 1; return EMAIL_ID }
                    5 -> { positionInc = 1; return NUM_ID }
                    6 -> { positionInc = 1; return HOST_ID }
                    7 -> { positionInc = 1; return CJ_ID }
                    8 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        currentTokType = INTERNAL_LINK_ID
                        state = INTERNAL_LINK_STATE
                    }
                    9 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        currentTokType = CATEGORY_ID
                        state = CATEGORY_STATE
                    }
                    10 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        currentTokType = EXTERNAL_LINK_URL_ID
                        state = EXTERNAL_LINK_STATE
                    }
                    11 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        if (numBalanced == 0) {
                            numBalanced++
                            state = TWO_SINGLE_QUOTES_STATE
                        } else {
                            numBalanced = 0
                        }
                    }
                    12 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        state = DOUBLE_EQUALS_STATE
                    }
                    13 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        currentTokType = CITATION_ID
                        state = DOUBLE_BRACE_STATE
                    }
                    14 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                        currentTokType = CITATION_ID
                        state = DOUBLE_BRACE_STATE
                    }
                    15 -> {
                        numWikiTokensSeen = 0
                        positionInc = 1
                    }

                    // INTERNAL_LINK_STATE
                    20 -> {
                        state = INTERNAL_LINK_STATE
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    21 -> {
                        numLinkToks = 0
                        state = YYINITIAL
                    }
                    22 -> {
                        positionInc = 1
                    }

                    // EXTERNAL_LINK_STATE
                    30 -> {
                        positionInc = 1
                        numWikiTokensSeen++
                        state = EXTERNAL_LINK_STATE
                        return currentTokType
                    }
                    31 -> {
                        positionInc = if (numLinkToks == 0) 0 else 1
                        numWikiTokensSeen++
                        currentTokType = EXTERNAL_LINK_ID
                        state = EXTERNAL_LINK_STATE
                        numLinkToks++
                        return currentTokType
                    }
                    32 -> {
                        numLinkToks = 0
                        positionInc = 0
                        state = YYINITIAL
                    }
                    33 -> {
                        positionInc = 1
                    }

                    // CATEGORY_STATE
                    40 -> {
                        state = CATEGORY_STATE
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    41 -> {
                        state = YYINITIAL
                    }
                    42 -> {
                        positionInc = 1
                    }

                    // TWO_SINGLE_QUOTES_STATE
                    50 -> {
                        currentTokType = BOLD_ID
                        state = THREE_SINGLE_QUOTES_STATE
                    }
                    51 -> {
                        currentTokType = BOLD_ITALICS_ID
                        state = FIVE_SINGLE_QUOTES_STATE
                    }
                    52 -> {
                        currentTokType = ITALICS_ID
                        numWikiTokensSeen++
                        state = STRING
                        return currentTokType
                    }
                    53 -> {
                        currentTokType = INTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = INTERNAL_LINK_STATE
                    }
                    54 -> {
                        currentTokType = CATEGORY_ID
                        numWikiTokensSeen = 0
                        state = CATEGORY_STATE
                    }
                    55 -> {
                        currentTokType = EXTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = EXTERNAL_LINK_STATE
                    }
                    56 -> Unit

                    // THREE_SINGLE_QUOTES_STATE
                    60 -> {
                        state = STRING
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    61 -> {
                        currentTokType = INTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = INTERNAL_LINK_STATE
                    }
                    62 -> {
                        currentTokType = CATEGORY_ID
                        numWikiTokensSeen = 0
                        state = CATEGORY_STATE
                    }
                    63 -> {
                        currentTokType = EXTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = EXTERNAL_LINK_STATE
                    }
                    64 -> Unit

                    // FIVE_SINGLE_QUOTES_STATE
                    70 -> {
                        state = STRING
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    71 -> {
                        currentTokType = INTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = INTERNAL_LINK_STATE
                    }
                    72 -> {
                        currentTokType = CATEGORY_ID
                        numWikiTokensSeen = 0
                        state = CATEGORY_STATE
                    }
                    73 -> {
                        currentTokType = EXTERNAL_LINK_ID
                        numWikiTokensSeen = 0
                        state = EXTERNAL_LINK_STATE
                    }
                    74 -> Unit

                    // DOUBLE_EQUALS_STATE
                    80 -> {
                        currentTokType = SUB_HEADING_ID
                        numWikiTokensSeen = 0
                        state = STRING
                    }
                    81 -> {
                        currentTokType = HEADING_ID
                        state = DOUBLE_EQUALS_STATE
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    82 -> {
                        state = YYINITIAL
                    }
                    83 -> Unit

                    // DOUBLE_BRACE_STATE
                    90 -> {
                        state = DOUBLE_BRACE_STATE
                        numWikiTokensSeen = 0
                        return currentTokType
                    }
                    91, 92 -> {
                        state = YYINITIAL
                    }
                    93 -> Unit

                    // STRING
                    100, 101, 102, 103 -> {
                        numBalanced = 0
                        currentTokType = ALPHANUM_ID
                        state = YYINITIAL
                    }
                    104 -> {
                        state = STRING
                        numWikiTokensSeen++
                        return currentTokType
                    }
                    105 -> {
                        numBalanced = 0
                        numWikiTokensSeen = 0
                        currentTokType = INTERNAL_LINK_ID
                        state = INTERNAL_LINK_STATE
                    }
                    106 -> {
                        numBalanced = 0
                        numWikiTokensSeen = 0
                        currentTokType = CATEGORY_ID
                        state = CATEGORY_STATE
                    }
                    107 -> {
                        numBalanced = 0
                        numWikiTokensSeen = 0
                        currentTokType = EXTERNAL_LINK_ID
                        state = EXTERNAL_LINK_STATE
                    }
                    108 -> {
                        state = STRING
                        return currentTokType
                    }
                    109 -> Unit

                    // Fallback / TAGS
                    else -> Unit
                }
            }
            return YYEOF
        }

        private companion object {
            const val YYINITIAL = 0
            const val CATEGORY_STATE = 1
            const val INTERNAL_LINK_STATE = 2
            const val EXTERNAL_LINK_STATE = 3
            const val TWO_SINGLE_QUOTES_STATE = 4
            const val THREE_SINGLE_QUOTES_STATE = 5
            const val FIVE_SINGLE_QUOTES_STATE = 6
            const val DOUBLE_EQUALS_STATE = 7
            const val DOUBLE_BRACE_STATE = 8
            const val STRING = 9

            const val RULE_FALLBACK_CHAR = 998
            const val RULE_FALLBACK_TAGS = 999
        }
    }

    public companion object {
        /** Token type for Wikipedia internal links (`[[...]]`). */
        public const val INTERNAL_LINK: String = "il"

        /** Token type for Wikipedia external link display words (`[http://... text]`). */
        public const val EXTERNAL_LINK: String = "el"

        /** Token type for the URL portion of an external link (`[http://... text]`). */
        public const val EXTERNAL_LINK_URL: String = "elu"

        /** Token type for citations (`{{...}}` and `<ref>...</ref>`). */
        public const val CITATION: String = "ci"

        /** Token type for categories (`[[Category:...]]` and `[[:Category:...]]`). */
        public const val CATEGORY: String = "c"

        /** Token type for bold text (`'''...'''`). */
        public const val BOLD: String = "b"

        /** Token type for italic text (`''...''`). */
        public const val ITALICS: String = "i"

        /** Token type for bold-italic text (`'''''...'''''`). */
        public const val BOLD_ITALICS: String = "bi"

        /** Token type for level-2 headings (`==...==`). */
        public const val HEADING: String = "h"

        /** Token type for level-3 sub-headings (`===...===`). */
        public const val SUB_HEADING: String = "sh"

        public const val ALPHANUM_ID: Int = 0
        public const val APOSTROPHE_ID: Int = 1
        public const val ACRONYM_ID: Int = 2
        public const val COMPANY_ID: Int = 3
        public const val EMAIL_ID: Int = 4
        public const val HOST_ID: Int = 5
        public const val NUM_ID: Int = 6
        public const val CJ_ID: Int = 7
        public const val INTERNAL_LINK_ID: Int = 8
        public const val EXTERNAL_LINK_ID: Int = 9
        public const val CITATION_ID: Int = 10
        public const val CATEGORY_ID: Int = 11
        public const val BOLD_ID: Int = 12
        public const val ITALICS_ID: Int = 13
        public const val BOLD_ITALICS_ID: Int = 14
        public const val HEADING_ID: Int = 15
        public const val SUB_HEADING_ID: Int = 16
        public const val EXTERNAL_LINK_URL_ID: Int = 17

        /** Token type names indexed by token type ID constants. */
        public val TOKEN_TYPES: List<String> = listOf(
            "<ALPHANUM>",
            "<APOSTROPHE>",
            "<ACRONYM>",
            "<COMPANY>",
            "<EMAIL>",
            "<HOST>",
            "<NUM>",
            "<CJ>",
            INTERNAL_LINK,
            EXTERNAL_LINK,
            CITATION,
            CATEGORY,
            BOLD,
            ITALICS,
            BOLD_ITALICS,
            HEADING,
            SUB_HEADING,
            EXTERNAL_LINK_URL,
        )

        /** Only output individual tokens. */
        public const val TOKENS_ONLY: Int = 0

        /** Only output collapsed untokenized spans for [untokenizedTypes]. */
        public const val UNTOKENIZED_ONLY: Int = 1

        /** Output both the collapsed untokenized token and its individual split tokens. */
        public const val BOTH: Int = 2

        /** Bit flag set on collapsed untokenized tokens when [tokenOutput] is not [TOKENS_ONLY]. */
        public const val UNTOKENIZED_TOKEN_FLAG: Int = 1

        private const val YYEOF: Int = -1

        private fun isLetter(ch: Char): Boolean {
            val c = ch.code
            return c in 0x0041..0x005A ||
                c in 0x0061..0x007A ||
                c in 0x00C0..0x00D6 ||
                c in 0x00D8..0x00F6 ||
                c in 0x00F8..0x1FFF ||
                c in 0xFFA0..0xFFDC
        }

        private fun isDigit(ch: Char): Boolean {
            val c = ch.code
            return c in 0x0030..0x0039 ||
                c in 0x0660..0x0669 ||
                c in 0x06F0..0x06F9 ||
                c in 0x0966..0x096F ||
                c in 0x09E6..0x09EF ||
                c in 0x0A66..0x0A6F ||
                c in 0x0AE6..0x0AEF ||
                c in 0x0B66..0x0B6F ||
                c in 0x0BE7..0x0BEF ||
                c in 0x0C66..0x0C6F ||
                c in 0x0CE6..0x0CEF ||
                c in 0x0D66..0x0D6F ||
                c in 0x0E50..0x0E59 ||
                c in 0x0ED0..0x0ED9 ||
                c in 0x1040..0x1049
        }

        private fun isKorean(ch: Char): Boolean {
            val c = ch.code
            return c in 0xAC00..0xD7AF || c in 0x1100..0x11FF
        }

        private fun isCJ(ch: Char): Boolean {
            val c = ch.code
            return c in 0x3040..0x318F ||
                c in 0x31F0..0x31FF ||
                c in 0x3300..0x337F ||
                c in 0x3400..0x4DBF ||
                c in 0x4E00..0x9FFF ||
                c in 0xF900..0xFAFF ||
                c in 0xFF65..0xFF9F
        }

        private fun isAlphanumChar(ch: Char): Boolean = isLetter(ch) || isDigit(ch) || isKorean(ch)

        private fun isP(ch: Char): Boolean =
            ch == '_' || ch == '-' || ch == '/' || ch == '.' || ch == ','

        private fun isWhitespaceChar(ch: Char): Boolean =
            ch == ' ' || ch == '\r' || ch == '\n' || ch == '\t' || ch == '\u000C'

        private fun matchAlpha(s: String, start: Int): Int {
            var p = start
            val n = s.length
            while (p < n && isLetter(s[p])) p++
            return if (p > start) p else -1
        }

        private fun matchAlphanum(s: String, start: Int): Int {
            var p = start
            val n = s.length
            while (p < n && isAlphanumChar(s[p])) p++
            return if (p > start) p else -1
        }

        private fun matchHasDigit(s: String, start: Int): Int {
            var p = start
            val n = s.length
            var hasDigit = false
            while (p < n) {
                val ch = s[p]
                if (isDigit(ch)) {
                    hasDigit = true
                    p++
                } else if (isLetter(ch)) {
                    p++
                } else {
                    break
                }
            }
            return if (hasDigit) p else -1
        }

        private fun matchApostrophe(s: String, start: Int): Int {
            val n = s.length
            var p = matchAlpha(s, start)
            if (p < 0) return -1
            var count = 0
            while (p < n && s[p] == '\'') {
                val next = matchAlpha(s, p + 1)
                if (next < 0) break
                p = next
                count++
            }
            return if (count >= 1) p else -1
        }

        private fun matchAcronym(s: String, start: Int): Int {
            val n = s.length
            val p0 = matchAlpha(s, start)
            if (p0 < 0 || p0 >= n || s[p0] != '.') return -1
            var p = p0 + 1
            var count = 0
            while (true) {
                val segEnd = matchAlpha(s, p)
                if (segEnd < 0 || segEnd >= n || s[segEnd] != '.') break
                p = segEnd + 1
                count++
            }
            return if (count >= 1) p else -1
        }

        private fun matchCompany(s: String, start: Int): Int {
            val n = s.length
            val p0 = matchAlpha(s, start)
            if (p0 < 0 || p0 >= n) return -1
            val sep = s[p0]
            if (sep != '&' && sep != '@') return -1
            return matchAlpha(s, p0 + 1)
        }

        private fun matchEmail(s: String, start: Int): Int {
            val n = s.length
            var p = matchAlphanum(s, start)
            if (p < 0) return -1
            while (p < n && (s[p] == '.' || s[p] == '-' || s[p] == '_')) {
                val next = matchAlphanum(s, p + 1)
                if (next < 0) break
                p = next
            }
            if (p >= n || s[p] != '@') return -1
            p = matchAlphanum(s, p + 1)
            if (p < 0) return -1
            var domainSegs = 0
            while (p < n && (s[p] == '.' || s[p] == '-')) {
                val next = matchAlphanum(s, p + 1)
                if (next < 0) break
                p = next
                domainSegs++
            }
            return if (domainSegs >= 1) p else -1
        }

        private fun matchHost(s: String, start: Int): Int {
            val n = s.length
            var p = matchAlphanum(s, start)
            if (p < 0) return -1
            var dots = 0
            while (p < n && s[p] == '.') {
                val next = matchAlphanum(s, p + 1)
                if (next < 0) break
                p = next
                dots++
            }
            return if (dots >= 1) p else -1
        }

        private fun matchNum(s: String, start: Int): Int {
            val n = s.length
            // Alternating segments separated by P: (A, D, A, ...) or (D, A, D, ...)
            // At least 2 segments required.
            var p = matchAlphanum(s, start)
            if (p < 0) return -1
            var evenIsD = matchHasDigit(s, start) == p
            var patternAD = true // even=A, odd=D
            var patternDA = evenIsD // even=D, odd=A
            var segIdx = 0
            var bestEnd = -1

            while (p < n && isP(s[p])) {
                val segStart = p + 1
                val nextA = matchAlphanum(s, segStart)
                if (nextA < 0) break
                val nextDMatchesFull = matchHasDigit(s, segStart) == nextA
                segIdx++
                if (segIdx % 2 == 1) {
                    if (!nextDMatchesFull) patternAD = false
                } else {
                    if (!nextDMatchesFull) patternDA = false
                }
                p = nextA
                if (patternAD || patternDA) {
                    bestEnd = p
                }
            }
            return bestEnd
        }

        private fun matchWhitespace(s: String, start: Int): Int {
            val n = s.length
            if (start >= n) return -1
            return if (s[start] == '\r' && start + 1 < n && s[start + 1] == '\n') {
                start + 2
            } else if (isWhitespaceChar(s[start])) {
                start + 1
            } else {
                -1
            }
        }

        private fun matchTags(s: String, start: Int): Int {
            val n = s.length
            if (start >= n || s[start] != '<') return -1
            var p = start + 1
            if (p < n && s[p] == '/') p++
            p = matchAlphanum(s, p)
            if (p < 0) return -1
            while (p < n && s[p] != '>') {
                var q = p
                while (q < n) {
                    val wsEnd = matchWhitespace(s, q)
                    if (wsEnd > 0) q = wsEnd else break
                }
                q = matchAlphanum(s, q)
                if (q < 0 || q + 2 >= n || s[q] != '=' || s[q + 1] != '"') return -1
                q = matchAlphanum(s, q + 2)
                if (q < 0 || q >= n || s[q] != '"') return -1
                p = q + 1
            }
            return if (p < n && s[p] == '>') p + 1 else -1
        }

        private fun matchExternalUrl(s: String, start: Int): Int {
            val p = when {
                s.startsWith("http://", start) -> start + 7
                s.startsWith("https://", start) -> start + 8
                else -> return -1
            }
            val hostEnd = matchHost(s, p)
            if (hostEnd < 0) return -1
            var q = hostEnd
            val n = s.length
            while (q < n) {
                val ch = s[q]
                if (isAlphanumChar(ch) || isP(ch) || ch == '?' || ch == '&' || ch == '=' || ch == '#') {
                    q++
                } else {
                    break
                }
            }
            return q
        }
    }
}

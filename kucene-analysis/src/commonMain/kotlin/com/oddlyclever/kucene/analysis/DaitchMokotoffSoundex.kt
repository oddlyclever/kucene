package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Daitch-Mokotoff Soundex phonetic encoder matching Apache Commons Codec's
 * `DaitchMokotoffSoundex` (as used by Apache Lucene's `DaitchMokotoffSoundexFilter`).
 *
 * Encodes words (especially Slavic and Germanic names) into 6-digit phonetic codes. Use [encode]
 * for the primary non-branching code, or [soundex] / [soundexCodes] when consonant branching
 * alternatives (`'|'`-separated in [soundex]) are desired.
 *
 * @property folding When `true`, folds supported diacritics (e.g. umlauts, `ß`, Polish `ł`,
 *   accented vowels) to ASCII before applying phonetic rules.
 */
public class DaitchMokotoffSoundex(
    public val folding: Boolean = true,
) : PhoneticEncoder {

    /** Returns the single primary 6-digit Daitch-Mokotoff code for [value]. */
    override fun encode(value: String): String =
        soundexBranches(value, branching = false).first()

    /**
     * Returns all 6-digit Daitch-Mokotoff codes for [value] (expanding branching rules),
     * joined by `'|'`.
     */
    public fun soundex(value: String): String =
        soundexBranches(value, branching = true).joinToString("|")

    /**
     * Returns all unique 6-digit Daitch-Mokotoff codes for [value] in deterministic branch order.
     */
    public fun soundexCodes(value: String): List<String> =
        soundexBranches(value, branching = true)

    private fun cleanup(input: String): String {
        val sb = StringBuilder(input.length)
        for (raw in input) {
            if (raw.isWhitespace()) continue
            val lower = raw.lowercaseChar()
            val mapped = if (folding) (FOLDINGS[lower] ?: lower) else lower
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun soundexBranches(source: String, branching: Boolean): List<String> {
        val input = cleanup(source)
        val currentBranches = LinkedHashSet<Branch>()
        currentBranches.add(Branch())

        var lastChar = '\u0000'
        var index = 0
        while (index < input.length) {
            val ch = input[index]
            if (ch.isWhitespace()) {
                index++
                continue
            }

            val rules = RULES[ch]
            if (rules == null) {
                index++
                continue
            }

            val nextBranches = if (branching) ArrayList<Branch>() else null
            val inputContext = input.substring(index)

            for (rule in rules) {
                if (rule.matches(inputContext)) {
                    if (branching) {
                        nextBranches!!.clear()
                    }
                    val replacements = rule.getReplacements(inputContext, isStart = lastChar == '\u0000')
                    val branchingRequired = replacements.size > 1 && branching

                    for (branch in currentBranches) {
                        for (nextReplacement in replacements) {
                            val nextBranch = if (branchingRequired) branch.createBranch() else branch
                            val force = (lastChar == 'm' && ch == 'n') || (lastChar == 'n' && ch == 'm')
                            nextBranch.processNextReplacement(nextReplacement, force)
                            if (!branching) {
                                break
                            }
                            nextBranches!!.add(nextBranch)
                        }
                    }

                    if (branching) {
                        currentBranches.clear()
                        currentBranches.addAll(nextBranches!!)
                    }
                    index += rule.pattern.length - 1
                    break
                }
            }

            lastChar = ch
            index++
        }

        val result = ArrayList<String>(currentBranches.size)
        for (branch in currentBranches) {
            branch.finish()
            result.add(branch.toString())
        }
        return result
    }

    private class Branch {
        private val builder = StringBuilder()
        private var lastReplacement: String? = null
        private var cachedString: String? = null

        fun createBranch(): Branch {
            val branch = Branch()
            branch.builder.append(toString())
            branch.lastReplacement = lastReplacement
            return branch
        }

        fun finish() {
            while (builder.length < MAX_LENGTH) {
                builder.append('0')
                cachedString = null
            }
        }

        fun processNextReplacement(replacement: String, forceAppend: Boolean) {
            val append = lastReplacement == null || !lastReplacement!!.endsWith(replacement) || forceAppend
            if (append && builder.length < MAX_LENGTH) {
                builder.append(replacement)
                if (builder.length > MAX_LENGTH) {
                    builder.deleteRange(MAX_LENGTH, builder.length)
                }
                cachedString = null
            }
            lastReplacement = replacement
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Branch) return false
            return toString() == other.toString()
        }

        override fun hashCode(): Int = toString().hashCode()

        override fun toString(): String {
            var s = cachedString
            if (s == null) {
                s = builder.toString()
                cachedString = s
            }
            return s
        }
    }

    private class Rule(
        val pattern: String,
        atStart: String,
        beforeVowel: String,
        other: String,
    ) {
        private val replacementAtStart: List<String> = atStart.split('|')
        private val replacementBeforeVowel: List<String> = beforeVowel.split('|')
        private val replacementDefault: List<String> = other.split('|')

        fun matches(context: String): Boolean = context.startsWith(pattern)

        fun getReplacements(context: String, isStart: Boolean): List<String> {
            if (isStart) return replacementAtStart
            val nextIndex = pattern.length
            val nextIsVowel = nextIndex < context.length && isVowel(context[nextIndex])
            return if (nextIsVowel) replacementBeforeVowel else replacementDefault
        }

        private fun isVowel(ch: Char): Boolean =
            ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u'
    }

    private companion object {
        const val MAX_LENGTH: Int = 6

        val FOLDINGS: Map<Char, Char> = mapOf(
            'ß' to 's',
            'à' to 'a',
            'á' to 'a',
            'â' to 'a',
            'ã' to 'a',
            'ä' to 'a',
            'å' to 'a',
            'æ' to 'a',
            'ç' to 'c',
            'è' to 'e',
            'é' to 'e',
            'ê' to 'e',
            'ë' to 'e',
            'ì' to 'i',
            'í' to 'i',
            'î' to 'i',
            'ï' to 'i',
            'ð' to 'd',
            'ñ' to 'n',
            'ò' to 'o',
            'ó' to 'o',
            'ô' to 'o',
            'õ' to 'o',
            'ö' to 'o',
            'ø' to 'o',
            'ù' to 'u',
            'ú' to 'u',
            'û' to 'u',
            'ý' to 'y',
            'þ' to 'b',
            'ÿ' to 'y',
            'ć' to 'c',
            'ł' to 'l',
            'ś' to 's',
            'ż' to 'z',
            'ź' to 'z',
        )

        val RULES: Map<Char, List<Rule>> = buildRules()

        fun buildRules(): Map<Char, List<Rule>> {
            val raw = listOf(
                // Vowels
                Rule("a", "0", "", ""),
                Rule("e", "0", "", ""),
                Rule("i", "0", "", ""),
                Rule("o", "0", "", ""),
                Rule("u", "0", "", ""),
                // Consonants
                Rule("b", "7", "7", "7"),
                Rule("d", "3", "3", "3"),
                Rule("f", "7", "7", "7"),
                Rule("g", "5", "5", "5"),
                Rule("h", "5", "5", ""),
                Rule("k", "5", "5", "5"),
                Rule("l", "8", "8", "8"),
                Rule("m", "6", "6", "6"),
                Rule("n", "6", "6", "6"),
                Rule("p", "7", "7", "7"),
                Rule("q", "5", "5", "5"),
                Rule("r", "9", "9", "9"),
                Rule("s", "4", "4", "4"),
                Rule("t", "3", "3", "3"),
                Rule("v", "7", "7", "7"),
                Rule("w", "7", "7", "7"),
                Rule("x", "5", "54", "54"),
                Rule("y", "1", "", ""),
                Rule("z", "4", "4", "4"),
                // Romanian t-cedilla and t-comma
                Rule("\u0163", "3|4", "3|4", "3|4"),
                Rule("\u021B", "3|4", "3|4", "3|4"),
                // Polish e-ogonek and a-ogonek
                Rule("\u0119", "", "", "|6"),
                Rule("\u0105", "", "", "|6"),
                // Multi-character terms
                Rule("schtsch", "2", "4", "4"),
                Rule("schtsh", "2", "4", "4"),
                Rule("schtch", "2", "4", "4"),
                Rule("shtch", "2", "4", "4"),
                Rule("shtsh", "2", "4", "4"),
                Rule("stsch", "2", "4", "4"),
                Rule("ttsch", "4", "4", "4"),
                Rule("zhdzh", "2", "4", "4"),
                Rule("shch", "2", "4", "4"),
                Rule("scht", "2", "43", "43"),
                Rule("schd", "2", "43", "43"),
                Rule("stch", "2", "4", "4"),
                Rule("strz", "2", "4", "4"),
                Rule("strs", "2", "4", "4"),
                Rule("stsh", "2", "4", "4"),
                Rule("szcz", "2", "4", "4"),
                Rule("szcs", "2", "4", "4"),
                Rule("ttch", "4", "4", "4"),
                Rule("tsch", "4", "4", "4"),
                Rule("ttsz", "4", "4", "4"),
                Rule("zdzh", "2", "4", "4"),
                Rule("zsch", "4", "4", "4"),
                Rule("chs", "5", "54", "54"),
                Rule("csz", "4", "4", "4"),
                Rule("czs", "4", "4", "4"),
                Rule("drz", "4", "4", "4"),
                Rule("drs", "4", "4", "4"),
                Rule("dsh", "4", "4", "4"),
                Rule("dsz", "4", "4", "4"),
                Rule("dzh", "4", "4", "4"),
                Rule("dzs", "4", "4", "4"),
                Rule("sch", "4", "4", "4"),
                Rule("sht", "2", "43", "43"),
                Rule("szt", "2", "43", "43"),
                Rule("shd", "2", "43", "43"),
                Rule("szd", "2", "43", "43"),
                Rule("tch", "4", "4", "4"),
                Rule("trz", "4", "4", "4"),
                Rule("trs", "4", "4", "4"),
                Rule("tsh", "4", "4", "4"),
                Rule("tts", "4", "4", "4"),
                Rule("ttz", "4", "4", "4"),
                Rule("tzs", "4", "4", "4"),
                Rule("tsz", "4", "4", "4"),
                Rule("zdz", "2", "4", "4"),
                Rule("zhd", "2", "43", "43"),
                Rule("zsh", "4", "4", "4"),
                Rule("ai", "0", "1", ""),
                Rule("aj", "0", "1", ""),
                Rule("ay", "0", "1", ""),
                Rule("au", "0", "7", ""),
                Rule("cz", "4", "4", "4"),
                Rule("cs", "4", "4", "4"),
                Rule("ds", "4", "4", "4"),
                Rule("dz", "4", "4", "4"),
                Rule("dt", "3", "3", "3"),
                Rule("ei", "0", "1", ""),
                Rule("ej", "0", "1", ""),
                Rule("ey", "0", "1", ""),
                Rule("eu", "1", "1", ""),
                Rule("fb", "7", "7", "7"),
                Rule("ia", "1", "", ""),
                Rule("ie", "1", "", ""),
                Rule("io", "1", "", ""),
                Rule("iu", "1", "", ""),
                Rule("ks", "5", "54", "54"),
                Rule("kh", "5", "5", "5"),
                Rule("mn", "66", "66", "66"),
                Rule("nm", "66", "66", "66"),
                Rule("oi", "0", "1", ""),
                Rule("oj", "0", "1", ""),
                Rule("oy", "0", "1", ""),
                Rule("pf", "7", "7", "7"),
                Rule("ph", "7", "7", "7"),
                Rule("sh", "4", "4", "4"),
                Rule("sc", "2", "4", "4"),
                Rule("st", "2", "43", "43"),
                Rule("sd", "2", "43", "43"),
                Rule("sz", "4", "4", "4"),
                Rule("th", "3", "3", "3"),
                Rule("ts", "4", "4", "4"),
                Rule("tc", "4", "4", "4"),
                Rule("tz", "4", "4", "4"),
                Rule("ui", "0", "1", ""),
                Rule("uj", "0", "1", ""),
                Rule("uy", "0", "1", ""),
                Rule("ue", "0", "1", ""),
                Rule("zd", "2", "43", "43"),
                Rule("zh", "4", "4", "4"),
                Rule("zs", "4", "4", "4"),
                // Branching cases
                Rule("c", "4|5", "4|5", "4|5"),
                Rule("ch", "4|5", "4|5", "4|5"),
                Rule("ck", "5|45", "5|45", "5|45"),
                Rule("rs", "4|94", "4|94", "4|94"),
                Rule("rz", "4|94", "4|94", "4|94"),
                Rule("j", "1|4", "|4", "|4"),
            )
            val grouped = HashMap<Char, MutableList<Rule>>()
            for (rule in raw) {
                val key = rule.pattern[0]
                val list = grouped.getOrPut(key) { ArrayList() }
                list.add(rule)
            }
            for (list in grouped.values) {
                list.sortByDescending { it.pattern.length }
            }
            return grouped
        }
    }
}

/**
 * [TokenFilter] computing Daitch-Mokotoff Soundex codes via [DaitchMokotoffSoundex], matching
 * Apache Lucene's `DaitchMokotoffSoundexFilter`.
 *
 * When [inject] is `true`, each non-empty token is emitted followed by each branching phonetic code
 * at the same [Token.position]. When [inject] is `false`, the token term is replaced by the encoded
 * branch code(s) at the same [Token.position].
 */
public class DaitchMokotoffSoundexFilter(
    public val inject: Boolean = true,
) : TokenFilter {
    private val encoder = DaitchMokotoffSoundex()

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (token in tokens) {
            if (token.term.isEmpty()) {
                out.add(token)
                continue
            }
            val codes = encoder.soundexCodes(token.term).filter { it.isNotEmpty() }
            if (inject) {
                out.add(token)
                for (code in codes) {
                    out.add(token.copy(term = code, positionLength = 1))
                }
            } else {
                if (codes.isEmpty()) {
                    out.add(token)
                } else {
                    for (code in codes) {
                        out.add(token.copy(term = code, positionLength = 1))
                    }
                }
            }
        }
        return out
    }
}

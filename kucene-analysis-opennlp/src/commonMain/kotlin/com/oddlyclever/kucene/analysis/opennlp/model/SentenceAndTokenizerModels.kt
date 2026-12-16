package com.oddlyclever.kucene.analysis.opennlp.model

import com.oddlyclever.kucene.analysis.opennlp.internal.MiniXmlParser

internal class AbbreviationDictionary private constructor(
    private val entries: Set<String>,
    private val caseSensitive: Boolean,
) {
    fun contains(word: String): Boolean =
        if (caseSensitive) word in entries else word.lowercase() in entries

    fun maxTokenCount(): Int = entries.maxOfOrNull { it.count { ch -> ch == ' ' } + 1 } ?: 0

    companion object {
        fun parseXmlOrEmpty(bytes: ByteArray?): AbbreviationDictionary {
            if (bytes == null) return AbbreviationDictionary(emptySet(), caseSensitive = false)
            val root = MiniXmlParser.parse(bytes.decodeToString())
            val caseSensitive = root.attributes["case_sensitive"]?.toBooleanStrictOrNull() ?: true
            val set = HashSet<String>()
            for (entryEl in root.children) {
                if (entryEl.name == "entry") {
                    val tokens = entryEl.children
                        .filter { it.name == "token" }
                        .joinToString(" ") { it.text }
                        .ifEmpty { entryEl.text }
                    if (tokens.isNotEmpty()) {
                        set.add(if (caseSensitive) tokens else tokens.lowercase())
                    }
                }
            }
            return AbbreviationDictionary(set, caseSensitive)
        }
    }
}

/**
 * OpenNLP sentence detection binary model (`.bin`), matching `opennlp.tools.sentdetect.SentenceModel`.
 */
public class SentenceModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val eosCharacters: CharArray,
    internal val useTokenEnd: Boolean,
    internal val abbreviations: AbbreviationDictionary,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [SentenceModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("sent.model"),
        eosCharacters = (archive.manifest["eosCharacters"] ?: ".!?").toCharArray(),
        useTokenEnd = archive.manifestBoolean("useTokenEnd", true),
        abbreviations = AbbreviationDictionary.parseXmlOrEmpty(archive.entries["abbDict"]),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.sentdetect.SentenceDetectorFactory") {
            throw IllegalArgumentException(
                "Unsupported SentenceModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }
}

/**
 * Maximum-entropy sentence boundary detector, matching `opennlp.tools.sentdetect.SentenceDetectorME`.
 */
public class SentenceDetectorME(
    private val model: SentenceModel,
) {
    private val eosSet: Set<Char> = model.eosCharacters.toSet()

    /** Detects sentence character [Span]s within [s], trimmed of leading/trailing whitespace. */
    public fun sentPosDetect(s: String): Array<Span> {
        if (s.isEmpty()) return emptyArray()
        val enders = scanEosPositions(s)
        val positions = ArrayList<Int>(enders.size)
        val probsBuffer = DoubleArray(model.maxentModel.getNumOutcomes())
        var sentStart = 0

        for (i in enders.indices) {
            val candidate = enders[i]
            val fws = getFirstWS(s, candidate + 1)
            if (i + 1 < enders.size && enders[i + 1] < fws) {
                if (candidate + 1 < s.length && !s[candidate + 1].isUpperCase()) {
                    continue
                }
            }
            if (positions.isNotEmpty() && candidate < positions.last()) {
                continue
            }

            val context = collectContext(s, candidate)
            model.maxentModel.eval(context, probsBuffer)
            val bestOutcome = model.maxentModel.getBestOutcome(probsBuffer)
            if ((bestOutcome == SPLIT || bestOutcome == "T") && isAcceptableBreak(s, sentStart, candidate)) {
                if (sentStart != candidate) {
                    val cut = if (model.useTokenEnd) {
                        getFirstNonWS(s, getFirstWS(s, candidate + 1))
                    } else {
                        getFirstNonWS(s, candidate + 1)
                    }
                    positions.add(cut)
                    sentStart = candidate + 1
                }
            }
        }

        if (positions.isEmpty()) {
            val trimmed = trimSpan(s, 0, s.length)
            return if (trimmed == null) emptyArray() else arrayOf(trimmed)
        }

        val spans = ArrayList<Span>(positions.size + 1)
        for (i in positions.indices) {
            val start = if (i == 0) 0 else positions[i - 1]
            trimSpan(s, start, positions[i])?.let { spans.add(it) }
        }
        val lastPos = positions.last()
        if (lastPos != s.length) {
            trimSpan(s, lastPos, s.length)?.let { spans.add(it) }
        }
        return spans.toTypedArray()
    }

    /** Convenience wrapper returning sentence substrings for [s]. */
    public fun sentDetect(s: String): Array<String> = Span.spansToStrings(sentPosDetect(s), s)

    private fun scanEosPositions(s: String): IntArray {
        val out = ArrayList<Int>()
        for (i in s.indices) {
            if (s[i] in eosSet) out.add(i)
        }
        return out.toIntArray()
    }

    private fun isAcceptableBreak(s: String, fromIndex: Int, candidateIndex: Int): Boolean {
        if (model.abbreviations.maxTokenCount() == 0) return true
        var start = candidateIndex
        while (start > fromIndex && !s[start - 1].isWhitespace()) start--
        val tok = s.substring(start, candidateIndex + 1)
        return !model.abbreviations.contains(tok)
    }

    private fun getFirstWS(s: String, startPos: Int): Int {
        var i = startPos
        while (i < s.length && !s[i].isWhitespace()) i++
        return i
    }

    private fun getFirstNonWS(s: String, startPos: Int): Int {
        var i = startPos
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun trimSpan(s: String, rawStart: Int, rawEnd: Int): Span? {
        var start = rawStart
        var end = rawEnd
        while (start < end && s[start].isWhitespace()) start++
        while (end > start && s[end - 1].isWhitespace()) end--
        return if (start < end) Span(start, end) else null
    }

    private fun collectContext(s: String, position: Int): Array<String> {
        val collectFeats = ArrayList<String>(16)
        val lastIndex = s.length - 1
        if (position > 0 && s[position - 1].isWhitespace()) collectFeats.add("sp")
        if (position < lastIndex && s[position + 1].isWhitespace()) collectFeats.add("sn")
        collectFeats.add("eos=${escapeChar(s[position])}")

        var prefixStart = previousSpaceIndex(s, position)
        var c = position
        while (--c > prefixStart) {
            if (s[c] in eosSet) {
                prefixStart = c
                break
            }
        }
        val prefix = s.substring(prefixStart, position).trim()
        val prevStart = previousSpaceIndex(s, prefixStart)
        val previous = s.substring(prevStart, prefixStart).trim()

        var suffixEnd = nextSpaceIndex(s, position, lastIndex)
        c = position
        while (++c < suffixEnd) {
            if (s[c] in eosSet) {
                suffixEnd = c
                break
            }
        }
        val nextEnd = nextSpaceIndex(s, suffixEnd + 1, lastIndex + 1)
        val suffix: String
        val next: String
        if (position == lastIndex) {
            suffix = ""
            next = ""
        } else {
            suffix = s.substring(position + 1, suffixEnd).trim()
            next = s.substring(suffixEnd + 1, nextEnd).trim()
        }

        collectFeats.add("x=$prefix")
        if (prefix.isNotEmpty()) {
            collectFeats.add("${prefix.length}")
            if (prefix[0].isUpperCase()) collectFeats.add("xcap")
            if (model.abbreviations.contains("$prefix${s[position]}")) collectFeats.add("xabbrev")
        }
        collectFeats.add("v=$previous")
        if (previous.isNotEmpty()) {
            if (previous[0].isUpperCase()) collectFeats.add("vcap")
            if (model.abbreviations.contains(previous)) collectFeats.add("vabbrev")
        }
        collectFeats.add("s=$suffix")
        if (suffix.isNotEmpty()) {
            if (suffix[0].isUpperCase()) collectFeats.add("scap")
            if (model.abbreviations.contains(suffix)) collectFeats.add("sabbrev")
        }
        collectFeats.add("n=$next")
        if (next.isNotEmpty()) {
            if (next[0].isUpperCase()) collectFeats.add("ncap")
            if (model.abbreviations.contains(next)) collectFeats.add("nabbrev")
        }
        return collectFeats.toTypedArray()
    }

    private fun escapeChar(ch: Char): String = when (ch) {
        '\n' -> "<LF>"
        '\r' -> "<CR>"
        else -> ch.toString()
    }

    private fun previousSpaceIndex(sb: CharSequence, seek: Int): Int {
        var idx = seek - 1
        while (idx > 0 && !sb[idx].isWhitespace()) idx--
        if (idx > 0 && sb[idx].isWhitespace()) {
            while (idx > 0 && sb[idx - 1].isWhitespace()) idx--
            return idx
        }
        return 0
    }

    private fun nextSpaceIndex(sb: CharSequence, seek: Int, lastIndex: Int): Int {
        var idx = seek + 1
        while (idx < lastIndex) {
            if (sb[idx].isWhitespace()) {
                while (sb.length > idx + 1 && sb[idx + 1].isWhitespace()) idx++
                return idx
            }
            idx++
        }
        return lastIndex
    }

    private companion object {
        const val SPLIT = "s"
    }
}

/**
 * OpenNLP tokenizer binary model (`.bin`), matching `opennlp.tools.tokenize.TokenizerModel`.
 */
public class TokenizerModel internal constructor(
    internal val maxentModel: MaxentModel,
    internal val useAlphaNumericOptimization: Boolean,
    internal val alphaNumericPattern: Regex,
    internal val abbreviations: AbbreviationDictionary,
    /** Language code recorded in `manifest.properties`. */
    public val language: String,
    /** Raw `manifest.properties` entries from the `.bin` archive. */
    public val manifest: Map<String, String>,
) {
    /** Loads a [TokenizerModel] from raw OpenNLP `.bin` ZIP bytes. */
    public constructor(bytes: ByteArray) : this(OpenNLPModelReader.readArchive(bytes))

    private constructor(archive: ParsedArchive) : this(
        maxentModel = archive.modelEntry("token.model"),
        useAlphaNumericOptimization = archive.manifestBoolean("useAlphaNumericOptimization", false),
        alphaNumericPattern = Regex(archive.manifest["alphaNumericPattern"] ?: "^[A-Za-z0-9]+$"),
        abbreviations = AbbreviationDictionary.parseXmlOrEmpty(archive.entries["abbDict"]),
        language = archive.manifest["Language"] ?: "en",
        manifest = archive.manifest,
    ) {
        val factoryName = manifest["factory"]
        if (factoryName != null && factoryName != "opennlp.tools.tokenize.TokenizerFactory") {
            throw IllegalArgumentException(
                "Unsupported TokenizerModel factory '$factoryName' in commonMain (ADR-0010)",
            )
        }
    }
}

/**
 * Maximum-entropy statistical word tokenizer, matching `opennlp.tools.tokenize.TokenizerME`.
 */
public class TokenizerME(
    private val model: TokenizerModel,
) {
    /** Splits [d] into token [Span] intervals. */
    public fun tokenizePos(d: String): Array<Span> {
        if (d.isEmpty()) return emptyArray()
        val tokens = whitespaceTokenizePos(d)
        if (tokens.isEmpty()) return emptyArray()

        val probsBuffer = DoubleArray(model.maxentModel.getNumOutcomes())
        val newTokens = ArrayList<Span>(tokens.size * 2)
        for (s in tokens) {
            val tok = s.getCoveredText(d).toString()
            if (tok.length < 2) {
                newTokens.add(s)
            } else if (model.useAlphaNumericOptimization && model.alphaNumericPattern.matches(tok)) {
                newTokens.add(s)
            } else {
                var start = s.start
                var end = s.end
                val origStart = s.start
                var first = true
                for (j in origStart + 1 until end) {
                    val ctx = getContext(tok, j - origStart)
                    model.maxentModel.eval(ctx, probsBuffer)
                    val best = model.maxentModel.getBestOutcome(probsBuffer)
                    if (best == SPLIT) {
                        newTokens.add(Span(start, j, prob = probsBuffer[model.maxentModel.getIndex(SPLIT)]))
                        start = j
                        first = false
                    }
                }
                val tailProb = if (first) 1.0 else probsBuffer[model.maxentModel.getIndex("F").coerceAtLeast(0)]
                newTokens.add(Span(start, end, prob = tailProb))
            }
        }
        return newTokens.toTypedArray()
    }

    /** Convenience wrapper returning tokenized strings for [s]. */
    public fun tokenize(s: String): Array<String> = Span.spansToStrings(tokenizePos(s), s)

    private fun whitespaceTokenizePos(s: String): List<Span> {
        val out = ArrayList<Span>()
        var tokStart = -1
        for (i in s.indices) {
            if (s[i].isWhitespace()) {
                if (tokStart != -1) {
                    out.add(Span(tokStart, i))
                    tokStart = -1
                }
            } else if (tokStart == -1) {
                tokStart = i
            }
        }
        if (tokStart != -1) out.add(Span(tokStart, s.length))
        return out
    }

    private fun getContext(sentence: String, index: Int): Array<String> {
        val preds = ArrayList<String>(14)
        preds.add("p=${sentence.substring(0, index)}")
        preds.add("s=${sentence.substring(index)}")
        if (index > 0) {
            addCharPreds("p1", sentence[index - 1], preds)
            if (index > 1) {
                addCharPreds("p2", sentence[index - 2], preds)
                preds.add("p21=${sentence[index - 2]}${sentence[index - 1]}")
            } else {
                preds.add("p2=bok")
            }
            preds.add("p1f1=${sentence[index - 1]}${sentence[index]}")
        } else {
            preds.add("p1=bok")
        }
        addCharPreds("f1", sentence[index], preds)
        if (index + 1 < sentence.length) {
            addCharPreds("f2", sentence[index + 1], preds)
            preds.add("f12=${sentence[index]}${sentence[index + 1]}")
        } else {
            preds.add("f2=bok")
        }
        if (sentence[0] == '&' && sentence[sentence.length - 1] == ';') {
            preds.add("cc")
        }
        return preds.toTypedArray()
    }

    private fun addCharPreds(key: String, c: Char, preds: MutableList<String>) {
        preds.add("$key=$c")
        if (c.isLetter()) {
            preds.add("${key}_alpha")
            if (c.isUpperCase()) preds.add("${key}_caps")
        } else if (c.isDigit()) {
            preds.add("${key}_num")
        } else if (c.isWhitespace()) {
            preds.add("${key}_ws")
        } else {
            if (c == '.' || c == '?' || c == '!') {
                preds.add("${key}_eos")
            } else if (c == '`' || c == '"' || c == '\'') {
                preds.add("${key}_quote")
            } else if (c == '[' || c == '{' || c == '(') {
                preds.add("${key}_lp")
            } else if (c == ']' || c == '}' || c == ')') {
                preds.add("${key}_rp")
            }
        }
    }

    private companion object {
        const val SPLIT = "T"
    }
}

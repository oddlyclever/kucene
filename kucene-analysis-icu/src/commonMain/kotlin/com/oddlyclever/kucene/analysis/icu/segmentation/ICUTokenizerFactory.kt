package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.AttributeFactory
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.analysis.TokenizerFactory
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript
import com.oddlyclever.kucene.store.ResourceLoader
import com.oddlyclever.kucene.store.ResourceLoaderAware

/**
 * Factory for [ICUTokenizer] (`NAME = "icu"`), supporting `cjkAsWords`, `myanmarAsWords`, and
 * per-script `rulefiles` (compiled via [RuleBasedBreakIterator.fromRules]), matching Apache Lucene's
 * `org.apache.lucene.analysis.icu.segmentation.ICUTokenizerFactory`.
 *
 * Pass comma-separated `<script>:<resourcePath>` pairs in `rulefiles` (using four-letter ISO 15924
 * script codes such as `Latn:my.Latin.rules.rbbi,Cyrl:my.Cyrillic.rules.rbbi`). If a `.rbbi`
 * file uses `\N{...}` Unicode character name escapes inside a `UnicodeSet`, register
 * `ICUTransliterationRules.install()` from `kucene-analysis-icu-translit` first.
 */
public class ICUTokenizerFactory(
    args: Map<String, String> = emptyMap(),
) : TokenizerFactory(args), ResourceLoaderAware {
    /** Whether CJK scripts are grouped as Japanese (`"cjkAsWords"`, default `true` matching Lucene). */
    public val cjkAsWords: Boolean = getBoolean("cjkAsWords", true)

    /** Whether Myanmar script uses word rules rather than syllable rules (`"myanmarAsWords"`, default `true` matching Lucene). */
    public val myanmarAsWords: Boolean = getBoolean("myanmarAsWords", true)

    private val rulefiles: Map<Int, String>
    private var config: ICUTokenizerConfig = DefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords)

    init {
        val rulefilesArg = get(RULEFILES)
        if (rulefilesArg != null) {
            val map = LinkedHashMap<Int, String>()
            for (entry in splitFileNames(rulefilesArg)) {
                val colon = entry.indexOf(':')
                require(colon > 0 && colon < entry.length - 1) {
                    "Invalid $RULEFILES entry '$entry'; expected <script>:<resourcePath>"
                }
                val scriptCodeStr = entry.substring(0, colon).trim()
                val resourcePath = entry.substring(colon + 1).trim()
                val scriptCode = UScript.getCodeFromName(scriptCodeStr)
                require(scriptCode != UScript.INVALID_CODE) {
                    "Unknown ISO 15924 script code '$scriptCodeStr' in $RULEFILES"
                }
                map[scriptCode] = resourcePath
            }
            rulefiles = map
        } else {
            rulefiles = emptyMap()
        }
        ensureNoUnknownArgs()
    }

    override fun inform(loader: ResourceLoader) {
        if (rulefiles.isEmpty()) {
            config = DefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords)
            return
        }
        val breakers = arrayOfNulls<RuleBasedBreakIterator>(UScript.CODE_LIMIT)
        for ((scriptCode, resourcePath) in rulefiles) {
            breakers[scriptCode] = parseRules(resourcePath, loader)
        }
        config = object : DefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords) {
            override fun getBreakIterator(script: Int): RuleBasedBreakIterator {
                val custom = if (script in breakers.indices) breakers[script] else null
                return custom?.clone() ?: super.getBreakIterator(script)
            }
        }
    }

    private fun parseRules(resourcePath: String, loader: ResourceLoader): RuleBasedBreakIterator {
        val rawText = loader.openResource(resourcePath).decodeToString()
        val stripped = StringBuilder(rawText.length)
        for (line in rawText.lineSequence()) {
            if (!line.startsWith("#")) {
                stripped.append(line)
            }
            stripped.append('\n')
        }
        return RuleBasedBreakIterator.fromRules(stripped.toString())
    }

    /** Creates an [ICUTokenizer] configured with [factory]. */
    public fun create(factory: AttributeFactory): ICUTokenizer = ICUTokenizer(factory, config)

    override fun create(): ICUTokenizer = create(TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY)

    public companion object {
        /** SPI factory name matching Lucene's `ICUTokenizerFactory.NAME`. */
        public const val NAME: String = "icu"

        /** Configuration parameter naming per-script `.rbbi` overrides. */
        public const val RULEFILES: String = "rulefiles"
    }
}

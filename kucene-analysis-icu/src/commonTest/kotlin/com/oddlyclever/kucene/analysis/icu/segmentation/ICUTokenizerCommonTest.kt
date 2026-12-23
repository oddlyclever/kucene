package com.oddlyclever.kucene.analysis.icu.segmentation

import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttribute
import com.oddlyclever.kucene.analysis.icu.tokenattributes.ScriptAttributeImpl
import com.oddlyclever.kucene.analysis.icu.tokenattributes.UScript
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.store.ClasspathResourceLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ICUTokenizerCommonTest {
    private fun tokenize(
        text: String,
        cjkAsWords: Boolean = false,
        myanmarAsWords: Boolean = false,
    ): List<Triple<String, String, Int>> {
        val tokenizer = ICUTokenizer(DefaultICUTokenizerConfig(cjkAsWords, myanmarAsWords))
        tokenizer.setReader(text)
        val termAtt = tokenizer.addAttribute(CharTermAttribute::class)
        val typeAtt = tokenizer.addAttribute(TypeAttribute::class)
        val scriptAtt = tokenizer.addAttribute(ScriptAttribute::class)
        val out = ArrayList<Triple<String, String, Int>>()
        tokenizer.reset()
        while (tokenizer.incrementToken()) {
            out.add(Triple(termAtt.toString(), typeAtt.type(), scriptAtt.getCode()))
        }
        tokenizer.end()
        tokenizer.close()
        return out
    }

    @Test
    fun uscriptLookupsAndScriptExtensions() {
        assertEquals(UScript.LATIN, UScript.getScript('A'.code))
        assertEquals("Latin", UScript.getName(UScript.LATIN))
        assertEquals("Latn", UScript.getShortName(UScript.LATIN))
        assertEquals(UScript.LATIN, UScript.getCodeFromName("latn"))
        assertEquals(UScript.JAPANESE, UScript.getCodeFromName("Jpan"))
        assertTrue(UScript.hasScript(0x0966, UScript.DEVANAGARI))
        // U+0300 COMBINING GRAVE ACCENT has Latin and Cyrillic in Script_Extensions
        assertTrue(UScript.hasScript(0x0300, UScript.LATIN))
        assertTrue(UScript.hasScript(0x0300, UScript.CYRILLIC))
        assertFalse(UScript.hasScript(0x0300, UScript.THAI))
    }

    @Test
    fun scriptAttributeLifecycleAndReflection() {
        val attr = ScriptAttributeImpl()
        assertEquals(UScript.COMMON, attr.getCode())
        attr.setCode(UScript.JAPANESE)
        assertEquals("Jpan", attr.getShortName())
        assertTrue(attr.reflectAsString(false).contains("script=Chinese/Japanese"))

        val copy = ScriptAttributeImpl()
        attr.copyTo(copy)
        assertEquals(attr, copy)
        assertEquals(attr.hashCode(), copy.hashCode())
        attr.clear()
        assertEquals(UScript.COMMON, attr.getCode())
    }

    @Test
    fun multilingualAndEmojiSegmentation() {
        val tokens = tokenize("Don't stop 21.35 👨‍❤️‍👩 仮名遣い カタカナ")
        assertEquals(
            listOf(
                Triple("Don't", "<ALPHANUM>", UScript.LATIN),
                Triple("stop", "<ALPHANUM>", UScript.LATIN),
                Triple("21.35", "<NUM>", UScript.LATIN),
                Triple("👨‍❤️‍👩", "<EMOJI>", UScript.LATIN),
                Triple("仮", "<IDEOGRAPHIC>", UScript.HAN),
                Triple("名", "<IDEOGRAPHIC>", UScript.HAN),
                Triple("遣", "<IDEOGRAPHIC>", UScript.HAN),
                Triple("い", "<HIRAGANA>", UScript.HIRAGANA),
                Triple("カタカナ", "<KATAKANA>", UScript.KATAKANA),
            ),
            tokens,
        )
    }

    @Test
    fun myanmarSyllablesAndScriptExtensions() {
        val myanmar = tokenize("သက်ဝင်လှုပ်ရှားစေပြီး", cjkAsWords = false, myanmarAsWords = false)
        assertEquals(
            listOf("သက်", "ဝင်", "လှုပ်", "ရှား", "စေ", "ပြီး"),
            myanmar.map { it.first },
        )
        assertTrue(myanmar.all { it.second == "<ALPHANUM>" && it.third == UScript.MYANMAR })

        // Script_Extensions test: U+11157 (Mahajani) + U+0966 (Devanagari digit with Mahajani in ScriptExtensions)
        val ext = tokenize("\uD804\uDD57\u0966")
        assertEquals(listOf("\uD804\uDD57\u0966"), ext.map { it.first })
    }

    @Test
    fun hugeBufferAndOffsetTracking() {
        val hugeTerm = "a".repeat(4096 * 3)
        val tokenizer = ICUTokenizer()
        tokenizer.setReader("   $hugeTerm end")
        val termAtt = tokenizer.addAttribute(CharTermAttribute::class)
        val offAtt = tokenizer.addAttribute(OffsetAttribute::class)
        val spans = ArrayList<Pair<Int, Int>>()
        val terms = ArrayList<String>()
        tokenizer.reset()
        while (tokenizer.incrementToken()) {
            terms.add(termAtt.toString())
            spans.add(offAtt.startOffset() to offAtt.endOffset())
        }
        tokenizer.end()
        assertEquals(4, terms.size)
        assertEquals(4096, terms[0].length)
        assertEquals("end", terms.last())
        assertEquals(3 to 4099, spans[0])
    }

    @Test
    fun factorySupportsDefaultConfigAndRejectsUnknownOrCustomRulefiles() {
        val factory = ICUTokenizerFactory(mapOf("cjkAsWords" to "false", "myanmarAsWords" to "false"))
        val tokens = factory.create().tokenize("body", "hello world 123")
        assertEquals(listOf("hello", "world", "123"), tokens.map { it.term })

        assertFailsWith<IllegalArgumentException> {
            ICUTokenizerFactory(mapOf("bogus" to "1"))
        }
        assertFailsWith<IllegalArgumentException> {
            ICUTokenizerFactory(mapOf("rulefiles" to "NotAScript:foo.rbbi"))
        }

        val defaultFactory = ICUTokenizerFactory()
        assertTrue(defaultFactory.cjkAsWords)
        assertTrue(defaultFactory.myanmarAsWords)
    }

    @Test
    fun defaultConfigMatchesLuceneTrueTrueAndFailsLoudlyOnDictionaryScripts() {
        val defaultConfig = DefaultICUTokenizerConfig()
        assertTrue(defaultConfig.combineCJ())

        val defaultTokenizer = ICUTokenizer()
        assertEquals(
            listOf("Hello", "world", "๑๒๓๔", "၁၂၃"),
            defaultTokenizer.tokenize("body", "Hello world ๑๒๓๔ ၁၂၃").map { it.term },
        )

        val thaiErr = assertFailsWith<UnsupportedOperationException> {
            defaultTokenizer.tokenize("body", "การที่")
        }
        assertTrue(thaiErr.message!!.contains("Thai"))

        val laoErr = assertFailsWith<UnsupportedOperationException> {
            defaultTokenizer.tokenize("body", "ພາສາລາວ")
        }
        assertTrue(laoErr.message!!.contains("Lao"))

        val khmerErr = assertFailsWith<UnsupportedOperationException> {
            defaultTokenizer.tokenize("body", "ផ្ទះស្កឹមស្កៃ")
        }
        assertTrue(khmerErr.message!!.contains("Khmer"))

        val myanmarErr = assertFailsWith<UnsupportedOperationException> {
            defaultTokenizer.tokenize("body", "သက်ဝင်")
        }
        assertTrue(myanmarErr.message!!.contains("Myanmar"))

        val cjkErr = assertFailsWith<UnsupportedOperationException> {
            defaultTokenizer.tokenize("body", "我是中国人")
        }
        assertTrue(cjkErr.message!!.contains("Japanese"))
    }

    @Test
    fun compiledRbbiRulefilesAndCustomRulesWorkAcrossTargets() {
        val whitespaceRules = """
            # Whitespace tokenizer with type tags
            !!forward;
            ${'$'}Ws = [\p{Whitespace}];
            ${'$'}NonWs = [\P{Whitespace}];
            ${'$'}Letter = [\p{Letter}];
            ${'$'}Number = [\p{Number}];
            ${'$'}Ws;
            ${'$'}NonWs* ${'$'}Letter ${'$'}NonWs* {200};
            ${'$'}NonWs* ${'$'}Number ${'$'}NonWs* {100};
            ${'$'}NonWs+ {1};
        """.trimIndent()
        val keywordRules = ".+ {200};"
        val loader = ClasspathResourceLoader(
            resources = mapOf(
                "ws.rbbi" to whitespaceRules.encodeToByteArray(),
                "kw.rbbi" to keywordRules.encodeToByteArray(),
            ),
        )
        val factory = ICUTokenizerFactory(mapOf("rulefiles" to "Latn:ws.rbbi,Cyrl:kw.rbbi"))
        factory.inform(loader)
        val tokenizer = factory.create()
        tokenizer.setReader("Don't,break! +12 !@# Привет мир")
        val termAtt = tokenizer.addAttribute(CharTermAttribute::class)
        val typeAtt = tokenizer.addAttribute(TypeAttribute::class)
        val terms = ArrayList<String>()
        val types = ArrayList<String>()
        tokenizer.reset()
        while (tokenizer.incrementToken()) {
            terms.add(termAtt.toString())
            types.add(typeAtt.type())
        }
        tokenizer.end()
        tokenizer.close()
        assertEquals(
            listOf("Don't,break!", "+12", "!@#", "Привет мир"),
            terms,
        )
        assertEquals(
            listOf("<ALPHANUM>", "<NUM>", "<OTHER>", "<ALPHANUM>"),
            types,
        )

        // Direct lookahead `/` and `!!chain;` compilation
        val chained = RuleBasedBreakIterator.fromRules(
            """
            !!chain;
            ${'$'}L = [\p{Letter}];
            ${'$'}H = [\u002D];
            ${'$'}L {200};
            ${'$'}L ${'$'}L {200};
            ${'$'}L ${'$'}H ${'$'}L {200};
            .;
            """.trimIndent(),
        )
        chained.setText("one-two, three--four")
        val bounds = ArrayList<Pair<Int, Int>>()
        var b = chained.next()
        while (b != RuleBasedBreakIterator.DONE) {
            bounds.add(b to chained.getRuleStatus())
            b = chained.next()
        }
        assertTrue(bounds.contains(7 to RuleBasedBreakIterator.WORD_LETTER))
        assertTrue(bounds.contains(14 to RuleBasedBreakIterator.WORD_LETTER))
        assertTrue(bounds.contains(20 to RuleBasedBreakIterator.WORD_LETTER))

        val lookAhead = RuleBasedBreakIterator.fromRules("!!forward;\n[a-z]+ / [0-9] {200};\n.;")
        lookAhead.setText("abc1x")
        assertEquals(3, lookAhead.next())
        assertEquals(200, lookAhead.getRuleStatus())
        assertEquals(4, lookAhead.next())
        assertEquals(0, lookAhead.getRuleStatus())
    }
}

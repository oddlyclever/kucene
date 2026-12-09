package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Korean part-of-speech classification based on the Sejong corpus, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.POS`.
 */
public object KoreanPOS {
    /** Morpheme structural classification matching Lucene's `POS.Type`. */
    public enum class Type {
        /** A simple morpheme. */
        MORPHEME,

        /** Compound noun. */
        COMPOUND,

        /** Inflected token. */
        INFLECT,

        /** Pre-analysis token. */
        PREANALYSIS,
    }

    /** Sejong part-of-speech tag matching Lucene's `POS.Tag`. */
    public enum class Tag(
        /** Numeric tag code as defined in `pos-id.def` (or `-1` for unknown placeholders). */
        public val code: Int,
        /** Human-readable English description of the tag. */
        public val description: String,
    ) {
        /** Pre-final ending. */
        EP(100, "Pre-final ending"),

        /** Sentence-closing ending. */
        EF(101, "Sentence-closing ending"),

        /** Connective ending. */
        EC(102, "Connective ending"),

        /** Nominal transformative ending. */
        ETN(103, "Nominal transformative ending"),

        /** Adnominal form transformative ending. */
        ETM(104, "Adnominal form transformative ending"),

        /** Interjection. */
        IC(110, "Interjection"),

        /** Subject case marker. */
        JKS(120, "Subject case marker"),

        /** Complement case marker. */
        JKC(121, "Complement case marker"),

        /** Adnominal case marker. */
        JKG(122, "Adnominal case marker"),

        /** Object case marker. */
        JKO(123, "Object case marker"),

        /** Adverbial case marker. */
        JKB(124, "Adverbial case marker"),

        /** Vocative case marker. */
        JKV(125, "Vocative case marker"),

        /** Quotative case marker. */
        JKQ(126, "Quotative case marker"),

        /** Auxiliary postpositional particle. */
        JX(127, "Auxiliary postpositional particle"),

        /** Conjunctive postpositional particle. */
        JC(128, "Conjunctive postpositional particle"),

        /** General Adverb. */
        MAG(130, "General Adverb"),

        /** Conjunctive adverb. */
        MAJ(131, "Conjunctive adverb"),

        /** Determiner. */
        MM(140, "Modifier"),

        /** General Noun. */
        NNG(150, "General Noun"),

        /** Proper Noun. */
        NNP(151, "Proper Noun"),

        /** Dependent noun (following nouns). */
        NNB(152, "Dependent noun"),

        /** Dependent noun. */
        NNBC(153, "Dependent noun"),

        /** Pronoun. */
        NP(154, "Pronoun"),

        /** Numeral. */
        NR(155, "Numeral"),

        /** Terminal punctuation (? ! .). */
        SF(160, "Terminal punctuation"),

        /** Chinese character. */
        SH(161, "Chinese Characeter"),

        /** Foreign language. */
        SL(162, "Foreign language"),

        /** Number. */
        SN(163, "Number"),

        /** Space. */
        SP(164, "Space"),

        /** Closing brackets. */
        SSC(165, "Closing brackets"),

        /** Opening brackets. */
        SSO(166, "Opening brackets"),

        /** Separator (· / :). */
        SC(167, "Separator"),

        /** Other symbol. */
        SY(168, "Other symbol"),

        /** Ellipsis. */
        SE(169, "Ellipsis"),

        /** Adjective. */
        VA(170, "Adjective"),

        /** Negative designator. */
        VCN(171, "Negative designator"),

        /** Positive designator. */
        VCP(172, "Positive designator"),

        /** Verb. */
        VV(173, "Verb"),

        /** Auxiliary Verb or Adjective. */
        VX(174, "Auxiliary Verb or Adjective"),

        /** Prefix. */
        XPN(181, "Prefix"),

        /** Root. */
        XR(182, "Root"),

        /** Adjective Suffix. */
        XSA(183, "Adjective Suffix"),

        /** Noun Suffix. */
        XSN(184, "Noun Suffix"),

        /** Verb Suffix. */
        XSV(185, "Verb Suffix"),

        /** Unknown. */
        UNKNOWN(999, "Unknown"),

        /** Unknown. */
        UNA(-1, "Unknown"),

        /** Unknown. */
        NA(-1, "Unknown"),

        /** Unknown. */
        VSV(-1, "Unknown");

        /** Returns [code] matching Lucene's `POS.Tag.code()`. */
        public fun code(): Int = code
    }

    /** Returns the [Tag] corresponding to [name] (case-insensitive ASCII). */
    public fun resolveTag(name: String): Tag = Tag.valueOf(name.uppercase())

    /** Returns the [Tag] at unsigned ordinal [tag]. */
    public fun resolveTag(tag: Byte): Tag {
        val index = tag.toInt() and 0xFF
        require(index < Tag.entries.size) { "Tag ordinal $index out of range" }
        return Tag.entries[index]
    }

    /** Returns the [Type] corresponding to [name] (`"*"` maps to [Type.MORPHEME]). */
    public fun resolveType(name: String): Type =
        if (name == "*") Type.MORPHEME else Type.valueOf(name.uppercase())

    /** Returns the [Type] at unsigned ordinal [type]. */
    public fun resolveType(type: Byte): Type {
        val index = type.toInt() and 0xFF
        require(index < Type.entries.size) { "Type ordinal $index out of range" }
        return Type.entries[index]
    }
}

/**
 * Token annotated with its Korean left part-of-speech [leftPos] tag for filtering by
 * [KoreanPartOfSpeechStopFilter].
 */
public data class KoreanPosToken(
    public val token: Token,
    public val leftPos: KoreanPOS.Tag?,
)

/**
 * Removes Korean tokens whose left part-of-speech tag appears in [stopTags] while preserving
 * original [Token.position] values so position gaps reflect removed tokens, matching Apache
 * Lucene's `org.apache.lucene.analysis.ko.KoreanPartOfSpeechStopFilter`.
 */
public class KoreanPartOfSpeechStopFilter(
    public val stopTags: Set<KoreanPOS.Tag> = DEFAULT_STOP_TAGS,
) {
    /** Returns `true` if a token with [leftPos] should be retained in the stream. */
    public fun accept(leftPos: KoreanPOS.Tag?): Boolean = leftPos == null || leftPos !in stopTags

    /** Retains only tokens accepted by [accept], preserving original [Token.position] values. */
    public fun filter(tokens: List<KoreanPosToken>): List<KoreanPosToken> =
        tokens.filter { accept(it.leftPos) }

    public companion object {
        /** Default set of 30 Sejong stop tags matching Lucene's `KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS`. */
        public val DEFAULT_STOP_TAGS: Set<KoreanPOS.Tag> = setOf(
            KoreanPOS.Tag.EP,
            KoreanPOS.Tag.EF,
            KoreanPOS.Tag.EC,
            KoreanPOS.Tag.ETN,
            KoreanPOS.Tag.ETM,
            KoreanPOS.Tag.IC,
            KoreanPOS.Tag.JKS,
            KoreanPOS.Tag.JKC,
            KoreanPOS.Tag.JKG,
            KoreanPOS.Tag.JKO,
            KoreanPOS.Tag.JKB,
            KoreanPOS.Tag.JKV,
            KoreanPOS.Tag.JKQ,
            KoreanPOS.Tag.JX,
            KoreanPOS.Tag.JC,
            KoreanPOS.Tag.MAG,
            KoreanPOS.Tag.MAJ,
            KoreanPOS.Tag.MM,
            KoreanPOS.Tag.SP,
            KoreanPOS.Tag.SSC,
            KoreanPOS.Tag.SSO,
            KoreanPOS.Tag.SC,
            KoreanPOS.Tag.SE,
            KoreanPOS.Tag.XPN,
            KoreanPOS.Tag.XSA,
            KoreanPOS.Tag.XSN,
            KoreanPOS.Tag.XSV,
            KoreanPOS.Tag.UNA,
            KoreanPOS.Tag.NA,
            KoreanPOS.Tag.VSV,
        )
    }
}

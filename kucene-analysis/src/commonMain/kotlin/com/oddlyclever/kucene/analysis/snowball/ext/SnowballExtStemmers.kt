package com.oddlyclever.kucene.analysis.snowball.ext

import com.oddlyclever.kucene.analysis.ArabicSnowballStemmer
import com.oddlyclever.kucene.analysis.ArmenianSnowballStemmer
import com.oddlyclever.kucene.analysis.BasqueSnowballStemmer
import com.oddlyclever.kucene.analysis.CatalanSnowballStemmer
import com.oddlyclever.kucene.analysis.DanishSnowballStemmer
import com.oddlyclever.kucene.analysis.DutchSnowballStemmer
import com.oddlyclever.kucene.analysis.EnglishSnowballStemmer
import com.oddlyclever.kucene.analysis.EstonianSnowballStemmer
import com.oddlyclever.kucene.analysis.FinnishSnowballStemmer
import com.oddlyclever.kucene.analysis.FrenchSnowballStemmer
import com.oddlyclever.kucene.analysis.GermanSnowballStemmer
import com.oddlyclever.kucene.analysis.GreekSnowballStemmer
import com.oddlyclever.kucene.analysis.HindiSnowballStemmer
import com.oddlyclever.kucene.analysis.HungarianSnowballStemmer
import com.oddlyclever.kucene.analysis.IndonesianSnowballStemmer
import com.oddlyclever.kucene.analysis.IrishSnowballStemmer
import com.oddlyclever.kucene.analysis.ItalianSnowballStemmer
import com.oddlyclever.kucene.analysis.LithuanianSnowballStemmer
import com.oddlyclever.kucene.analysis.NepaliSnowballStemmer
import com.oddlyclever.kucene.analysis.NorwegianSnowballStemmer
import com.oddlyclever.kucene.analysis.PortugueseSnowballStemmer
import com.oddlyclever.kucene.analysis.RomanianSnowballStemmer
import com.oddlyclever.kucene.analysis.RussianSnowballStemmer
import com.oddlyclever.kucene.analysis.SerbianSnowballStemmer
import com.oddlyclever.kucene.analysis.SpanishSnowballStemmer
import com.oddlyclever.kucene.analysis.SwedishSnowballStemmer
import com.oddlyclever.kucene.analysis.TamilSnowballStemmer
import com.oddlyclever.kucene.analysis.TurkishSnowballStemmer
import com.oddlyclever.kucene.analysis.YiddishSnowballStemmer
import com.oddlyclever.kucene.analysis.snowball.SnowballStemmer

/** Arabic Snowball stemmer matching `org.tartarus.snowball.ext.ArabicStemmer`. */
public class ArabicStemmer : SnowballStemmer(ArabicSnowballStemmer())

/** Armenian Snowball stemmer matching `org.tartarus.snowball.ext.ArmenianStemmer`. */
public class ArmenianStemmer : SnowballStemmer(ArmenianSnowballStemmer())

/** Basque Snowball stemmer matching `org.tartarus.snowball.ext.BasqueStemmer`. */
public class BasqueStemmer : SnowballStemmer(BasqueSnowballStemmer())

/** Catalan Snowball stemmer matching `org.tartarus.snowball.ext.CatalanStemmer`. */
public class CatalanStemmer : SnowballStemmer(CatalanSnowballStemmer())

/** Danish Snowball stemmer matching `org.tartarus.snowball.ext.DanishStemmer`. */
public class DanishStemmer : SnowballStemmer(DanishSnowballStemmer())

/** Dutch Snowball stemmer matching `org.tartarus.snowball.ext.DutchStemmer`. */
public class DutchStemmer : SnowballStemmer(DutchSnowballStemmer())

/** English (Porter2) Snowball stemmer matching `org.tartarus.snowball.ext.EnglishStemmer`. */
public class EnglishStemmer : SnowballStemmer(EnglishSnowballStemmer())

/** Estonian Snowball stemmer matching `org.tartarus.snowball.ext.EstonianStemmer`. */
public class EstonianStemmer : SnowballStemmer(EstonianSnowballStemmer())

/**
 * Finnish Snowball stemmer matching `org.tartarus.snowball.ext.FinnishStemmer`.
 *
 * Tartarus compiler-generated internal helper methods (`r_LONG`, `r_VI`) are encapsulated as private
 * routines inside [FinnishSnowballStemmer].
 */
public class FinnishStemmer : SnowballStemmer(FinnishSnowballStemmer())

/** French Snowball stemmer matching `org.tartarus.snowball.ext.FrenchStemmer`. */
public class FrenchStemmer : SnowballStemmer(FrenchSnowballStemmer())

/** German Snowball stemmer matching `org.tartarus.snowball.ext.GermanStemmer`. */
public class GermanStemmer : SnowballStemmer(GermanSnowballStemmer())

/** Greek Snowball stemmer matching `org.tartarus.snowball.ext.GreekStemmer`. */
public class GreekStemmer : SnowballStemmer(GreekSnowballStemmer())

/** Hindi Snowball stemmer matching `org.tartarus.snowball.ext.HindiStemmer`. */
public class HindiStemmer : SnowballStemmer(HindiSnowballStemmer())

/** Hungarian Snowball stemmer matching `org.tartarus.snowball.ext.HungarianStemmer`. */
public class HungarianStemmer : SnowballStemmer(HungarianSnowballStemmer())

/** Indonesian Snowball stemmer matching `org.tartarus.snowball.ext.IndonesianStemmer`. */
public class IndonesianStemmer : SnowballStemmer(IndonesianSnowballStemmer())

/** Irish Snowball stemmer matching `org.tartarus.snowball.ext.IrishStemmer`. */
public class IrishStemmer : SnowballStemmer(IrishSnowballStemmer())

/** Italian Snowball stemmer matching `org.tartarus.snowball.ext.ItalianStemmer`. */
public class ItalianStemmer : SnowballStemmer(ItalianSnowballStemmer())

/** Lithuanian Snowball stemmer matching `org.tartarus.snowball.ext.LithuanianStemmer`. */
public class LithuanianStemmer : SnowballStemmer(LithuanianSnowballStemmer())

/** Nepali Snowball stemmer matching `org.tartarus.snowball.ext.NepaliStemmer`. */
public class NepaliStemmer : SnowballStemmer(NepaliSnowballStemmer())

/** Norwegian Snowball stemmer matching `org.tartarus.snowball.ext.NorwegianStemmer`. */
public class NorwegianStemmer : SnowballStemmer(NorwegianSnowballStemmer())

/** Portuguese Snowball stemmer matching `org.tartarus.snowball.ext.PortugueseStemmer`. */
public class PortugueseStemmer : SnowballStemmer(PortugueseSnowballStemmer())

private class PorterSnowballAdapter : com.oddlyclever.kucene.analysis.SnowballProgram() {
    override fun stem(): Boolean {
        val stemmed = com.oddlyclever.kucene.analysis.porterStem(getCurrent())
        setCurrent(stemmed)
        return true
    }
}

/** Original Porter English stemmer matching `org.tartarus.snowball.ext.PorterStemmer`. */
public class PorterStemmer : SnowballStemmer(PorterSnowballAdapter())

/** Romanian Snowball stemmer matching `org.tartarus.snowball.ext.RomanianStemmer`. */
public class RomanianStemmer : SnowballStemmer(RomanianSnowballStemmer())

/** Russian Snowball stemmer matching `org.tartarus.snowball.ext.RussianStemmer`. */
public class RussianStemmer : SnowballStemmer(RussianSnowballStemmer())

/** Serbian Snowball stemmer matching `org.tartarus.snowball.ext.SerbianStemmer`. */
public class SerbianStemmer : SnowballStemmer(SerbianSnowballStemmer())

/** Spanish Snowball stemmer matching `org.tartarus.snowball.ext.SpanishStemmer`. */
public class SpanishStemmer : SnowballStemmer(SpanishSnowballStemmer())

/** Swedish Snowball stemmer matching `org.tartarus.snowball.ext.SwedishStemmer`. */
public class SwedishStemmer : SnowballStemmer(SwedishSnowballStemmer())

/** Tamil Snowball stemmer matching `org.tartarus.snowball.ext.TamilStemmer`. */
public class TamilStemmer : SnowballStemmer(TamilSnowballStemmer())

/** Turkish Snowball stemmer matching `org.tartarus.snowball.ext.TurkishStemmer`. */
public class TurkishStemmer : SnowballStemmer(TurkishSnowballStemmer())

/** Yiddish Snowball stemmer matching `org.tartarus.snowball.ext.YiddishStemmer`. */
public class YiddishStemmer : SnowballStemmer(YiddishSnowballStemmer())

package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.isLetterCodePoint

/**
 * Pairs a produced [token] with its Lucene lexical [type] tag (e.g. `"<ALPHANUM>"`, `"<ACRONYM>"`,
 * `"<URL>"`, `"<EMAIL>"`).
 */
public data class TypedToken(
    public val token: Token,
    public val type: String,
)

/**
 * Grammar-based tokenizer matching Apache Lucene's pre-3.1 JFlex standard grammar (`ClassicTokenizer`).
 *
 * Recognizes alphanumeric words, internal apostrophes (`O'Reilly's`), dotted acronyms (`U.S.A.`),
 * company tokens (`AT&T`), emails, hostnames, punctuated numbers (`1,234.56`), and single CJK
 * ideographic/kana characters while recording Lucene token types in [tokenizeWithTypes].
 *
 * Tokens exceeding [maxTokenLength] are skipped while incrementing token position gaps.
 */
public class ClassicTokenizer(
    public val maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    init {
        require(maxTokenLength >= 1) { "maxTokenLength must be greater than zero, got $maxTokenLength" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        tokenizeWithTypes(fieldName, text).map { it.token }

    /** Tokenizes [text] for [fieldName] and preserves each token's lexical [TypedToken.type]. */
    public fun tokenizeWithTypes(fieldName: String, text: String): List<TypedToken> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<TypedToken>()
        var pos = 0
        var tokenPos = 0
        val n = text.length

        while (pos < n) {
            val match = scanNextClassicToken(text, pos)
            if (match == null) {
                val cp = codePointAt(text, pos)
                pos += charCount(cp)
                continue
            }
            val (end, typeId) = match
            val rawLen = end - pos
            if (rawLen <= maxTokenLength) {
                val termText = if (typeId == ACRONYM_DEP) {
                    text.substring(pos, end - 1)
                } else {
                    text.substring(pos, end)
                }
                val resolvedType = if (typeId == ACRONYM_DEP) TOKEN_TYPES[HOST] else TOKEN_TYPES[typeId]
                out.add(
                    TypedToken(
                        token = Token(
                            term = termText,
                            position = tokenPos,
                            startOffset = pos,
                            endOffset = end,
                        ),
                        type = resolvedType,
                    ),
                )
            }
            tokenPos++
            pos = end
        }
        return out
    }

    private fun scanNextClassicToken(text: String, start: Int): Pair<Int, Int>? {
        var bestEnd = start
        var bestType = -1

        fun offer(end: Int, typeId: Int) {
            if (end > bestEnd) {
                bestEnd = end
                bestType = typeId
            }
        }

        offer(matchAlphanum(text, start), ALPHANUM)
        offer(matchApostrophe(text, start), APOSTROPHE)
        offer(matchAcronym(text, start), ACRONYM)
        offer(matchCompany(text, start), COMPANY)
        offer(matchClassicEmail(text, start), EMAIL)
        offer(matchHost(text, start), HOST)
        offer(matchClassicNum(text, start), NUM)
        offer(matchCJ(text, start), CJ)
        offer(matchAcronymDep(text, start), ACRONYM_DEP)

        return if (bestType == -1 || bestEnd <= start) null else bestEnd to bestType
    }

    private fun matchAlpha(text: String, start: Int): Int {
        var p = start
        val n = text.length
        while (p < n) {
            val cp = codePointAt(text, p)
            if (!isClassicLetter(cp)) break
            p += charCount(cp)
        }
        return p
    }

    private fun matchAlphanum(text: String, start: Int): Int {
        var p = start
        val n = text.length
        while (p < n) {
            val cp = codePointAt(text, p)
            if (!isClassicAlphanum(cp)) break
            p += charCount(cp)
        }
        return p
    }

    private fun matchApostrophe(text: String, start: Int): Int {
        val first = matchAlpha(text, start)
        if (first == start) return start
        var p = first
        var best = start
        val n = text.length
        while (p < n && text[p] == '\'') {
            val next = matchAlpha(text, p + 1)
            if (next == p + 1) break
            best = next
            p = next
        }
        return best
    }

    private fun matchAcronym(text: String, start: Int): Int {
        val n = text.length
        if (start >= n) return start
        val cp0 = codePointAt(text, start)
        if (!isClassicLetter(cp0)) return start
        var p = start + charCount(cp0)
        if (p >= n || text[p] != '.') return start
        p++
        var best = start
        while (p < n) {
            val cp = codePointAt(text, p)
            if (!isClassicLetter(cp)) break
            val afterLetter = p + charCount(cp)
            if (afterLetter >= n || text[afterLetter] != '.') break
            p = afterLetter + 1
            best = p
        }
        return best
    }

    private fun matchCompany(text: String, start: Int): Int {
        val left = matchAlpha(text, start)
        if (left == start || left >= text.length) return start
        val sep = text[left]
        if (sep != '&' && sep != '@') return start
        val right = matchAlpha(text, left + 1)
        return if (right > left + 1) right else start
    }

    private fun matchClassicEmail(text: String, start: Int): Int {
        val n = text.length
        var p = matchAlphanum(text, start)
        if (p == start) return start
        while (p < n && (text[p] == '.' || text[p] == '-' || text[p] == '_')) {
            val next = matchAlphanum(text, p + 1)
            if (next == p + 1) break
            p = next
        }
        if (p >= n || text[p] != '@') return start
        p++
        val hostStart = p
        val firstHost = matchAlphanum(text, hostStart)
        if (firstHost == hostStart) return start
        p = firstHost
        var best = start
        while (p < n && (text[p] == '.' || text[p] == '-')) {
            val next = matchAlphanum(text, p + 1)
            if (next == p + 1) break
            best = next
            p = next
        }
        return best
    }

    private fun matchHost(text: String, start: Int): Int {
        val n = text.length
        var p = matchAlphanum(text, start)
        if (p == start) return start
        var best = start
        while (p < n && text[p] == '.') {
            val next = matchAlphanum(text, p + 1)
            if (next == p + 1) break
            best = next
            p = next
        }
        return best
    }

    private fun matchClassicNum(text: String, start: Int): Int {
        val n = text.length
        val firstEnd = matchAlphanum(text, start)
        if (firstEnd == start) return start
        val firstHasDigit = isHasDigitSegment(text, start, firstEnd)
        val firstAlphanumOrDigit = isLetterOrDigitSegment(text, start, firstEnd)
        if (!firstHasDigit && !firstAlphanumOrDigit && !isClassicAlphanumSlice(text, start, firstEnd)) {
            return start
        }

        var segIndex = 0
        var evenAllHasDigit = firstHasDigit
        var oddAllHasDigit = true
        var p = firstEnd
        var best = start

        while (p < n && isClassicNumSep(text[p])) {
            val segStart = p + 1
            val segEnd = matchAlphanum(text, segStart)
            if (segEnd == segStart) break
            segIndex++
            val segHasDigit = isHasDigitSegment(text, segStart, segEnd)
            if (segIndex % 2 == 0) {
                evenAllHasDigit = evenAllHasDigit && segHasDigit
            } else {
                oddAllHasDigit = oddAllHasDigit && segHasDigit
            }
            if (evenAllHasDigit || oddAllHasDigit) {
                best = segEnd
            }
            p = segEnd
        }
        return best
    }

    private fun matchCJ(text: String, start: Int): Int {
        if (start >= text.length) return start
        val ch = text[start]
        return if (isCJChar(ch)) start + 1 else start
    }

    private fun matchAcronymDep(text: String, start: Int): Int {
        val n = text.length
        val first = matchAlphanum(text, start)
        if (first == start || first >= n || text[first] != '.') return start
        var p = first + 1
        var best = start
        while (p < n) {
            val next = matchAlphanum(text, p)
            if (next == p || next >= n || text[next] != '.') break
            p = next + 1
            best = p
        }
        return best
    }

    private fun isHasDigitSegment(text: String, start: Int, end: Int): Boolean {
        var hasDigit = false
        var p = start
        while (p < end) {
            val cp = codePointAt(text, p)
            val isDigit = isClassicDigit(cp)
            val isLetter = isClassicLetter(cp)
            if (!isDigit && !isLetter) return false
            if (isDigit) hasDigit = true
            p += charCount(cp)
        }
        return hasDigit
    }

    private fun isLetterOrDigitSegment(text: String, start: Int, end: Int): Boolean {
        var p = start
        while (p < end) {
            val cp = codePointAt(text, p)
            if (!isClassicDigit(cp) && !isClassicLetter(cp)) return false
            p += charCount(cp)
        }
        return true
    }

    private fun isClassicAlphanumSlice(text: String, start: Int, end: Int): Boolean = end > start

    public companion object {
        /** Default maximum token length (`255`). */
        public const val DEFAULT_MAX_TOKEN_LENGTH: Int = 255

        /** Alpha/numeric token type index (`0`). */
        public const val ALPHANUM: Int = 0

        /** Apostrophe token type index (`1`). */
        public const val APOSTROPHE: Int = 1

        /** Acronym token type index (`2`). */
        public const val ACRONYM: Int = 2

        /** Company token type index (`3`). */
        public const val COMPANY: Int = 3

        /** Email token type index (`4`). */
        public const val EMAIL: Int = 4

        /** Hostname token type index (`5`). */
        public const val HOST: Int = 5

        /** Punctuated number token type index (`6`). */
        public const val NUM: Int = 6

        /** Chinese/Japanese character token type index (`7`). */
        public const val CJ: Int = 7

        /** Deprecated acronym token type index (`8`). */
        public const val ACRONYM_DEP: Int = 8

        /** Lexical type names corresponding to token type constants. */
        public val TOKEN_TYPES: List<String> = listOf(
            "<ALPHANUM>",
            "<APOSTROPHE>",
            "<ACRONYM>",
            "<COMPANY>",
            "<EMAIL>",
            "<HOST>",
            "<NUM>",
            "<CJ>",
            "<ACRONYM_DEP>",
        )

        private fun isClassicNumSep(ch: Char): Boolean =
            ch == '_' || ch == '-' || ch == '/' || ch == '.' || ch == ','

        private fun isCJChar(ch: Char): Boolean {
            val c = ch.code
            return c in 0x3100..0x312F ||
                c in 0x3040..0x309F ||
                c in 0x30A0..0x30FF ||
                c in 0x31F0..0x31FF ||
                c in 0x3300..0x337F ||
                c in 0x3400..0x4DBF ||
                c in 0x4E00..0x9FFF ||
                c in 0xF900..0xFAFF ||
                c in 0xFF65..0xFF9F
        }

        private fun isClassicLetter(cp: Int): Boolean {
            if (cp in 0..0xFFFF && isCJChar(Char(cp))) return false
            return isLetterCodePoint(cp)
        }

        private fun isClassicDigit(cp: Int): Boolean =
            cp in '0'.code..'9'.code || (cp in 0..0xFFFF && Char(cp).isDigit())

        private fun isClassicThai(cp: Int): Boolean = cp in 0x0E00..0x0E59

        private fun isClassicAlphanum(cp: Int): Boolean =
            isClassicLetter(cp) || isClassicThai(cp) || isClassicDigit(cp)
    }
}

/**
 * Normalizes tokens emitted by [ClassicTokenizer] by stripping trailing `'s`/`'S` possessives from
 * apostrophe tokens and removing dots from acronym tokens, matching Apache Lucene's `ClassicFilter`.
 */
public object ClassicFilter : TokenFilter {
    private val ACRONYM_REGEX = Regex("""^\p{L}(?:\.\p{L})+\.$""")
    private val APOSTROPHE_REGEX = Regex("""^\p{L}+(?:'\p{L}+)+$""")

    /** Filters pre-typed [tokens] using exact lexical types from [ClassicTokenizer.tokenizeWithTypes]. */
    public fun filterTyped(tokens: List<TypedToken>): List<Token> = tokens.map { (token, type) ->
        normalizeToken(token, type)
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val inferredType = when {
            ACRONYM_REGEX.matches(token.term) -> ClassicTokenizer.TOKEN_TYPES[ClassicTokenizer.ACRONYM]
            APOSTROPHE_REGEX.matches(token.term) -> ClassicTokenizer.TOKEN_TYPES[ClassicTokenizer.APOSTROPHE]
            else -> ClassicTokenizer.TOKEN_TYPES[ClassicTokenizer.ALPHANUM]
        }
        normalizeToken(token, inferredType)
    }

    private fun normalizeToken(token: Token, type: String): Token {
        val term = token.term
        return when (type) {
            ClassicTokenizer.TOKEN_TYPES[ClassicTokenizer.APOSTROPHE] -> {
                if (term.length >= 2 && term[term.length - 2] == '\'' &&
                    (term[term.length - 1] == 's' || term[term.length - 1] == 'S')
                ) {
                    token.copy(term = term.substring(0, term.length - 2))
                } else {
                    token
                }
            }
            ClassicTokenizer.TOKEN_TYPES[ClassicTokenizer.ACRONYM] -> {
                val stripped = term.replace(".", "")
                if (stripped == term) token else token.copy(term = stripped)
            }
            else -> token
        }
    }
}

/**
 * Analyzer pipeline combining [ClassicTokenizer], [ClassicFilter], [LowerCaseFilter], and
 * [StopFilter], matching Apache Lucene's `ClassicAnalyzer`.
 */
public class ClassicAnalyzer(
    public val stopWords: Set<String> = EnglishStopWords,
    public val maxTokenLength: Int = ClassicTokenizer.DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    private val tokenizer = ClassicTokenizer(maxTokenLength)
    private val stopFilter = StopFilter(stopWords)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val typed = tokenizer.tokenizeWithTypes(fieldName, text)
        val normalized = ClassicFilter.filterTyped(typed)
        return stopFilter.filter(LowerCaseFilter.filter(normalized))
    }

    public companion object {
        /** Default English stop words used by [ClassicAnalyzer]. */
        public val STOP_WORDS_SET: Set<String> = EnglishStopWords
    }
}

/**
 * UAX#29 Unicode word-boundary tokenizer extended with RFC-based URL and email recognition,
 * matching Apache Lucene's `UAX29URLEmailTokenizer`.
 */
public class UAX29URLEmailTokenizer(
    public val maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    init {
        require(maxTokenLength >= 1) { "maxTokenLength must be greater than zero, got $maxTokenLength" }
        require(maxTokenLength <= MAX_TOKEN_LENGTH_LIMIT) {
            "maxTokenLength may not exceed $MAX_TOKEN_LENGTH_LIMIT, got $maxTokenLength"
        }
    }

    private val standardTokenizer = Uax29StandardTokenizer(maxTokenLength)

    override fun tokenize(fieldName: String, text: String): List<Token> =
        tokenizeWithTypes(fieldName, text).map { it.token }

    /** Tokenizes [text] for [fieldName] while returning each token's lexical [TypedToken.type]. */
    public fun tokenizeWithTypes(fieldName: String, text: String): List<TypedToken> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<TypedToken>()
        var pos = 0
        var tokenPos = 0
        val n = text.length

        while (pos < n) {
            // LUCENE-3880: Split leading "mailto:" before an email address into "mailto" <ALPHANUM>
            val mailtoEnd = matchMailtoPrefix(text, pos)
            if (mailtoEnd > pos) {
                val len = mailtoEnd - pos
                if (len <= maxTokenLength) {
                    out.add(
                        TypedToken(
                            Token(text.substring(pos, mailtoEnd), tokenPos, pos, mailtoEnd),
                            TOKEN_TYPES[ALPHANUM],
                        ),
                    )
                    tokenPos++
                }
                pos = mailtoEnd
                continue
            }

            val urlEnd = matchUrl(text, pos)
            val emailEnd = matchEmail(text, pos)
            val stdEnd = standardTokenizer.scanNextMatch(text, pos)

            var bestEnd = pos
            var bestType = -1
            if (urlEnd > bestEnd) {
                bestEnd = urlEnd
                bestType = URL
            }
            if (emailEnd > bestEnd) {
                bestEnd = emailEnd
                bestType = EMAIL
            }
            if (stdEnd > bestEnd) {
                bestEnd = stdEnd
                bestType = ALPHANUM
            }

            if (bestType == -1 || bestEnd <= pos) {
                val cp = codePointAt(text, pos)
                pos += charCount(cp)
                continue
            }

            val len = bestEnd - pos
            if (len <= maxTokenLength) {
                out.add(
                    TypedToken(
                        Token(text.substring(pos, bestEnd), tokenPos, pos, bestEnd),
                        TOKEN_TYPES[bestType],
                    ),
                )
                tokenPos++
            }
            pos = bestEnd
        }
        return out
    }

    private fun matchMailtoPrefix(text: String, start: Int): Int {
        if (start + 7 >= text.length) return start
        if (!text.regionMatches(start, "mailto:", 0, 7, ignoreCase = true)) return start
        val emailEnd = matchEmail(text, start + 7)
        return if (emailEnd > start + 7) start + 6 else start
    }

    public companion object {
        /** Default maximum token length (`255`). */
        public const val DEFAULT_MAX_TOKEN_LENGTH: Int = Uax29StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH

        /** Maximum allowed token length (`1024 * 1024`). */
        public const val MAX_TOKEN_LENGTH_LIMIT: Int = 1024 * 1024

        public const val ALPHANUM: Int = 0
        public const val NUM: Int = 1
        public const val SOUTHEAST_ASIAN: Int = 2
        public const val IDEOGRAPHIC: Int = 3
        public const val HIRAGANA: Int = 4
        public const val KATAKANA: Int = 5
        public const val HANGUL: Int = 6
        public const val URL: Int = 7
        public const val EMAIL: Int = 8
        public const val EMOJI: Int = 9

        /** Token type labels matching Apache Lucene's `UAX29URLEmailTokenizer.TOKEN_TYPES`. */
        public val TOKEN_TYPES: List<String> = listOf(
            "<ALPHANUM>",
            "<NUM>",
            "<SOUTHEAST_ASIAN>",
            "<IDEOGRAPHIC>",
            "<HIRAGANA>",
            "<KATAKANA>",
            "<HANGUL>",
            "<URL>",
            "<EMAIL>",
            "<EMOJI>",
        )
    }
}

/**
 * Analyzer pipeline combining [UAX29URLEmailTokenizer], [LowerCaseFilter], and [StopFilter],
 * matching Apache Lucene's `UAX29URLEmailAnalyzer`.
 */
public class UAX29URLEmailAnalyzer(
    public val stopWords: Set<String> = EnglishStopWords,
    public val maxTokenLength: Int = UAX29URLEmailTokenizer.DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    private val tokenizer = UAX29URLEmailTokenizer(maxTokenLength)
    private val stopFilter = StopFilter(stopWords)

    override fun tokenize(fieldName: String, text: String): List<Token> =
        stopFilter.filter(LowerCaseFilter.filter(tokenizer.tokenize(fieldName, text)))

    public companion object {
        /** Default English stop words matching Apache Lucene's `UAX29URLEmailAnalyzer.STOP_WORDS_SET`. */
        public val STOP_WORDS_SET: Set<String> = EnglishStopWords
    }
}

// --- RFC URL / Email matching helpers aligned with UAX29URLEmailTokenizerImpl.jflex ---

private val ASCII_TLDS: Set<String> by lazy {
    """
    aaa aarp abb abbott abbvie abc able abogado abudhabi ac academy accenture accountant accountants
    aco actor ad ads adult ae aeg aero aetna af afl africa ag agakhan agency ai aig airbus airforce
    airtel akdn al alibaba alipay allfinanz allstate ally alsace alstom am amazon americanexpress
    americanfamily amex amfam amica amsterdam analytics android anquan anz ao aol apartments app
    apple aq aquarelle ar arab aramco archi army arpa art arte as asda asia associates at athleta
    attorney au auction audi audible audio auspost author auto autos aw aws ax axa az azure ba baby
    baidu banamex band bank bar barcelona barclaycard barclays barefoot bargains baseball basketball
    bauhaus bayern bb bbc bbt bbva bcg bcn bd be beats beauty beer berlin best bestbuy bet bf bg bh
    bharti bi bible bid bike bing bingo bio biz bj black blackfriday blockbuster blog bloomberg blue
    bm bms bmw bn bnpparibas bo boats boehringer bofa bom bond boo book booking bosch bostik boston
    bot boutique box br bradesco bridgestone broadway broker brother brussels bs bt build builders
    business buy buzz bv bw by bz bzh ca cab cafe cal call calvinklein cam camera camp canon capetown
    capital capitalone car caravan cards care career careers cars casa case cash casino cat catering
    catholic cba cbn cbre cc cd center ceo cern cf cfa cfd cg ch chanel channel charity chase chat
    cheap chintai christmas chrome church ci cipriani circle cisco citadel citi citic city ck cl
    claims cleaning click clinic clinique clothing cloud club clubmed cm cn co coach codes coffee
    college cologne com commbank community company compare computer comsec condos construction
    consulting contact contractors cooking cool coop corsica country coupon coupons courses cpa cr
    credit creditcard creditunion cricket crown crs cruise cruises cu cuisinella cv cw cx cy cymru
    cyou cz dad dance data date dating datsun day dclk dds de deal dealer deals degree delivery dell
    deloitte delta democrat dental dentist desi design dev dhl diamonds diet digital direct directory
    discount discover dish diy dj dk dm dnp do docs doctor dog domains dot download drive dtv dubai
    dupont durban dvag dvr dz earth eat ec eco edeka edu education ee eg email emerck energy engineer
    engineering enterprises epson equipment er ericsson erni es esq estate et eu eurovision eus
    events exchange expert exposed express extraspace fage fail fairwinds faith family fan fans farm
    farmers fashion fast fedex feedback ferrari ferrero fi fidelity fido film final finance
    financial fire firestone firmdale fish fishing fit fitness fj fk flickr flights flir florist
    flowers fly fm fo foo food football ford forex forsale forum foundation fox fr free fresenius
    frl frogans frontier ftr fujitsu fun fund furniture futbol fyi ga gal gallery gallo gallup game
    games gap garden gay gb gbiz gd gdn ge gea gent genting george gf gg ggee gh gi gift gifts gives
    giving gl glass gle global globo gm gmail gmbh gmo gmx gn godaddy gold goldpoint golf goodyear
    goog google gop got gov gp gq gr grainger graphics gratis green gripe grocery group gs gt gu
    gucci guge guide guitars guru gw gy hair hamburg hangout haus hbo hdfc hdfcbank health
    healthcare help helsinki here hermes hiphop hisamitsu hitachi hiv hk hkt hm hn hockey holdings
    holiday homedepot homegoods homes homesense honda horse hospital host hosting hot hotels hotmail
    house how hr hsbc ht hu hughes hyatt hyundai ibm icbc ice icu id ie ieee ifm ikano il im imamat
    imdb immo immobilien in inc industries infiniti info ing ink institute insurance insure int
    international intuit investments io ipiranga iq ir irish is ismaili ist istanbul it itau itv
    jaguar java jcb je jeep jetzt jewelry jio jll jm jmp jnj jo jobs joburg jot joy jp jpmorgan jprs
    juegos juniper kaufen kddi ke kerryhotels kerryproperties kfh kg kh ki kia kids kim kindle
    kitchen kiwi km kn koeln komatsu kosher kp kpmg kpn kr krd kred kuokgroup kw ky kyoto kz la
    lacaixa lamborghini lamer land landrover lanxess lasalle lat latino latrobe law lawyer lb lc lds
    lease leclerc lefrak legal lego lexus lgbt li lidl life lifeinsurance lifestyle lighting like
    lilly limited limo lincoln link live living lk llc llp loan loans locker locus lol london lotte
    lotto love lpl lplfinancial lr ls lt ltd ltda lu lundbeck luxe luxury lv ly ma madrid maif
    maison makeup man management mango map market marketing markets marriott marshalls mattel mba mc
    mckinsey md me med media meet melbourne meme memorial men menu merck merckmsd mg mh miami
    microsoft mil mini mint mit mitsubishi mk ml mlb mls mm mma mn mo mobi mobile moda moe moi mom
    monash money monster mormon mortgage moscow moto motorcycles mov movie mp mq mr ms msd mt mtn
    mtr mu museum music mv mw mx my mz na nab nagoya name navy nba nc ne nec net netbank netflix
    network neustar new news next nextdirect nexus nf nfl ng ngo nhk ni nico nike nikon ninja nissan
    nissay nl no nokia norton now nowruz nowtv np nr nra nrw ntt nu nyc nz obi observer office
    okinawa olayan olayangroup ollo om omega one ong onl online ooo open oracle orange org organic
    origins osaka otsuka ott ovh pa page panasonic paris pars partners parts party pay pccw pe pet
    pf pfizer pg ph pharmacy phd philips phone photo photography photos physio pics pictet
    pictures pid pin ping pink pioneer pizza pk pl place play playstation plumbing plus pm pn pnc
    pohl poker politie porn post pr praxi press prime pro prod productions prof progressive promo
    properties property protection pru prudential ps pt pub pw pwc py qa qpon quebec quest racing
    radio re read realestate realtor realty recipes red redumbrella rehab reise reisen reit reliance
    ren rent rentals repair report republican rest restaurant review reviews rexroth rich richardli
    ricoh ril rio rip ro rocks rodeo rogers room rs rsvp ru rugby ruhr run rw rwe ryukyu sa saarland
    safe safety sakura sale salon samsclub samsung sandvik sandvikcoromant sanofi sap sarl sas save
    saxo sb sbi sbs sc scb schaeffler schmidt scholarships school schule schwarz science scot sd se
    search seat secure security seek select sener services seven sew sex sexy sfr sg sh shangrila
    sharp shell shia shiksha shoes shop shopping shouji show si silk sina singles site sj sk ski
    skin sky skype sl sling sm smart smile sn sncf so soccer social softbank software sohu solar
    solutions song sony soy spa space sport spot sr srl ss st stada staples star statebank statefarm
    stc stcgroup stockholm storage store stream studio study style su sucks supplies supply support
    surf surgery suzuki sv swatch swiss sx sy sydney systems sz tab taipei talk taobao target
    tatamotors tatar tattoo tax taxi tc tci td tdk team tech technology tel temasek tennis teva tf tg
    th thd theater theatre tiaa tickets tienda tips tires tirol tj tjmaxx tjx tk tkmaxx tl tm tmall
    tn to today tokyo tools top toray toshiba total tours town toyota toys tr trade trading training
    travel travelers travelersinsurance trust trv tt tube tui tunes tushu tv tvs tw tz ua ubank ubs
    ug uk unicom university uno uol ups us uy uz va vacations vana vanguard vc ve vegas ventures
    verisign versicherung vet vg vi viajes video vig viking villas vin vip virgin visa vision viva
    vivo vlaanderen vn vodka volvo vote voting voto voyage vu wales walmart walter wang wanggou watch
    watches weather weatherchannel web webcam weber website wed wedding weibo wf whoswho wien wiki
    williamhill win windows wine winners wme woodside work works world wow ws wtc wtf xbox xerox
    xihuan xin xn--11b4c3d xn--1ck2e1b xn--1qqw23a xn--2scrj9c xn--30rr7y xn--3bst00m xn--3ds443g
    xn--3e0b707e xn--3hcrj9c xn--3pxu8k xn--42c2d9a xn--45br5cyl xn--45brj9c xn--45q11c xn--4dbrk0ce
    xn--4gbrim xn--54b7fta0cc xn--55qw42g xn--55qx5d xn--5su34j936bgsg xn--5tzm5g xn--6frz82g
    xn--6qq986b3xl xn--80adxhks xn--80ao21a xn--80aqecdr1a xn--80asehdb xn--80aswg xn--8y0a063a
    xn--90a3ac xn--90ae xn--90ais xn--9dbq2a xn--9et52u xn--9krt00a xn--b4w605ferd xn--bck1b9a5dre4c
    xn--c1avg xn--c2br7g xn--cck2b3b xn--cckwcxetd xn--cg4bki xn--clchc0ea0b2g2a9gcd xn--czr694b
    xn--czrs0t xn--czru2d xn--d1acj3b xn--d1alf xn--e1a4c xn--eckvdtc9d xn--efvy88h xn--fct429k
    xn--fhbei xn--fiq228c5hs xn--fiq64b xn--fiqs8s xn--fiqz9s xn--fjq720a xn--flw351e xn--fpcrj9c3d
    xn--fzc2c9e2c xn--fzys8d69uvgm xn--g2xx48c xn--gckr3f0f xn--gecrj9c xn--gk3at1e xn--h2breg3eve
    xn--h2brj9c xn--h2brj9c8c xn--hxt814e xn--i1b6b1a6a2e xn--imr513n xn--io0a7i xn--j1aef xn--j1amh
    xn--j6w193g xn--jlq480n2rg xn--jvr189m xn--kcrx77d1x4a xn--kprw13d xn--kpry57d xn--kput3i xn--l1acc
    xn--lgbbat1ad8j xn--mgb9awbf xn--mgba3a3ejt xn--mgba3a4f16a xn--mgba7c0bbn0a xn--mgbaam7a8h
    xn--mgbab2bd xn--mgbah1a3hjkrd xn--mgbai9azgqp6j xn--mgbayh7gpa xn--mgbbh1a xn--mgbbh1a71e
    xn--mgbc0a9azcg xn--mgbca7dzdo xn--mgbcpq6gpa1a xn--mgberp4a5d4ar xn--mgbgu82a xn--mgbi4ecexp
    xn--mgbpl2fh xn--mgbt3dhd xn--mgbtx2b xn--mgbx4cd0ab xn--mix891f xn--mk1bu44c xn--mxtq1m
    xn--ngbc5azd xn--ngbe9e0a xn--ngbrx xn--node xn--nqv7f xn--nqv7fs00ema xn--nyqy26a xn--o3cw4h
    xn--ogbpf8fl xn--otu796d xn--p1acf xn--p1ai xn--pgbs0dh xn--pssy2u xn--q7ce6a xn--q9jyb4c
    xn--qcka1pmc xn--qxa6a xn--qxam xn--rhqv96g xn--rovu88b xn--rvc1e0am3e xn--s9brj9c xn--ses554g
    xn--t60b56a xn--tckwe xn--tiq49xqyj xn--unup4y xn--vermgensberater-ctb xn--vermgensberatung-pwb
    xn--vhquv xn--vuq861b xn--w4r85el8fhu5dnra xn--w4rs40l xn--wgbh1c xn--wgbl6a xn--xhq521b
    xn--xkc2al3hye2a xn--xkc2dl3a5ee0h xn--y9a3aq xn--yfro4i67o xn--ygbi2ammx xn--zfr164b xxx xyz
    yachts yahoo yamaxun yandex ye yodobashi yoga yokohama you youtube yt yun za zappos zara zero zip
    zm zone zuerich zw
    """.trimIndent().split(Regex("""\s+""")).toHashSet()
}

private val HTTP_SCHEME_REGEX = Regex("""^[hH][tT][tT][pP][sS]?://""")
private val FTP_SCHEME_REGEX = Regex("""^[fF][tT][pP]://""")
private val FILE_SCHEME_REGEX = Regex("""^[fF][iI][lL][eE]://""")

private fun matchUrl(text: String, start: Int): Int {
    val n = text.length
    if (start >= n) return start
    // Scheme URLs: http(s)://, ftp://, file://
    val sub = text.substring(start)
    if (HTTP_SCHEME_REGEX.containsMatchIn(sub)) {
        val afterScheme = start + if (text[start + 4] == 's' || text[start + 4] == 'S') 8 else 7
        var p = matchUriLogin(text, afterScheme)
        val hostEnd = matchUriHostLoose(text, p)
        if (hostEnd == p) return start
        p = hostEnd
        p = matchUriPort(text, p)
        p = matchHttpPath(text, p)
        p = matchUriQuery(text, p)
        p = matchUriFragment(text, p)
        return p
    }
    if (FTP_SCHEME_REGEX.containsMatchIn(sub)) {
        var p = start + 6
        p = matchUriLogin(text, p)
        val hostEnd = matchUriHostLoose(text, p)
        if (hostEnd == p) return start
        p = matchUriPort(text, hostEnd)
        val pathEnd = matchFtpOrFilePath(text, p)
        if (pathEnd == p) return start
        p = pathEnd
        if (p + 6 <= n && text.regionMatches(p, ";type=", 0, 6, ignoreCase = true) &&
            p + 6 < n && text[p + 6] in charArrayOf('a', 'A', 'i', 'I', 'd', 'D')
        ) {
            p += 7
        }
        p = matchUriFragment(text, p)
        return p
    }
    if (FILE_SCHEME_REGEX.containsMatchIn(sub)) {
        var p = start + 7
        val hostEnd = matchUriHostLoose(text, p)
        if (hostEnd > p) p = hostEnd
        val pathEnd = matchFtpOrFilePath(text, p)
        if (pathEnd == p) return start
        p = matchUriFragment(text, pathEnd)
        return p
    }

    // Scheme-less strict host URL or bare strict host (LUCENE-5391)
    val hostEnd = matchUriHostStrict(text, start)
    if (hostEnd <= start) return start

    val afterPort = matchUriPort(text, hostEnd)
    val afterPath = matchHttpPath(text, afterPort)
    val afterQuery = matchUriQuery(text, afterPath)
    val afterFragment = matchUriFragment(text, afterQuery)

    if (afterFragment > hostEnd) {
        return afterFragment
    }
    // Lookahead: {URIhostStrict} / [^-\w]
    if (hostEnd == n || (!isWordChar(text[hostEnd]) && text[hostEnd] != '-')) {
        return hostEnd
    }
    return start
}

private fun matchEmail(text: String, start: Int): Int {
    val n = text.length
    var p = matchEmailLabel(text, start)
    if (p == start) return start
    while (p < n && text[p] == '.') {
        val next = matchEmailLabel(text, p + 1)
        if (next == p + 1) break
        p = next
    }
    if (p >= n || text[p] != '@') return start
    p++
    val domainEnd = matchUriHostStrict(text, p, allowEmailBracket = true)
    return if (domainEnd > p) domainEnd else start
}

private fun matchEmailLabel(text: String, start: Int): Int {
    val n = text.length
    if (start >= n) return start
    if (text[start] == '"') {
        var p = start + 1
        while (p < n) {
            val ch = text[p]
            if (ch == '"') return p + 1
            if (ch == '\\' && p + 1 < n && text[p + 1].code <= 0x7F) {
                p += 2
            } else if (isEmailQuotedChar(ch)) {
                p++
            } else {
                return start
            }
        }
        return start
    }
    var p = start
    while (p < n && isEmailAtomText(text[p])) {
        p++
    }
    return p
}

private fun matchDomainLabels(text: String, start: Int): List<IntRange> {
    val ranges = ArrayList<IntRange>()
    var p = start
    while (true) {
        val end = matchSingleDomainLabel(text, p)
        if (end == p) break
        ranges.add(p until end)
        if (end >= text.length || text[end] != '.') break
        p = end + 1
    }
    return ranges
}

private fun matchSingleDomainLabel(text: String, start: Int): Int {
    val n = text.length
    if (start >= n || !isAsciiAlnum(text[start])) return start
    var p = start + 1
    var lastValid = p
    while (p < n) {
        val ch = text[p]
        if (isAsciiAlnum(ch)) {
            p++
            lastValid = p
        } else if (ch == '-') {
            p++
        } else {
            break
        }
    }
    return lastValid
}

private fun matchUriHostLoose(text: String, start: Int): Int {
    if (start < text.length && text[start] == '[') {
        val v6 = matchIPv6(text, start + 1)
        if (v6 > start + 1 && v6 < text.length && text[v6] == ']') return v6 + 1
    }
    val v4 = matchIPv4(text, start)
    val labels = matchDomainLabels(text, start)
    val domainEnd = if (labels.isNotEmpty()) labels.last().last + 1 else start
    return maxOf(v4, domainEnd)
}

private fun matchUriHostStrict(
    text: String,
    start: Int,
    allowEmailBracket: Boolean = false,
): Int {
    val n = text.length
    if (start < n && text[start] == '[') {
        val v6 = matchIPv6(text, start + 1)
        if (v6 > start + 1 && v6 < n && text[v6] == ']') return v6 + 1
        if (allowEmailBracket) {
            var p = start + 1
            while (p < n && text[p] != ']') {
                val ch = text[p]
                if (ch == '\\' && p + 1 < n && text[p + 1].code <= 0x7F) {
                    p += 2
                } else if (ch.code in 0x01..0x7F && ch != '[' && ch != '\n' && ch != '\r') {
                    p++
                } else {
                    return start
                }
            }
            if (p < n && text[p] == ']') return p + 1
        }
    }
    val v4 = matchIPv4(text, start)
    val labels = matchDomainLabels(text, start)
    var bestStrictDomain = start
    if (labels.size >= 2) {
        for (i in labels.size - 1 downTo 1) {
            val tld = text.substring(labels[i].first, labels[i].last + 1).lowercase()
            if (tld in ASCII_TLDS) {
                bestStrictDomain = labels[i].last + 1
                break
            }
        }
    }
    return maxOf(v4, bestStrictDomain)
}

private fun matchIPv4(text: String, start: Int): Int {
    var p = start
    for (octetIdx in 0 until 4) {
        if (octetIdx > 0) {
            if (p >= text.length || text[p] != '.') return start
            p++
        }
        val dStart = p
        while (p < text.length && p - dStart < 3 && text[p] in '0'..'9') p++
        if (p == dStart) return start
        val value = text.substring(dStart, p).toIntOrNull() ?: return start
        if (value !in 0..255) return start
    }
    return p
}

private fun matchIPv6(text: String, start: Int): Int {
    val n = text.length
    var p = start
    while (p < n && (isHexDigit(text[p]) || text[p] == ':' || text[p] == '.')) {
        p++
    }
    val slice = text.substring(start, p)
    return if (':' in slice && slice.length >= 2) p else start
}

private fun matchUriLogin(text: String, start: Int): Int {
    var p = matchUriLoginSegment(text, start)
    if (p < text.length && text[p] == ':') {
        p = matchUriLoginSegment(text, p + 1)
    }
    return if (p < text.length && text[p] == '@') p + 1 else start
}

private fun matchUriLoginSegment(text: String, start: Int): Int {
    var p = start
    val n = text.length
    while (p < n) {
        if (isUriUnreserved(text[p]) || isUriSubDelim(text[p])) {
            p++
        } else if (isPercentEncoded(text, p)) {
            p += 3
        } else {
            break
        }
    }
    return p
}

private fun matchUriPort(text: String, start: Int): Int {
    if (start >= text.length || text[start] != ':') return start
    var p = start + 1
    var digits = 0
    while (p < text.length && digits < 5 && text[p] in '0'..'9') {
        p++
        digits++
    }
    return if (digits > 0) p else start
}

private fun matchHttpPath(text: String, start: Int): Int {
    var p = start
    while (p < text.length && text[p] == '/') {
        p++
        while (p < text.length) {
            val ch = text[p]
            if (isUriUnreserved(ch) || ch == ';' || ch == ':' || ch == '@' || ch == '&' || ch == '=') {
                p++
            } else if (isPercentEncoded(text, p)) {
                p += 3
            } else {
                break
            }
        }
    }
    return p
}

private fun matchFtpOrFilePath(text: String, start: Int): Int {
    if (start >= text.length || text[start] != '/') return start
    var p = start
    while (p < text.length && text[p] == '/') {
        p++
        while (p < text.length) {
            val ch = text[p]
            if (isUriUnreserved(ch) || ch == '?' || ch == ':' || ch == '@' || ch == '&' || ch == '=') {
                p++
            } else if (isPercentEncoded(text, p)) {
                p += 3
            } else {
                break
            }
        }
    }
    return p
}

private fun matchUriQuery(text: String, start: Int): Int = matchQueryOrFragment(text, start, '?')

private fun matchUriFragment(text: String, start: Int): Int = matchQueryOrFragment(text, start, '#')

private fun matchQueryOrFragment(text: String, start: Int, prefix: Char): Int {
    if (start >= text.length || text[start] != prefix) return start
    var p = start + 1
    while (p < text.length) {
        val ch = text[p]
        if (isUriUnreserved(ch) || isUriSubDelim(ch) || ch == ':' || ch == '@' || ch == '/' || ch == '?') {
            p++
        } else if (isPercentEncoded(text, p)) {
            p += 3
        } else {
            break
        }
    }
    return p
}

private fun isPercentEncoded(text: String, i: Int): Boolean =
    i + 2 < text.length && text[i] == '%' && isHexDigit(text[i + 1]) && isHexDigit(text[i + 2])

private fun isHexDigit(ch: Char): Boolean =
    ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

private fun isAsciiAlnum(ch: Char): Boolean =
    ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9'

private fun isWordChar(ch: Char): Boolean = isAsciiAlnum(ch) || ch == '_'

private fun isUriUnreserved(ch: Char): Boolean =
    isAsciiAlnum(ch) || ch == '-' || ch == '.' || ch == '_' || ch == '~'

private fun isUriSubDelim(ch: Char): Boolean =
    ch == '!' || ch == '$' || ch == '&' || ch == '\'' || ch == '(' || ch == ')' ||
        ch == '*' || ch == '+' || ch == ',' || ch == ';' || ch == '='

private fun isEmailAtomText(ch: Char): Boolean =
    isAsciiAlnum(ch) || ch == '!' || ch == '#' || ch == '$' || ch == '%' || ch == '&' ||
        ch == '\'' || ch == '*' || ch == '+' || ch == '-' || ch == '/' || ch == '=' ||
        ch == '?' || ch == '^' || ch == '_' || ch == '`' || ch == '{' || ch == '|' ||
        ch == '}' || ch == '~'

private fun isEmailQuotedChar(ch: Char): Boolean {
    val c = ch.code
    return c in 0x01..0x08 || c == 0x0B || c == 0x0C || c in 0x0E..0x21 ||
        c in 0x23..0x5B || c in 0x5D..0x7E
}

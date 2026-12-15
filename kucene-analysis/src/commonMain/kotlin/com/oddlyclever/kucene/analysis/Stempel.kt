package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Polish stop words matching Apache Lucene's `PolishAnalyzer.getDefaultStopSet()`.
 */
public val PolishStopWords: Set<String> = setOf(
    "vol", "o.o.", "mgr", "godz", "zł", "www", "pl", "ul", "tel", "hab", "prof", "inż", "dr", "i",
    "u", "aby", "albo", "ale", "ani", "aż", "bardzo", "bez", "bo", "bowiem", "by", "byli", "bym",
    "był", "była", "było", "były", "być", "będzie", "będą", "chce", "choć", "co", "coraz", "coś",
    "czy", "czyli", "często", "dla", "do", "gdy", "gdyby", "gdyż", "gdzie", "go", "ich", "im",
    "inne", "iż", "ja", "jak", "jakie", "jako", "je", "jednak", "jednym", "jedynie", "jego", "jej",
    "jest", "jeszcze", "jeśli", "jeżeli", "już", "ją", "kiedy", "kilku", "kto", "która", "które",
    "którego", "której", "który", "których", "którym", "którzy", "lat", "lecz", "lub", "ma",
    "mają", "mamy", "mi", "miał", "mimo", "mnie", "mogą", "może", "można", "mu", "musi", "na",
    "nad", "nam", "nas", "nawet", "nic", "nich", "nie", "niej", "nim", "niż", "no", "nowe", "np",
    "nr", "o", "od", "ok", "on", "one", "oraz", "pan", "po", "pod", "ponad", "ponieważ", "poza",
    "przed", "przede", "przez", "przy", "raz", "razie", "roku", "również", "się", "sobie", "sposób",
    "swoje", "są", "ta", "tak", "takich", "takie", "także", "tam", "te", "tego", "tej", "temu",
    "ten", "teraz", "też", "to", "trzeba", "tu", "tych", "tylko", "tym", "tys", "tzw", "tę", "w",
    "we", "wie", "więc", "wszystko", "wśród", "właśnie", "z", "za", "zaś", "ze", "że", "żeby",
    "ii", "iii", "iv", "vi", "vii", "viii", "ix", "xi", "xii", "xiii", "xiv", "xv",
)

/**
 * Base reducer removing unreachable/gapped rows from a [StempelTrie].
 */
public open class StempelReduce {
    /** Optimizes [orig] by removing unreachable rows and compacting row indices. */
    public open fun optimize(orig: StempelTrie): StempelTrie {
        val cmds = ArrayList(orig.cmds)
        val orows = orig.rows
        val remap = IntArray(orows.size) { -1 }
        val rows = removeGaps(orig.root, orows, ArrayList(), remap)
        return StempelTrie(orig.forward, remap[orig.root], cmds, rows)
    }

    internal fun removeGaps(
        ind: Int,
        old: List<StempelRow>,
        to: MutableList<StempelRow>,
        remap: IntArray,
    ): MutableList<StempelRow> {
        remap[ind] = to.size
        val now = old[ind]
        to.add(now)
        for (c in now.cells.values) {
            if (c.ref >= 0 && remap[c.ref] < 0) {
                removeGaps(c.ref, old, to, remap)
            }
        }
        to[remap[ind]] = remapRow(now, remap)
        return to
    }

    internal fun remapRow(old: StempelRow, remap: IntArray): StempelRow {
        val res = StempelRow()
        for ((ch, c) in old.cells) {
            val nc = StempelCell(c)
            if (nc.ref >= 0) {
                nc.ref = remap[nc.ref]
            }
            res.cells[ch] = nc
        }
        return res
    }
}

/**
 * Trie reducer propagating uniform leaf patch commands upward closer to the trie root (`Lift-Up`).
 */
public class StempelLift(public val changeSkip: Boolean) : StempelReduce() {
    override fun optimize(orig: StempelTrie): StempelTrie {
        val cmds = ArrayList(orig.cmds)
        val orows = orig.rows
        val remap = IntArray(orows.size) { -1 }
        for (j in orows.size - 1 downTo 0) {
            liftUp(orows[j], orows)
        }
        val rows = removeGaps(orig.root, orows, ArrayList(), remap)
        return StempelTrie(orig.forward, remap[orig.root], cmds, rows)
    }

    /** Lifts uniform child commands into cells of [inRow] using node table [nodes]. */
    public fun liftUp(inRow: StempelRow, nodes: List<StempelRow>) {
        for (c in inRow.cells.values) {
            if (c.ref >= 0) {
                val to = nodes[c.ref]
                val sum = to.uniformCmd(changeSkip)
                if (sum >= 0) {
                    if (sum == c.cmd) {
                        if (changeSkip) {
                            if (c.skip != to.uniformSkip + 1) {
                                continue
                            }
                            c.skip = to.uniformSkip + 1
                        } else {
                            c.skip = 0
                        }
                        c.cnt += to.uniformCnt
                        c.ref = -1
                    } else if (c.cmd < 0) {
                        c.cnt = to.uniformCnt
                        c.cmd = sum
                        c.ref = -1
                        c.skip = if (changeSkip) to.uniformSkip + 1 else 0
                    }
                }
            }
        }
    }
}

/**
 * Lossy trie reducer merging compatible rows when non-empty cells do not collide.
 */
public open class StempelOptimizer : StempelReduce() {
    override fun optimize(orig: StempelTrie): StempelTrie {
        val cmds = ArrayList(orig.cmds)
        val rows = ArrayList<StempelRow>()
        val orows = orig.rows
        val remap = IntArray(orows.size)

        for (j in orows.size - 1 downTo 0) {
            val now = remapRow(orows[j], remap)
            var merged = false
            for (i in 0 until rows.size) {
                val q = merge(now, rows[i])
                if (q != null) {
                    rows[i] = q
                    merged = true
                    remap[j] = i
                    break
                }
            }
            if (!merged) {
                remap[j] = rows.size
                rows.add(now)
            }
        }

        val root = remap[orig.root]
        remap.fill(-1)
        val compacted = removeGaps(root, rows, ArrayList(), remap)
        return StempelTrie(orig.forward, remap[root], cmds, compacted)
    }

    /** Merges [master] into [existing] if compatible, or returns `null` on conflict. */
    public fun merge(master: StempelRow, existing: StempelRow): StempelRow? {
        val n = StempelRow()
        for ((ch, a) in master.cells) {
            val b = existing.cells[ch]
            val s = if (b == null) StempelCell(a) else merge(a, b) ?: return null
            n.cells[ch] = s
        }
        for ((ch, b) in existing.cells) {
            if (master.at(ch) == null) {
                n.cells[ch] = b
            }
        }
        return n
    }

    /** Merges cell [m] and cell [e], or returns `null` if they conflict. */
    public open fun merge(m: StempelCell, e: StempelCell): StempelCell? {
        if (m.skip != e.skip) return null
        val n = StempelCell()
        if (m.cmd >= 0) {
            if (e.cmd >= 0 && m.cmd != e.cmd) return null
            n.cmd = m.cmd
        } else {
            n.cmd = e.cmd
        }
        if (m.ref >= 0) {
            if (e.ref >= 0 && m.ref != e.ref) return null
            n.ref = m.ref
        } else {
            n.ref = e.ref
        }
        n.cnt = m.cnt + e.cnt
        n.skip = m.skip
        return n
    }
}

/**
 * Lossless trie optimizer merging rows only when active cells match identically in command,
 * reference, and skip count.
 */
public class StempelOptimizer2 : StempelOptimizer() {
    override fun merge(m: StempelCell, e: StempelCell): StempelCell? {
        if (m.cmd == e.cmd && m.ref == e.ref && m.skip == e.skip) {
            val c = StempelCell(m)
            c.cnt += e.cnt
            return c
        }
        return null
    }
}

/**
 * Frequency-pruning reducer discarding low-count patch commands in a [StempelTrie].
 */
public class StempelGener : StempelReduce() {
    override fun optimize(orig: StempelTrie): StempelTrie {
        val cmds = ArrayList(orig.cmds)
        val orows = orig.rows
        val remap = IntArray(orows.size) { 1 }
        for (j in orows.size - 1 downTo 0) {
            if (eat(orows[j], remap)) {
                remap[j] = 0
            }
        }
        remap.fill(-1)
        val rows = removeGaps(orig.root, orows, ArrayList(), remap)
        return StempelTrie(orig.forward, remap[orig.root], cmds, rows)
    }

    /** Prunes commands below 10% of the row's total frequency count and reports if [inRow] is dead. */
    public fun eat(inRow: StempelRow, remap: IntArray): Boolean {
        var sum = 0
        for (c in inRow.cells.values) {
            sum += c.cnt
            if (c.ref >= 0 && remap[c.ref] == 0) {
                c.ref = -1
            }
        }
        val frame = sum / 10
        var live = false
        for (c in inRow.cells.values) {
            if (c.cnt < frame && c.cmd >= 0) {
                c.cnt = 0
                c.cmd = -1
            }
            if (c.cmd >= 0 || c.ref >= 0) {
                live = true
            }
        }
        return !live
    }
}

/**
 * Compiles dictionary word-family tables (`stem form1 form2 ...`) into binary Stempel stemmer
 * tables, matching Apache Lucene `lucene-analysis-stempel`'s `Compile`.
 */
public object StempelTableCompiler {
    /**
     * Compiles [lines] using optimization recipe [method] (e.g. `"-0M2LG"` or `"M2"`) into a
     * [StempelTrie].
     */
    public fun compileTrie(method: String, lines: Iterable<String>): StempelTrie {
        require(method.isNotEmpty()) { "Stempel compile method must not be empty" }
        val backward = method[0] == '-'
        var q = if (backward) 1 else 0
        var storeOrig = false
        if (q < method.length && method[q] == '0') {
            storeOrig = true
            q++
        }
        var multi = false
        if (q < method.length && method[q] == 'M') {
            multi = true
            q++
        }
        val optimizers = method.substring(q)
        val diff = StempelDiff()
        var trie: StempelTrie = if (multi) StempelMultiTrie2(!backward) else StempelTrie(!backward)

        for (rawLine in lines) {
            val lower = rawLine.lowercase().trim()
            if (lower.isEmpty()) continue
            val parts = lower.split(WHITESPACE_REGEX)
            if (parts.isEmpty()) continue
            val stem = parts[0]
            if (storeOrig) {
                trie.add(stem, "-a")
            }
            for (k in 1 until parts.size) {
                val form = parts[k]
                if (form != stem) {
                    trie.add(form, diff.exec(form, stem))
                }
            }
        }

        val opt1 = StempelOptimizer()
        val opt2 = StempelOptimizer2()
        val liftSkip = StempelLift(true)
        val liftNoSkip = StempelLift(false)
        val gener = StempelGener()

        for (c in optimizers) {
            trie = when (c) {
                'G' -> trie.reduce(gener)
                'L' -> trie.reduce(liftSkip)
                'E' -> trie.reduce(liftNoSkip)
                '2' -> trie.reduce(opt2)
                '1' -> trie.reduce(opt1)
                else -> trie
            }
        }
        return trie
    }

    /**
     * Compiles [lines] using [method] and serializes the resulting table (method header + trie
     * payload) into Lucene-compatible binary bytes loadable by [StempelStemmer.load].
     */
    public fun compile(method: String, lines: Iterable<String>): ByteArray {
        val trie = compileTrie(method, lines)
        val out = StempelDataWriter()
        out.writeUTF(method)
        trie.store(out)
        return out.toByteArray()
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}

/**
 * Algorithmic dictionary-trie stemmer matching Apache Lucene `lucene-analysis-stempel`'s
 * `StempelStemmer`.
 */
public class StempelStemmer(public val stemmerTrie: StempelTrie) {
    /** Creates a [StempelStemmer] by decoding binary table bytes produced by Lucene or [StempelTableCompiler]. */
    public constructor(stemmerTable: ByteArray) : this(load(stemmerTable))

    /**
     * Stems [word] using the compiled patch trie, returning the stemmed word or `null` if no
     * patch command applied or stemming emptied the word.
     */
    public fun stem(word: CharSequence): String? {
        val cmd = stemmerTrie.getLastOnPath(word) ?: return null
        val buffer = StringBuilder(word)
        StempelDiff.apply(buffer, cmd)
        return if (buffer.isNotEmpty()) buffer.toString() else null
    }

    public companion object {
        /**
         * Loads a compiled binary stemmer table (e.g. Lucene's `stemmer_20000.tbl`) from
         * [stemmerTable].
         */
        public fun load(stemmerTable: ByteArray): StempelTrie {
            val reader = StempelDataReader(stemmerTable)
            val method = reader.readUTF().uppercase()
            return if ('M' !in method) {
                StempelTrie.read(reader)
            } else {
                StempelMultiTrie2.readMulti2(reader)
            }
        }
    }
}

/**
 * Token filter stemming tokens with a [StempelStemmer], matching Apache Lucene's `StempelFilter`.
 *
 * Input tokens shorter than [minLength] characters or contained in [exclusions] are left
 * unchanged.
 */
public class StempelFilter(
    private val stemmer: StempelStemmer,
    public val minLength: Int = DEFAULT_MIN_LENGTH,
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    init {
        require(minLength >= 1) { "minLength must be >= 1" }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return tokens.map { token ->
            if (token.term in exclusions || token.term.length < minLength) {
                token
            } else {
                val stemmed = stemmer.stem(token.term)
                if (stemmed != null && stemmed != token.term) token.copy(term = stemmed) else token
            }
        }
    }

    public companion object {
        /** Minimum length of input tokens processed by default (`3`). */
        public const val DEFAULT_MIN_LENGTH: Int = 3
    }
}

/**
 * Polish [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [StempelFilter], matching Apache Lucene's `PolishAnalyzer`.
 *
 * Because compiled Polish Stempel tables (`stemmer_20000.tbl`) are ~2.2 MB binary files, callers
 * supply the table via [StempelTrie] or raw [ByteArray] bytes (Lucene's `getDefaultTable()` is
 * intentionally omitted for unbundled table data).
 */
public class PolishAnalyzer(
    stemTable: StempelTrie,
    private val stopWords: Set<String> = PolishStopWords,
    private val stemExclusionSet: Set<String> = emptySet(),
) : Analyzer {
    /** Creates a [PolishAnalyzer] by loading compiled binary stemmer table bytes [stemTableBytes]. */
    public constructor(
        stemTableBytes: ByteArray,
        stopWords: Set<String> = PolishStopWords,
        stemExclusionSet: Set<String> = emptySet(),
    ) : this(StempelStemmer.load(stemTableBytes), stopWords, stemExclusionSet)

    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        StempelFilter(StempelStemmer(stemTable), exclusions = stemExclusionSet),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default Polish stop-word set, matching Lucene's `PolishAnalyzer.getDefaultStopSet()`. */
        public fun getDefaultStopSet(): Set<String> = PolishStopWords
    }
}

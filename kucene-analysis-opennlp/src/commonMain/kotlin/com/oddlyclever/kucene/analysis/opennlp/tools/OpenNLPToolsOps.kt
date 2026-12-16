package com.oddlyclever.kucene.analysis.opennlp.tools

import com.oddlyclever.kucene.analysis.opennlp.model.ChunkerME
import com.oddlyclever.kucene.analysis.opennlp.model.ChunkerModel
import com.oddlyclever.kucene.analysis.opennlp.model.DictionaryLemmatizer
import com.oddlyclever.kucene.analysis.opennlp.model.LemmatizerME
import com.oddlyclever.kucene.analysis.opennlp.model.LemmatizerModel
import com.oddlyclever.kucene.analysis.opennlp.model.NameFinderME
import com.oddlyclever.kucene.analysis.opennlp.model.POSModel
import com.oddlyclever.kucene.analysis.opennlp.model.POSTagFormat
import com.oddlyclever.kucene.analysis.opennlp.model.POSTaggerME
import com.oddlyclever.kucene.analysis.opennlp.model.SentenceDetectorME
import com.oddlyclever.kucene.analysis.opennlp.model.SentenceModel
import com.oddlyclever.kucene.analysis.opennlp.model.Span
import com.oddlyclever.kucene.analysis.opennlp.model.TokenNameFinderModel
import com.oddlyclever.kucene.analysis.opennlp.model.TokenizerME
import com.oddlyclever.kucene.analysis.opennlp.model.TokenizerModel
import com.oddlyclever.kucene.store.ResourceLoader

/**
 * Sentence detection wrapper over [SentenceModel], matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPSentenceDetectorOp`.
 */
public class NLPSentenceDetectorOp {
    private val sentenceSplitter: SentenceDetectorME?

    /** Creates an [NLPSentenceDetectorOp] backed by [model]. */
    public constructor(model: SentenceModel) {
        this.sentenceSplitter = SentenceDetectorME(model)
    }

    /** Creates a pass-through [NLPSentenceDetectorOp] returning the whole line as one span. */
    public constructor() {
        this.sentenceSplitter = null
    }

    /** Splits [line] into sentence character [Span]s. */
    public fun splitSentences(line: String): Array<Span> =
        sentenceSplitter?.sentPosDetect(line) ?: arrayOf(Span(0, line.length))
}

/**
 * Statistical tokenizer wrapper over [TokenizerModel], matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPTokenizerOp`.
 */
public class NLPTokenizerOp {
    private val tokenizer: TokenizerME?

    /** Creates an [NLPTokenizerOp] backed by [model]. */
    public constructor(model: TokenizerModel) {
        this.tokenizer = TokenizerME(model)
    }

    /** Creates a no-op [NLPTokenizerOp] returning a single span for each input sentence. */
    public constructor() {
        this.tokenizer = null
    }

    /** Tokenizes [sentence] into character [Span]s. */
    public fun getTerms(sentence: String): Array<Span> =
        tokenizer?.tokenizePos(sentence) ?: arrayOf(Span(0, sentence.length))
}

/**
 * Part-of-Speech tagging wrapper over [POSModel], matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPPOSTaggerOp`.
 */
public class NLPPOSTaggerOp(model: POSModel) {
    private val tagger: POSTaggerME = POSTaggerME(model, POSTagFormat.PENN)

    /** Returns predicted POS tags aligned with [words]. */
    public fun getPOSTags(words: Array<String>): Array<String> = tagger.tag(words)
}

/**
 * Phrase chunking wrapper over [ChunkerModel], matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPChunkerOp`.
 */
public class NLPChunkerOp(chunkerModel: ChunkerModel) {
    private val chunker: ChunkerME = ChunkerME(chunkerModel)

    /**
     * Predicts chunk tags (e.g., `B-NP`, `I-NP`, `B-VP`, `O`) for [words] with POS [tags],
     * optionally populating per-token [probs].
     */
    public fun getChunks(words: Array<String>, tags: Array<String>, probs: DoubleArray? = null): Array<String> {
        val chunks = chunker.chunk(words, tags)
        if (probs != null) {
            chunker.probs(probs)
        }
        return chunks
    }
}

/**
 * Combined dictionary and statistical lemmatizer wrapper, matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPLemmatizerOp`.
 *
 * When both [dictionaryLemmatizer] and [lemmatizerModel] are supplied, the dictionary lookup runs
 * first and the statistical model handles out-of-vocabulary `"O"` tokens.
 */
public class NLPLemmatizerOp(
    private val dictionaryLemmatizer: DictionaryLemmatizer?,
    lemmatizerModel: LemmatizerModel?,
) {
    private val lemmatizerME: LemmatizerME? = lemmatizerModel?.let { LemmatizerME(it) }

    init {
        require(dictionaryLemmatizer != null || lemmatizerModel != null) {
            "At least one of dictionaryLemmatizer or lemmatizerModel must be non-null"
        }
    }

    /** Returns lemmas for [words] paired with their POS tags [postags]. */
    public fun lemmatize(words: Array<String>, postags: Array<String>): Array<String> {
        var lemmas: Array<String>? = null
        var maxEntLemmas: Array<String>? = null
        if (dictionaryLemmatizer != null) {
            lemmas = dictionaryLemmatizer.lemmatize(words, postags)
            for (i in lemmas.indices) {
                if (lemmas[i] == "O") {
                    if (lemmatizerME != null) {
                        if (maxEntLemmas == null) {
                            maxEntLemmas = lemmatizerME.lemmatize(words, postags)
                        }
                        lemmas[i] = if (maxEntLemmas[i] == "_") words[i] else maxEntLemmas[i]
                    } else {
                        lemmas[i] = words[i]
                    }
                }
            }
        } else {
            val resolved = lemmatizerME!!.lemmatize(words, postags)
            for (i in resolved.indices) {
                if (resolved[i] == "_") resolved[i] = words[i]
            }
            lemmas = resolved
        }
        return lemmas
    }
}

/**
 * Named-entity recognition wrapper over [TokenNameFinderModel], matching
 * `org.apache.lucene.analysis.opennlp.tools.NLPNERTaggerOp`.
 */
public class NLPNERTaggerOp(model: TokenNameFinderModel) {
    private val nameFinder: NameFinderME = NameFinderME(model)

    /** Returns detected entity token [Span]s within [words], updating adaptive state. */
    public fun getNames(words: Array<String>): Array<Span> = nameFinder.find(words)

    /** Clears per-document adaptive state across document boundaries. */
    public fun reset() {
        nameFinder.clearAdaptiveData()
    }
}

/**
 * Process-wide cache of immutable OpenNLP models and lemma dictionaries loaded via [ResourceLoader],
 * matching `org.apache.lucene.analysis.opennlp.tools.OpenNLPOpsFactory`.
 */
public object OpenNLPOpsFactory {
    private val sentenceModels = HashMap<String, SentenceModel>()
    private val tokenizerModels = HashMap<String, TokenizerModel>()
    private val posTaggerModels = HashMap<String, POSModel>()
    private val chunkerModels = HashMap<String, ChunkerModel>()
    private val nerModels = HashMap<String, TokenNameFinderModel>()
    private val lemmaDicts = HashMap<String, DictionaryLemmatizer>()
    private val lemmatizerModels = HashMap<String, LemmatizerModel>()

    /** Returns an [NLPSentenceDetectorOp] loaded from cached resource [modelName], or pass-through when `null`. */
    public fun getSentenceDetector(modelName: String?): NLPSentenceDetectorOp {
        if (modelName == null) return NLPSentenceDetectorOp()
        val model = sentenceModels[modelName]
            ?: throw IllegalArgumentException("SentenceModel '$modelName' has not been loaded via ResourceLoader")
        return NLPSentenceDetectorOp(model)
    }

    /** Loads and caches [SentenceModel] under [modelName] from [loader] (no-op if already cached). */
    public fun getSentenceModel(modelName: String, loader: ResourceLoader): SentenceModel =
        sentenceModels.getOrPut(modelName) {
            SentenceModel(loader.openResource(modelName))
        }

    /** Returns an [NLPTokenizerOp] loaded from cached resource [modelName], or pass-through when `null`. */
    public fun getTokenizer(modelName: String?): NLPTokenizerOp {
        if (modelName == null) return NLPTokenizerOp()
        val model = tokenizerModels[modelName]
            ?: throw IllegalArgumentException("TokenizerModel '$modelName' has not been loaded via ResourceLoader")
        return NLPTokenizerOp(model)
    }

    /** Loads and caches [TokenizerModel] under [modelName] from [loader]. */
    public fun getTokenizerModel(modelName: String, loader: ResourceLoader): TokenizerModel =
        tokenizerModels.getOrPut(modelName) {
            TokenizerModel(loader.openResource(modelName))
        }

    /** Returns an [NLPPOSTaggerOp] loaded from cached resource [modelName]. */
    public fun getPOSTagger(modelName: String): NLPPOSTaggerOp {
        val model = posTaggerModels[modelName]
            ?: throw IllegalArgumentException("POSModel '$modelName' has not been loaded via ResourceLoader")
        return NLPPOSTaggerOp(model)
    }

    /** Loads and caches [POSModel] under [modelName] from [loader]. */
    public fun getPOSTaggerModel(modelName: String, loader: ResourceLoader): POSModel =
        posTaggerModels.getOrPut(modelName) {
            POSModel(loader.openResource(modelName))
        }

    /** Returns an [NLPChunkerOp] loaded from cached resource [modelName]. */
    public fun getChunker(modelName: String): NLPChunkerOp {
        val model = chunkerModels[modelName]
            ?: throw IllegalArgumentException("ChunkerModel '$modelName' has not been loaded via ResourceLoader")
        return NLPChunkerOp(model)
    }

    /** Loads and caches [ChunkerModel] under [modelName] from [loader]. */
    public fun getChunkerModel(modelName: String, loader: ResourceLoader): ChunkerModel =
        chunkerModels.getOrPut(modelName) {
            ChunkerModel(loader.openResource(modelName))
        }

    /** Returns an [NLPNERTaggerOp] loaded from cached resource [modelName]. */
    public fun getNERTagger(modelName: String): NLPNERTaggerOp {
        val model = nerModels[modelName]
            ?: throw IllegalArgumentException("TokenNameFinderModel '$modelName' has not been loaded via ResourceLoader")
        return NLPNERTaggerOp(model)
    }

    /** Loads and caches [TokenNameFinderModel] under [modelName] from [loader]. */
    public fun getNERTaggerModel(modelName: String, loader: ResourceLoader): TokenNameFinderModel =
        nerModels.getOrPut(modelName) {
            TokenNameFinderModel(loader.openResource(modelName))
        }

    /** Returns an [NLPLemmatizerOp] from cached [dictionaryFile] and/or [lemmatizerModelFile]. */
    public fun getLemmatizer(dictionaryFile: String?, lemmatizerModelFile: String?): NLPLemmatizerOp {
        require(dictionaryFile != null || lemmatizerModelFile != null) {
            "At least one of dictionaryFile or lemmatizerModelFile must be non-null"
        }
        val dict = dictionaryFile?.let {
            lemmaDicts[it]
                ?: throw IllegalArgumentException("DictionaryLemmatizer '$it' has not been loaded via ResourceLoader")
        }
        val model = lemmatizerModelFile?.let {
            lemmatizerModels[it]
                ?: throw IllegalArgumentException("LemmatizerModel '$it' has not been loaded via ResourceLoader")
        }
        return NLPLemmatizerOp(dict, model)
    }

    /** Loads and caches [DictionaryLemmatizer] under [dictionaryFile] from [loader]. */
    public fun getLemmatizerDictionary(dictionaryFile: String, loader: ResourceLoader): DictionaryLemmatizer =
        lemmaDicts.getOrPut(dictionaryFile) {
            DictionaryLemmatizer(loader.openResource(dictionaryFile))
        }

    /** Loads and caches [LemmatizerModel] under [modelName] from [loader]. */
    public fun getLemmatizerModel(modelName: String, loader: ResourceLoader): LemmatizerModel =
        lemmatizerModels.getOrPut(modelName) {
            LemmatizerModel(loader.openResource(modelName))
        }

    /** Clears all cached OpenNLP models and dictionaries. */
    public fun clearModels() {
        sentenceModels.clear()
        tokenizerModels.clear()
        posTaggerModels.clear()
        chunkerModels.clear()
        nerModels.clear()
        lemmaDicts.clear()
        lemmatizerModels.clear()
    }
}

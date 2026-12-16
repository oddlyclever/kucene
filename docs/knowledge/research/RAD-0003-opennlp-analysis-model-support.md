# OpenNLP model loading and inference in kucene-analysis-opennlp

RAD-0003 · 2026-12-16
Measured against: Apache Lucene 10.6.0 (`opennlp-tools` `2.5.10`)
Decided in: [ADR-0010](../decisions/ADR-0010-opennlp-analysis-architecture.md)

## Question

How should `:kucene-analysis-opennlp` load Apache OpenNLP `.bin` model archives and execute sentence detection, tokenization, part-of-speech tagging, phrase chunking, lemmatization, and named-entity recognition in pure Kotlin Multiplatform (`commonMain`), given that Apache Lucene's `lucene-analysis-opennlp` delegates all NLP work to the JVM-only `org.apache.opennlp:opennlp-tools` library?

## Trail

1. **Source inventory in Apache Lucene `10.6.0` (`lucene/analysis/opennlp`):**
   - `16` public Java source classes split into two layers:
     - `tools/` wrappers (`7` classes): `OpenNLPOpsFactory`, `NLPSentenceDetectorOp`, `NLPTokenizerOp`, `NLPPOSTaggerOp`, `NLPChunkerOp`, `NLPLemmatizerOp`, and `NLPNERTaggerOp`.
     - Analysis pipeline components (`9` classes): `OpenNLPSentenceBreakIterator`, `SentenceAttributeExtractor`, `OpenNLPTokenizer`, `OpenNLPTokenizerFactory` (`"openNlp"`), `OpenNLPPOSFilter`, `OpenNLPPOSFilterFactory` (`"openNlppos"`), `OpenNLPChunkerFilter`, `OpenNLPChunkerFilterFactory` (`"openNlpChunker"`), `OpenNLPLemmatizerFilter`, and `OpenNLPLemmatizerFilterFactory` (`"openNlpLemmatizer"`).
   - No model training or CLI code is exposed by Lucene; runtime analysis relies strictly on inference over pre-trained models and tab-separated lemma dictionaries (`en-test-lemmas.dict`).

2. **Empirical inspection of all `6` OpenNLP `.bin` test model archives bundled with Lucene `10.6.0`:**
   - Every `.bin` file (`en-test-sent.bin`, `en-test-tokenizer.bin`, `en-test-pos-maxent.bin`, `en-test-chunker.bin`, `en-test-lemmatizer.bin`, `en-test-ner.bin`) is a standard ZIP archive containing `manifest.properties`, one binary `.model` payload, and (on `pos` and `ner`) an optional `generator.featuregen` XML configuration.
   - Binary header & weight inspection across all `6` payloads (all `OpenNLP-Version=2.5.3`, `Manifest-Version=1.0`, `TrainerType=Event`):
     - `en-test-sent.bin` (`sent.model`, `567` bytes): `GIS` MaxEnt model, `2` outcomes (`['s', 'n']`), `3` outcome patterns, `31` predicates, `352` remaining weight bytes (`44` IEEE-754 big-endian doubles — exact match).
     - `en-test-tokenizer.bin` (`token.model`, `20,947` bytes): `GIS` MaxEnt model, `2` outcomes (`['F', 'T']`), `3` outcome patterns, `1,272` predicates, `11,272` remaining weight bytes (exact match).
     - `en-test-pos-maxent.bin` (`pos.model`, `24,092` bytes) + `generator.featuregen` (`1,930` bytes): `GIS` MaxEnt model, `35` Penn Treebank tags, `280` outcome patterns, `514` predicates, `14,944` remaining weight bytes (exact match).
     - `en-test-chunker.bin` (`chunker.model`, `149,633` bytes): `GIS` MaxEnt model, `12` chunk tags (`B-NP`, `B-VP`, ...), `302` outcome patterns, `3,856` predicates, `81,128` remaining weight bytes (exact match).
     - `en-test-lemmatizer.bin` (`lemmatizer.model`, `11,322` bytes): `GIS` MaxEnt model, `31` SES edit scripts (`D0s`, `R2ieD1nD0g`, ...), `62` outcome patterns, `465` predicates, `5,864` remaining weight bytes (exact match).
     - `en-test-ner.bin` (`nameFinder.model`, `2,929` bytes) + `generator.featuregen` (`1,906` bytes): `Perceptron` model, `3` outcomes (`['other', 'person-start', 'location-start']`), `4` outcome patterns, `93` predicates, `1,600` remaining weight bytes (exact match).

3. **Pipeline attribute and stream requirements in Kucene:**
   - `:kucene-core` already provides pull-based `TokenStream`, `Tokenizer`, `AttributeSource`, `SentenceAttribute`/`SentenceAttributeImpl`, `TypeAttribute`, `KeywordAttribute`, `OffsetAttribute`, `PositionIncrementAttribute`, and `PayloadAttribute`.
   - `:kucene-store` already provides `ResourceLoader`, `ResourceLoaderAware`, and `ClasspathResourceLoader`.
   - `:kucene-analysis` already provides `AbstractAnalysisFactory`, `TokenizerFactory`, `TokenFilterFactory`, `CustomAnalyzer`, `CharArrayIterator`, `SegmentingTokenizerBase`, `SentenceBreaker`, `KeywordRepeatFilter`, `RemoveDuplicatesTokenFilter`, and `TypeAsPayloadTokenFilter`.
   - Notice `OpenNLPTokenizer` -> `OpenNLPPOSFilter` -> `OpenNLPChunkerFilter` / `OpenNLPLemmatizerFilter` relies on per-sentence token buffering via `SentenceAttribute` and `TypeAttribute` updates (`B-NP` / `I-NP` or Penn POS tags), which maps cleanly onto `:kucene-core`'s pull `TokenStream` as well as list-based `Analyzer` adapters.

4. **Options evaluated:**
   - **Option A — Pure-Kotlin OpenNLP binary `.bin` reader + `GIS`/`Perceptron` + `BeamSearch` + standard feature/context generators in `commonMain`:** Decode standard ZIP (`STORED` and RFC 1951 `DEFLATE`), parse `manifest.properties`, `generator.featuregen` XML, and optional XML tag/abbreviation dictionaries, deserialize `GIS` and `Perceptron` binary model tables, and implement the built-in context/feature generators + `BeamSearch` sequence decoder in pure Kotlin without any external runtime dependencies.
   - **Option B — Pluggable tagger interfaces + `DictionaryLemmatizer` only (with JVM-only `actual` delegating to `opennlp-tools`):** Fails Kotlin Multiplatform parity completely on Android, Apple/Linux/Windows native, JS, and WasmJS because standard OpenNLP `.bin` models cannot be loaded outside JVM.
   - **Option C — Partial pure-Kotlin `.bin` port (sentence/tokenizer + dictionary lemmatizer only):** Leaves POS tagging, chunking, statistical lemmatization, and NER unimplemented even though all six OpenNLP tools share the exact same ZIP container, `GIS`/`Perceptron` weight evaluator, and `BeamSearch` decoder.

## Findings

1. All `6` OpenNLP task models share a single, compact runtime architecture: a standard ZIP archive wrapping `manifest.properties` + one `GIS` (MaxEnt softmax) or `Perceptron` binary weight matrix + optional `generator.featuregen` XML.
2. `GIS` and `Perceptron` binary `.model` files use identical sparse outcome-pattern + double-array framing that decodes deterministically in ~150 lines of pure Kotlin `DataInput` logic, and pure-Kotlin ZIP + RFC 1951 `INFLATE` adds ~350 lines with zero external library dependencies.
3. Standard POS and NER XML feature generators instantiate a small fixed catalog of built-in `opennlp.tools.util.featuregen.*` factories (`Window`, `Token`, `TokenClass`, `Definition`, `PreviousMap`, `BigramName`, `Sentence`, `PosTagger`, `Prefix`, `Suffix`, `OutcomePrior`, `CharacterNgram`, `TokenPattern`, `AdditionalContext`) without needing general JVM reflection.
4. Keeping neural/ONNX OpenNLP models, legacy non-ZIP text models, model training, and arbitrary user-supplied Java `factory=` / `generator` class names out of scope avoids unbounded JVM/native dependencies while preserving 100% parity with all Apache Lucene `10.6.0` `lucene-analysis-opennlp` tests and models on every KMP target.

## Recommendation

Adopt **Option A** scoped to runtime inference over standard OpenNLP ZIP `.bin` (`GIS` MaxEnt and `Perceptron`) models and plain-text/XML dictionaries in pure Kotlin `commonMain`:

- Implement ZIP (`STORED` + RFC 1951 `DEFLATE`), `.properties`, lightweight XML (`featuregen` + tag/abbreviations dictionaries), `GISModel`, `PerceptronModel`, `BeamSearch`, and the 6 task models/evaluators (`SentenceDetectorME`, `TokenizerME`, `POSTaggerME`, `ChunkerME`, `DictionaryLemmatizer`/`LemmatizerME`, `NameFinderME`).
- Expose all `16` Apache Lucene `analysis.opennlp` public types (`tools/NLP*`, `OpenNLPSentenceBreakIterator`, `SentenceAttributeExtractor`, `OpenNLPTokenizer`, `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, `OpenNLPLemmatizerFilter`, and the 4 `ResourceLoaderAware` SPI factories) plus an `OpenNLPAnalyzer` facade for Kucene's `Analyzer` API.
- Verify differential parity in `jvmTest` against Apache Lucene `10.6.0` `lucene-analysis-opennlp` on all `6` bundled `.bin` models and `en-test-lemmas.dict`.

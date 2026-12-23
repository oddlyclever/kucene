# Pure-Kotlin OpenNLP model inference and pipeline architecture for kucene-analysis-opennlp

ADR-0010 · 2026-12-16 · Status: accepted

Follows from [RAD-0003](../research/RAD-0003-opennlp-analysis-model-support.md).

## Context

Apache Lucene's `lucene-analysis-opennlp` module exposes `16` public classes across `org.apache.lucene.analysis.opennlp` and `org.apache.lucene.analysis.opennlp.tools` built directly on Apache OpenNLP (`org.apache.opennlp:opennlp-tools`) and `java.text.BreakIterator`:

- `OpenNLPOpsFactory`, `NLPSentenceDetectorOp`, `NLPTokenizerOp`, `NLPPOSTaggerOp`, `NLPChunkerOp`, `NLPLemmatizerOp`, and `NLPNERTaggerOp` for model loading, caching, sentence splitting, word tokenization, POS tagging, chunking, dictionary + statistical lemmatization, and NER.
- `OpenNLPSentenceBreakIterator`, `SentenceAttributeExtractor`, `OpenNLPTokenizer`, `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, `OpenNLPLemmatizerFilter`, and their four `ResourceLoaderAware` SPI factories (`OpenNLPTokenizerFactory`, `OpenNLPPOSFilterFactory`, `OpenNLPChunkerFilterFactory`, `OpenNLPLemmatizerFilterFactory`).

As established in [RAD-0003](../research/RAD-0003-opennlp-analysis-model-support.md), every OpenNLP `.bin` model archive is a standard ZIP file containing `manifest.properties`, a binary `GIS` (MaxEnt) or `Perceptron` model table, and optional `generator.featuregen` XML. Meanwhile, Kucene's `commonMain` target set runs on JVM, Android, Apple/Linux/Windows native, JS, and WasmJS with no `opennlp-tools` runtime dependency and no `java.text.BreakIterator` or JVM reflection.

## Decision

1. **Implement pure-Kotlin OpenNLP binary model decoding and statistical inference in `commonMain`.**
   - `:kucene-analysis-opennlp` depends only on `:kucene-core`, `:kucene-analysis`, and the Kotlin standard library (`commonMain`), using an internal pure-Kotlin ZIP (`STORED` + RFC 1951 `DEFLATE`) archive reader so standard OpenNLP `.bin` models and tab-separated lemma dictionaries load identically across all KMP targets without pulling `:kucene-compat-lucene` into `:kucene-analysis-opennlp`.
   - Implement OpenNLP binary `GIS` (`GISModel`) and `Perceptron` (`PerceptronModel`) evaluators, `BeamSearch` decoding, built-in `featuregen` XML configuration + explicit factory dispatch, and all six task predictors (`SentenceDetectorME`, `TokenizerME`, `POSTaggerME`, `ChunkerME`, `DictionaryLemmatizer`/`LemmatizerME`, `NameFinderME`).

2. **Preserve Lucene's pull-based `TokenStream` filter pipeline alongside `Analyzer` integration.**
   - Implement `OpenNLPTokenizer`, `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, `OpenNLPLemmatizerFilter`, and `SentenceAttributeExtractor` over `:kucene-core`'s pull `TokenStream` (`CharTermAttribute`, `OffsetAttribute`, `PositionIncrementAttribute`, `SentenceAttribute`, `TypeAttribute`, `KeywordAttribute`) so per-sentence attribute buffering and multi-stage POS -> Chunker/Lemmatizer -> TypeAsPayload/KeywordRepeat pipelines preserve exact Lucene token attribute semantics.
   - Expose `OpenNLPTokenizerFactory` (`"openNlp"`), `OpenNLPPOSFilterFactory` (`"openNlppos"`), `OpenNLPChunkerFilterFactory` (`"openNlpChunker"`), and `OpenNLPLemmatizerFilterFactory` (`"openNlpLemmatizer"`) extending `TokenizerFactory`/`TokenFilterFactory` and implementing `ResourceLoaderAware`, plus `OpenNLPAnalyzer` for Kucene's list-based `Analyzer` call sites.

3. **Provide a pure-Kotlin `OpenNLPSentenceBreakIterator` implementing `SentenceBreaker`.**
   - `OpenNLPSentenceBreakIterator` implements the full `BreakIterator` navigation contract (`current`, `first`, `last`, `next`, `next(n)`, `previous`, `following`, `preceding`, `setText`, `getText`, `DONE`) over `String` and `CharArrayIterator` (plus `:kucene-analysis`'s `SentenceBreaker`) without extending `java.text.BreakIterator`.

4. **Define explicit OpenNLP scope boundaries (see [ADR-0007](ADR-0007-lucene-api-left-out.md)).**
   - **Inference only:** model training, cross-validation, CLI entrypoints, and evaluation harnesses are omitted.
   - **Built-in factories and feature generators only:** `manifest.properties` `factory=` and `generator.featuregen` `<generator class="...">` dispatch known built-in `opennlp.tools.*` implementations explicitly; unknown custom Java class names fail fast with `IllegalArgumentException` rather than silently mis-scoring.
   - **Classic statistical models only:** ZIP-packaged OpenNLP `.bin` models with `GIS` or `Perceptron` payloads are supported; ONNX neural models (`opennlp-dl`) and legacy pre-1.5 plain-text non-ZIP model files are out of scope.
   - **JVM-only APIs adapted:** `java.text.BreakIterator` inheritance, `java.io.InputStream`/`Path` overloads, and Lucene `ServiceLoader` auto-discovery are replaced by `OpenNLPSentenceBreakIterator` (`SentenceBreaker`), `ByteArray`/`ResourceLoader`, and explicit factory registration.

## Rejected alternatives

- **JVM-only `opennlp-tools` `actual` with stubs on Native/JS/WasmJS:** rejected because OpenNLP pipelines would silently fail or behave differently on non-JVM KMP targets.
- **Port only dictionary lemmatization and custom rule interfaces without `.bin` model decoding:** rejected because standard OpenNLP `.bin` files cannot be executed without `GIS`/`Perceptron` + `BeamSearch`, and sharing one compact inference engine covers all six OpenNLP tools uniformly.
- **Depend on `:kucene-compat-lucene` strictly to reuse `Deflate.inflate`:** rejected because analysis modules should not pull codec and segment storage abstractions onto their public API classpath for a single internal RFC 1951 inflate helper.

## Consequences

- `:kucene-analysis-opennlp` loads unmodified Apache OpenNLP `.bin` models and lemma dictionaries identically on JVM, Android, Apple/Linux/Windows native, JS, and WasmJS.
- Differential tests in `jvmTest` compare `OpenNLPSentenceBreakIterator`, `OpenNLPTokenizer`, `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, `OpenNLPLemmatizerFilter`, `NLPNERTaggerOp`, `OpenNLPOpsFactory`, and all four factories directly against Apache Lucene `10.6.0` `lucene-analysis-opennlp` using the same binary `.bin` models.
- Adding support for additional built-in OpenNLP feature generators later requires only adding a case to the explicit feature generator factory without breaking public APIs.

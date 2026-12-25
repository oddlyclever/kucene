---
name: com-oddlyclever-kucene-analysis-opennlp
description: >-
  Sentence splitting, statistical word tokenization, part-of-speech tagging,
  phrase chunking, lemmatization (dictionary and statistical), and named-entity
  recognition (NER) in Kotlin Multiplatform using Apache OpenNLP .bin models and
  tab-separated lemma dictionaries. Use instead of hand-rolling sentence
  boundary rules, Penn Treebank POS tagging, noun/verb phrase chunkers, or
  POS-aware lemmatizers when migrating from Apache Lucene's
  lucene-analysis-opennlp module. For general language stemming, stop words,
  synonyms, or phonetic analysis, use com.oddlyclever.kucene:kucene-analysis.
license: Apache-2.0
metadata:
  version: "0.1.0"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene OpenNLP analysis

## What it solves

Statistical NLP pipelines in Apache Lucene® pair a binary OpenNLP sentence detector and tokenizer with sequence-aware filters for part-of-speech tagging, phrase chunking, POS-sensitive lemmatization, and named-entity recognition. This module runs unmodified Apache OpenNLP `.bin` models (`GIS` maximum-entropy and `Perceptron` ZIP archives) and tab-separated lemma dictionaries purely in Kotlin Multiplatform (`jvm`, `android`, native, `js`, and `wasmJs`) with no runtime dependency on `org.apache.opennlp:opennlp-tools` or `java.text.BreakIterator`.

## How it is meant to be used

Load your OpenNLP `.bin` models and optional lemma dictionaries into a `ClasspathResourceLoader` (from `com.oddlyclever.kucene:kucene-store`) and assemble an `OpenNLPAnalyzer` pipeline:

```kotlin
val analyzer = OpenNLPAnalyzer.builder(loader)
    .withTokenizer(sentenceModel = "en-sent.bin", tokenizerModel = "en-token.bin")
    .withPOSTagger(posTaggerModel = "en-pos-maxent.bin")
    .withKeywordRepeat()
    .withLemmatizer(dictionary = "en-lemmas.dict", lemmatizerModel = "en-lemmatizer.bin")
    .withRemoveDuplicates()
    .build()

val tokens = analyzer.tokenize("body", "They sent him running in the evening.")
```

To inspect `TypeAttribute`, `SentenceAttribute`, `KeywordAttribute`, or `PayloadAttribute` directly across pull tokens, consume `analyzer.tokenStream(fieldName, text)` inside a `reset()` / `incrementToken()` / `end()` / `close()` loop, or wire `OpenNLPTokenizer`, `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, and `OpenNLPLemmatizerFilter` together over `OpenNLPOpsFactory`. For standalone sentence boundary iteration or named-entity spans, instantiate `OpenNLPSentenceBreakIterator` (`SentenceBreaker`) or `NLPNERTaggerOp` (`NameFinderME`).

## Invariants and traps

**Register every model and dictionary on the `ResourceLoader` before calling `inform()` or `build()`.** Reading an unregistered model throws `IllegalArgumentException` from `OpenNLPOpsFactory` with no silent fallback.

**Run `OpenNLPTokenizer` upstream of every OpenNLP filter, and run `OpenNLPPOSFilter` before `OpenNLPChunkerFilter` or `OpenNLPLemmatizerFilter`.** `OpenNLPPOSFilter`, `OpenNLPChunkerFilter`, and `OpenNLPLemmatizerFilter` group tokens by `SentenceAttribute` and read upstream POS tags from `TypeAttribute`; missing sentence indices collapse all tokens into sentence `0` and produce uninformative default tags or wrong lemmas.

**Place `KeywordRepeatTokenStreamFilter` before lemmatization (after POS tagging) when indexing both surface forms and lemmas.** Placing it after `OpenNLPLemmatizerFilter` emits duplicated lemmatized forms rather than preserving the surface word with `KeywordAttribute.isKeyword() == true`.

**Call `NLPNERTaggerOp.reset()` between documents.** Named-entity recognition maintains adaptive document memory across sentences via `PreviousMapFeatureGenerator`; omitting `reset()` leaks entity bias from earlier documents into unrelated texts.

**Do not reuse cached resources across unrelated tests without calling `OpenNLPOpsFactory.clearModels()`.** Models cached by resource name remain resident in `OpenNLPOpsFactory` for the lifetime of the process until cleared.

## What moved, and what it used to be called

This is the first release (`0.1.0`). Classes ported from `org.apache.lucene.analysis.opennlp` and `org.apache.lucene.analysis.opennlp.tools` live under `com.oddlyclever.kucene.analysis.opennlp` and `com.oddlyclever.kucene.analysis.opennlp.tools`. `OpenNLPSentenceBreakIterator` is pure Kotlin and implements `com.oddlyclever.kucene.analysis.SentenceBreaker` rather than extending `java.text.BreakIterator` (exposing `current`, `first`, `last`, `next`, `previous`, `following`, `preceding`, `setText`, and `DONE`).

OpenNLP model and predictor classes (`SentenceModel`, `TokenizerModel`, `POSModel`, `ChunkerModel`, `TokenNameFinderModel`, `LemmatizerModel`, `DictionaryLemmatizer`, `SentenceDetectorME`, `TokenizerME`, `POSTaggerME`, `ChunkerME`, `NameFinderME`, `LemmatizerME`, `Span`, `BeamSearch`) live in `com.oddlyclever.kucene.analysis.opennlp.model` rather than `opennlp.tools.*`. Factories expose both pull-stream `create(input: TokenStream)` / `create(factory: AttributeFactory)` methods and `:kucene-analysis` `create()` adapters.

## What it is not for

It does not bundle OpenNLP `.bin` models or lemma dictionaries, train new statistical models, or run ONNX/neural (`opennlp-dl`) or pre-ZIP plain-text OpenNLP 1.x models. Custom Java class names in `manifest.properties` `factory=` or `generator.featuregen` outside the built-in OpenNLP catalog are refused with `IllegalArgumentException`. General stemming, stop-word lists, synonyms, and phonetic filters live in `com.oddlyclever.kucene:kucene-analysis` (`com.oddlyclever.kucene.analysis`).

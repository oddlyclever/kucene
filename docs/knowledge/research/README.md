# Research

Investigations: the question, the trail of options compared and ruled out, what turned out to be true, and a recommendation. A research log may end without a decision. When its recommendation is committed to, the decision moves to an ADR and the two cross-link.

| ID | Question |
|---|---|
| [RAD-0001](RAD-0001-native-storage-format.md) | What should Kucene's native index storage format be? |
| [RAD-0002](RAD-0002-custom-queries-and-analysis-extensions.md) | How common are custom queries and analysis filters, and how should Kucene support them? |
| [RAD-0003](RAD-0003-opennlp-analysis-model-support.md) | How should `:kucene-analysis-opennlp` load OpenNLP `.bin` models and run inference in pure Kotlin? |
| [RAD-0004](RAD-0004-lucene-8-index-read-path.md) | Should Kucene read indexes written by Lucene 8.x, and what does it take? |
| [RAD-0005](RAD-0005-icu-analysis.md) | How should Kucene port Lucene's ICU analysis module, given the Unicode version gap? |
| [RAD-0006](RAD-0006-icu-collation.md) | How does Kucene produce ICU collation keys byte for byte without ICU4J? |
| [RAD-0007](RAD-0007-icu-transliteration.md) | How should Kucene port Apache Lucene 10.6.0's `ICUTransformFilter` and `ICUTransformFilterFactory` in pure Kotlin Multiplatform? |
| [RAD-0008](RAD-0008-flush-points-and-ram-buffer.md) | What would exact Lucene 10.6.0 flush-point parity require, and can Kotlin RAM accounting reproduce it deterministically? |

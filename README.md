<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/kucene-logo-dark.png">
    <img src="docs/images/kucene-logo.png" alt="Kucene" width="300">
  </picture>
</h1>

<p align="center"><strong>Full-text search and indexing for Kotlin Multiplatform</strong><br>JVM · Android · iOS · macOS · Linux · Windows · JavaScript · WebAssembly</p>

Kucene is a full-text search library for **Kotlin Multiplatform**, modelled on Apache Lucene®. It is split into modules so that a small, dependency-free core can run on mobile, desktop native, the JVM and the browser, and richer features are separate libraries you opt into.

Kucene is compatible with Apache Lucene® indexes: it reads the indexes of every Apache Lucene 9.x and 10.x release, and writes Lucene 10.6 and 9.12 index files. Behaviour that mirrors Apache Lucene is checked by differential tests that run the same input through Apache Lucene and Kucene and compare the results.

Kucene is an independent, open-source community project. It is not tied to any product, and contributions are welcome.

> **Status: 0.1.1.** This is the first version on Maven Central. The API may still change before 1.0.

## Quick start

```kotlin
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField

val index = InMemoryIndex()
index.addDocument(Document.of(StringField("id", "1"), TextField("body", "The quick brown fox")))
index.addDocument(Document.of(StringField("id", "2"), TextField("body", "A lazy brown dog")))

val hits = index.search(TermQuery("body", "brown"), topN = 10)
for (hit in hits.scoreDocs) {
    println("${index.document(hit.docId).get("id")} scored ${hit.score}")
}
```

## Installation

Kucene is on Maven Central. Add the modules you need to `commonMain`:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.oddlyclever.kucene:kucene-core:0.1.1")
        }
    }
}
```

Native, JavaScript and WebAssembly consumers need Kotlin 2.5 or later, because Kucene is published as a Kotlin Archive (ADR-0018).

## Modules

All modules share the group `com.oddlyclever.kucene`. [docs/modules.md](docs/modules.md) lists what each one contains in detail.

| Module | What it is for |
| --- | --- |
| `kucene-store` | Storage I/O with no dependencies: directories, inputs and outputs, file-system and browser (OPFS) backends, and core index utilities. |
| `kucene-core` | Documents, fields, analysis basics, queries, BM25 and other similarities, sorting, facets, grouping, joins and the in-memory index. |
| `kucene-analysis` | Language analysis: Lucene's common analyzers, plus Japanese, Korean, Chinese, Polish, phonetic and Morfologik support. |
| `kucene-analysis-icu` | ICU normalization, UTR #30 search folding, a normalizing char filter, script-aware tokenization, locale collation, and transliteration, matching Lucene's ICU module on Unicode 16. |
| `kucene-analysis-icu-collation` | ICU's root collation and locale tailorings for `kucene-analysis-icu`'s `Collator` and collation-key analyzer and field (optional, about 3.5 MB). |
| `kucene-analysis-icu-dictionaries` | ICU's Thai, Lao, Khmer, Burmese and Chinese/Japanese word dictionaries for `kucene-analysis-icu`'s tokenizer (optional, about 3 MB). |
| `kucene-analysis-icu-translit` | ICU's built-in transliteration rules and UCD 16 character names for `kucene-analysis-icu`'s `Transliterator` and `ICUTransformFilter` (optional, about 600 KB). |
| `kucene-analysis-opennlp` | Pure-Kotlin OpenNLP sentence detection, statistical tokenization, POS tagging, chunking, lemmatization and NER over standard `.bin` models. |
| `kucene-queryparser` | Query parsers: classic, complex-phrase, simple, surround, XML and the flexible parser. |
| `kucene-highlighter` | Snippets and highlighting: unified, classic and fast-vector highlighters. |
| `kucene-suggest` | Autocomplete and spelling suggestions. |
| `kucene-vectors` | Vector similarity, quantization and HNSW nearest-neighbour search. |
| `kucene-spatial3d` | 3D ellipsoidal geo shapes and queries. |
| `kucene-spatial-extras` | 2D and temporal spatial strategies, prefix trees, bounding-box and point-vector indexing, heatmaps and Geo3D shape adapters. |
| `kucene-replicator` | Near-real-time replication of a Lucene-format index from a primary writer to replicas. |
| `kucene-lucene-api` | Lucene-named aliases (`Term`, `BytesRef`, `SortField.Type`, `IOContext`) to port Lucene code with fewer edits; see `docs/lucene-migration.md`. |
| `kucene-compat-lucene` | The Lucene file formats shared by Lucene 9 and 10, read and written byte-compatibly, plus alternate codecs. |
| `kucene-compat-lucene10` | Reading and writing Apache Lucene 10 indexes. |
| `kucene-compat-lucene9` | Reading Apache Lucene 9.0 to 9.12 indexes, and writing 9.12 ones without doc values, points or term vectors. |
| `kucene-native` | A version-independent single-file segment container (`.kseg`). |
| `kucene-native-v1` | The v1 codec for the native `.kseg` format. |

The Japanese and Korean analyzers expect you to supply a dictionary, because Kucene does not bundle the IPADIC or mecab-ko-dic data.

## Platforms

`jvm`, `android`, `macosArm64`, `linuxX64`, `linuxArm64`, `mingwX64`, `iosArm64`, `iosSimulatorArm64`, `js` and `wasmJs`.

File-system directories are available on the JVM, Android and native targets. In the browser, use `ByteArrayDirectory` or an OPFS worker directory.

## Apache Lucene® compatibility

Kucene tracks Apache Lucene® **10.6.0**, and **9.12.1** for `kucene-compat-lucene9`. Every exported public class of the Lucene modules Kucene covers has a Kotlin counterpart. The exceptions are `internal.tests` and `internal.vectorization`, which Lucene exports only to its own modules. `lucene-backward-codecs` is covered by behaviour rather than class by class: indexes from every Lucene 9.x and 10.x release open, merge and upgrade as in Lucene 10.6, Lucene 8.x indexes open read-only on request, and older ones are refused (ADR-0012, ADR-0014).

## Building

You need JDK 21. The Gradle wrapper fetches everything else: Kotlin 2.5.0, Gradle 9.9.3 and the Android Gradle Plugin 9.5.3, with Android compile SDK 37.2 and min SDK 29.

```bash
./gradlew build
```

To run only the JVM tests:

```bash
./gradlew jvmTest
```

## Contributing

Contributions are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to set up the privacy hooks, how parity tests work and what a commit message should look like. Design decisions and research are recorded in [docs/knowledge](docs/README.md). To report a security problem, follow [SECURITY.md](SECURITY.md) rather than opening a public issue.

## License

Kucene is licensed under the Apache License 2.0; see [LICENSE](LICENSE). It is an independent implementation modelled on Apache Lucene, and portions are derived from Apache Lucene, which is also Apache 2.0 licensed. [NOTICE](NOTICE) lists those portions and the third-party work they carry with them, and [LICENSE-THIRD-PARTY](LICENSE-THIRD-PARTY) reproduces the corresponding license texts.

Apache®, Apache Lucene® and Lucene® are registered trademarks or trademarks of the Apache Software Foundation in the United States and/or other countries. Kucene is an independent project and is not affiliated with, endorsed, or sponsored by the Apache Software Foundation.

Maintained by [@bpappin](https://github.com/bpappin).

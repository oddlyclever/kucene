pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kucene"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

// Shared random-access storage I/O and read/write index/codec contracts
include(":kucene-store")
include(":kucene-compat-lucene")   // Lucene 9/10 formats shared by the per-version storage modules
include(":kucene-compat-lucene10") // Lucene 10 codec: reads and writes Lucene104Codec indexes
include(":kucene-compat-lucene9") // Lucene 9 codec: reads and writes Lucene912Codec indexes + earlier 9.x read
include(":kucene-native") // Native storage base: single-file .kseg container, IndexWriter, merge, reader
include(":kucene-native-v1") // Native storage format v1 codec (KuceneNative1)

// Minimal, zero-bloat full-text search core (BM25, postings, basic queries, StandardAnalyzer)
// suitable for constrained devices, mobile, web, and native desktop targets.
include(":kucene-core")

// Opt-in feature modules:
include(":kucene-analysis")    // stemmers, stop words, code/log tokenisers
include(":kucene-queryparser") // human/agent query syntax
include(":kucene-highlighter") // snippet extraction with matched spans
include(":kucene-vectors")     // HNSW vector search for hybrid BM25 + embeddings
include(":kucene-suggest")     // prefix, fuzzy, and infix autocomplete suggesters
include(":kucene-spatial3d")   // 3D ellipsoidal Geo3D geometry and point search
include(":kucene-spatial-extras") // Spatial4j shape model, prefix trees, bbox, and composite strategies
include(":kucene-analysis-icu-collation") // ICU collation data: CLDR root collation and locale tailorings
include(":kucene-analysis-icu-dictionaries") // ICU word dictionaries for Thai, Lao, Khmer, Burmese and CJK segmentation
include(":kucene-analysis-icu-translit") // ICU built-in transliteration rules and UCD character names
include(":kucene-analysis-icu") // ICU normalization, UTR #30 search folding and script-aware tokenization
include(":kucene-analysis-opennlp") // OpenNLP sentence detection, tokenization, POS tagging, chunking, lemmatization, and NER
include(":kucene-replicator") // near-real-time segment replication from a primary to replicas
include(":kucene-lucene-api") // Lucene-named aliases (Term, BytesRef, SortField.Type, IOContext) to ease porting Lucene code

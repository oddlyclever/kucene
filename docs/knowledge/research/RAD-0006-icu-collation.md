# RAD-0006: ICU collation for ICUCollationKeyAnalyzer

RAD-0006 · 2026-12-16 · Status: concluded
Measured against: Apache Lucene 10.6.0, ICU4J 77.1 (CLDR 47, Unicode 16.0.0)

## Question

How does Kucene produce the collation keys Lucene 10.6's `ICUCollationKeyAnalyzer`, `ICUCollationDocValuesField` and `ICUCollationAttributeFactory` index, byte for byte, without ICU4J?

## What Lucene uses

All three take an ICU `Collator` from the caller and index `collator.getRawCollationKey(text)`: the sort key bytes. The `Collator` is the user-facing API: callers write `Collator.getInstance(ULocale("de"))`, set strength (primary to identical), alternate handling (shifted for ignoring punctuation), case level, case first, numeric collation, French secondary ordering, and sometimes build a `RuleBasedCollator` from custom rules. Parity means the same key bytes for the same collator settings, so Kucene needs ICU's collator, not an approximation of the Unicode Collation Algorithm: ICU's keys use its own compressed primary weights, BOCSU for identical level and level separators.

## What ICU4J has

The collation implementation is `com.ibm.icu.impl.coll`: 51 classes, about 300 KB of bytecode. It splits into:

- **Runtime (needed for every locale):** `CollationData`, `CollationDataReader` (the binary `ucadata.icu` and tailoring format), `CollationIterator` with `UTF16CollationIterator` and `FCDUTF16CollationIterator`, `CollationKeys` (sort key writer), `CollationSettings`, `CollationRootElements`, `CollationFastLatin`, `CollationFCD`, `BOCSU`, `CollationTailoring`, `CollationLoader`, `RuleBasedCollator`.
- **Rule compiler (needed only for custom rules):** `CollationBuilder`, `CollationRuleParser`, `CollationDataBuilder`, `CollationWeights`, `CollationFastLatinBuilder`, `TailoredSet`, `ContractionsAndExpansions`.

The data is `coll/ucadata.icu` (577 KB, the root collation) and 175 locale `.res` bundles (2.7 MB together, `zh` 712 KB, `ko` 289 KB, `ja` 146 KB), each holding a tailoring's rules and, for most, a prebuilt binary (`%%CollationBin`) that the runtime reads without compiling rules.

## Recommendation

Port in two stages, each tested byte for byte against ICU4J 77.1's `getRawCollationKey` over every code point and random strings, for every strength and attribute combination:

1. The runtime with the root collation in `kucene-analysis-icu`, and locale tailorings, read from their prebuilt binaries, in an optional `kucene-analysis-icu-collation` artifact like the word dictionaries, so applications that never sort by locale do not carry 3 MB.
2. The rule compiler, for `RuleBasedCollator(rules)` and the few tailorings that ship without a binary.

## Findings

Stage 1 is done. The runtime ported as recommended, without `CollationFastLatin` (a speed path that produces the same keys) and without `previousCE` (backward iteration, which only string comparison uses, not sort keys). Tailorings are read from their prebuilt binaries; the generator resolves every bundle the way ICU4J's `CollationLoader` does (bundle fallback, `collations/default`, `search` prefixes) into an index, so lookups at runtime follow the same fallback without a resource-bundle reader. `private-unihan`, `private-pinyin` and `private-kana` types have no binary in ICU either and fail as they do there.

Verified against ICU4J 77.1: root sort keys for every code point plus 20,000 random strings under 11 attribute combinations, and every one of the 143 collation bundles with each of its collation types at tertiary and identical strength. Lucene's `ICUCollationKeyAnalyzer`, `ICUCollationDocValuesField` and `ICUCollationAttributeFactory` keys match Lucene 10.6's.

Kucene's analysis chain produces text terms, so `ICUCollationKeyAnalyzer` indexes the key as lowercase hex, as Kucene's `CollationKeyAnalyzer` already does; hex sorts in the same order as the raw bytes. The doc values field stores the raw key, exactly as Lucene does. Stage 2 is done too: `CollationRuleParser`, `CollationBuilder`, `CollationDataBuilder`, `CollationWeights` and `CollationRootElements` ported with a node-sharing `CharsTrieBuilder` and ICU's canonical closure (`CanonicalIterator`, with ICU4J's canonical start sets generated as data). The fast-Latin table builder is left out, as at runtime. Every locale's rule text compiled by Kucene gives the same keys as ICU4J compiling it, and as ICU's prebuilt binaries; the rule texts ship deflated in the collation data artifact for `[import]`.

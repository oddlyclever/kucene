---
name: com-oddlyclever-kucene-analysis-icu-collation
description: >-
  ICU 77's collation data (the CLDR root collation and every locale tailoring)
  that kucene-analysis-icu's Collator needs to produce the same sort keys as
  ICU4J and Lucene's ICUCollationKeyAnalyzer and ICUCollationDocValuesField.
  Add it, and call ICUCollationRootData.install() once, when sorting or range
  querying by language-aware order; leave it out to save about 3.5 MB.
license: Apache-2.0
metadata:
  version: "0.0.1-SNAPSHOT"
  repository: https://github.com/oddlyclever/kucene
---

# Kucene ICU collation data

## What it solves

Language-aware sorting ("ä" after "z" in Swedish, beside "ae" in German phonebook order, accents and case as secondary and tertiary differences) needs the Unicode Collation Algorithm's weights and each locale's tailoring. This artifact carries ICU 77's `ucadata.icu` and the prebuilt binary of every locale tailoring, so `com.oddlyclever:kucene-analysis-icu`'s `Collator` produces sort keys byte for byte identical to ICU4J 77.1, the ICU behind Lucene 10.6. It is a separate artifact because the data is about 3.5 MB.

## How it is meant to be used

```kotlin
ICUCollationRootData.install()   // once, at startup
val collator = Collator.getInstance("de@collation=phonebook")
collator.setStrength(Collator.SECONDARY)
val key = collator.getRawCollationKey("Müller")               // ICU's sort key bytes
val field = ICUCollationDocValuesField("name_sort", collator)  // same bytes Lucene stores
```

Locale IDs are ICU's: `de`, `sv_SE`, `zh_Hant_TW`, `de-AT`, with `@collation=<type>` for alternate orders such as `phonebook`, `pinyin`, `stroke` or `search`. An unknown locale falls back through its parents to the root order, as ICU does.

## Invariants and traps

**Install before creating collators.** Without `install()`, `Collator.getInstance` throws `UnsupportedOperationException`.

**Custom rules compile against the root order.** `RuleBasedCollator("&a < z")` builds a tailoring like ICU4J's `new RuleBasedCollator(rules)`, byte for byte; `[import de-u-co-phonebk]` pulls in a shipped locale's rules from this artifact. Invalid rules throw `CollationRuleParseException`.

**Tailorings decode on first use.** The first collator for a locale decodes and caches its tailoring.

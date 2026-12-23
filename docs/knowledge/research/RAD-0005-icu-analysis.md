# Porting lucene-analysis-icu to Kotlin Multiplatform

RAD-0005 · 2026-12-16 · Status: concluded, see [ADR-0013](../decisions/ADR-0013-icu-analysis-on-unicode-16-data.md)
Measured against: Apache Lucene 10.6.0 (ICU4J 77.1, Unicode 16.0); UTR #30 folding verification against ICU4J 78.3 (Unicode 17.0.0)

## Question

How should Kucene port Apache Lucene 10.6.0's `lucene-analysis-icu` module (GitHub #25) in pure Kotlin Multiplatform (`commonMain`), given that Lucene delegates Unicode normalization, UTR #30 character folding, script-aware word breaking, collation keys, and transliteration to the JVM-only ICU4J library (`77.1`, Unicode 16.0)? Specifically:

1. Which components can be built on `io.github.aughtone.normalize:unicode` and in-repo UTR #30 folding tables?
2. How should Kucene bridge the Unicode version gap between Lucene 10.6.0 (Unicode 16.0) and `aughtone-normalize` (Unicode 17.0.0)?
3. What options exist for the remaining components outside `aughtone-normalize`'s scope: collation keys, transliteration, dictionary-based word breaking, custom `.rbbi` rules, and `UnicodeSet` filter patterns?

## Trail

### 1. Apache Lucene 10.6.0 `lucene-analysis-icu` inventory

Inspecting `lucene/analysis/icu` shows 22 runtime Java source classes, 5 SPI factories, 2 RBBI rule configurations, and 5 UTR #30 folding definitions (plus 2 build-time tools not shipped in the runtime API):

- **Normalization (4 classes):**
  - `ICUNormalizer2Filter` and `ICUNormalizer2FilterFactory` (SPI name `"icuNormalizer2"`, accepting `form` in `nfc`, `nfkc`, `nfkc_cf`, `nfkc_scf` with default `nfkc_cf`; `mode` in `compose`, `decompose` with default `compose`; and an optional `UnicodeSet` `filter`).
  - `ICUNormalizer2CharFilter` and `ICUNormalizer2CharFilterFactory` (SPI name `"icuNormalizer2"`, supporting `nfc`, `nfkc`, `nfkc_cf` plus `mode` and optional `UnicodeSet` `filter`, updating character offset corrections while streaming through quick-check boundaries).
- **UTR #30 search folding (2 classes + compiled resource):**
  - `ICUFoldingFilter` (extends `ICUNormalizer2Filter` using ICU `utr30.nrm`, `Normalizer2.Mode.COMPOSE`) and `ICUFoldingFilterFactory` (SPI name `"icuFolding"`, supporting an optional `UnicodeSet` `filter`).
  - Built at code-generation time (`GenerateUTR30DataFiles`) from five rule files in `src/data/utr30/` (`BasicFoldings.txt`, `DiacriticFolding.txt`, `DingbatFolding.txt`, `HanRadicalFolding.txt`, `NativeDigitFolding.txt`) merged via ICU's `gennorm2` with `nfc.txt`, `nfkc.txt`, and `nfkc_cf.txt`.
- **Script-aware tokenization (10 classes + 2 `.rbbi`/`.brk` configs):**
  - `ICUTokenizer`, `ICUTokenizerConfig`, `DefaultICUTokenizerConfig` (`cjkAsWords`, `myanmarAsWords`), `ICUTokenizerFactory` (SPI name `"icu"`, `ResourceLoaderAware`, accepting `cjkAsWords`, `myanmarAsWords`, and `rulefiles` mapping 4-letter ISO 15924 script codes to custom `.rbbi` files).
  - `ScriptIterator` splits text into runs using UTR #24 `Script` and `Script_Extensions`, inherits combining marks (`Mc`, `Mn`, `Me`) into the preceding base script, optionally merges `Han`/`Hiragana`/`Katakana` into `UScript.JAPANESE` (`combineCJ = true`), and routes fullwidth digits `U+FF10..U+FF19` to `UScript.LATIN`.
  - `CompositeBreakIterator`, `BreakIteratorWrapper`, `CharArrayIterator`, `ScriptAttribute`, and `ScriptAttributeImpl` dispatch each script run to its break iterator and tag `ScriptAttribute` and `TypeAttribute` (`WORD_IDEO`, `WORD_HIRAGANA`, `WORD_KATAKANA`, `WORD_HANGUL`, `WORD_LETTER`, `WORD_NUMBER`, `WORD_EMOJI`, `<OTHER>`).
  - Bundled rules: `Default.rbbi` / `Default.brk` (UAX #29 word rules tailored to disable CJK dictionary chaining and emit status `300` for Kana, plus triggering `$ComplexContext` for dictionary scripts) and `MyanmarSyllable.rbbi` / `MyanmarSyllable.brk` (syllable rules using `Indic_Syllabic_Category`, `Word_Break`, and `Line_Break=Word_Joiner`).
- **Collation (4 classes):**
  - `ICUCollationKeyAnalyzer`, `ICUCollationDocValuesField`, `ICUCollationAttributeFactory`, and `ICUCollatedTermAttributeImpl` (wrapping ICU `Collator` / `RawCollationKey` bytes as term bytes or `SortedDocValuesField` values). Note that `:kucene-analysis` already defines pure-Kotlin `CollationKeyGenerator`, `CollationKeyAnalyzer`, `CollationDocValuesField`, and `CollationAttributeFactory` in `CollationApis.kt` without locale-specific UCA/CLDR tables.
- **Transliteration (2 classes):**
  - `ICUTransformFilter` and `ICUTransformFilterFactory` (SPI name `"icuTransform"`, accepting mandatory `id` and `direction` = `forward` | `reverse`, with an optimization extracting `getSourceSet()` on `RuleBasedTransliterator` instances).
- **Build-time tools (excluded from runtime):** `GenerateUTR30DataFiles` and `RBBIRuleCompiler`.

### 2. Foundation from `io.github.aughtone.normalize:unicode` and UTR #30 tables

Existing `aughtone-normalize` APIs cover NFC, NFD, NFKC, NFKD, Unicode case folding, and diacritic stripping (`nfd` + `mark.removed`). Its next release adds three primitives directly needed by `lucene-analysis-icu`:

- **`TextPolicy.NfkcCasefoldU17` (`text.u17:nfkc.casefold`):** Implements ICU's `nfkc_cf` form (NFKC + Casefold + `Default_Ignorable_Code_Point` removal), matching `ICUNormalizer2Filter` and `ICUNormalizer2CharFilter`'s default configuration.
- **`UnicodeScript.of`, `extensionsOf`, and `shortNameOf`:** Exposes UCD `Script`, `Script_Extensions`, and ISO 15924 short names needed by `ScriptIterator` and `ScriptAttribute`.
- **`UnicodeProperties.composeWith(value, decomposition, allowed)`:** An `@OptIn(InternalNormalizeApi::class)` entry point (with no binary/API stability promise) running UAX #15 composition over caller-supplied FULL decompositions using the library's canonical combining classes and canonical compositions with a per-composite veto predicate.

Out of scope for `aughtone-normalize` are the UTR #30 search fold itself (a withdrawn Unicode draft whose exact output is a Lucene-specific artifact), collation keys, transliteration, and dictionary-based word breaking.

To cover `ICUFoldingFilter` in Kucene cleanly without reverse-engineering ICU's opaque `utr30.nrm` binary format:

- Carry Lucene's five unmodified UTR #30 data files (`BasicFoldings.txt`, `DiacriticFolding.txt`, `DingbatFolding.txt`, `HanRadicalFolding.txt`, `NativeDigitFolding.txt`) with their Unicode, Inc. notices attached and an attribution in Kucene's `NOTICE`.
- Keep the build-time table generator that verifies property-expanded sections against the pinned UCD and derives `nfc`, `nfkc`, and `nfkc_cf` rules from UCD (applying Lucene's `nfc.txt` modification where canonical decompositions containing a Diacritic or `U+0653..U+0656` become one-way).
- Emulate `gennorm2` merge order (`BasicFoldings`, `DiacriticFolding`, `DingbatFolding`, `HanRadicalFolding`, `NativeDigitFolding`, then `nfc`, `nfkc`, `nfkc_cf` with **later mapping wins**), and execute `Utr30Folding.fold(value)` at runtime through `UnicodeProperties.composeWith`.
- Validate unpaired surrogates at the Kucene filter boundary (matching Lucene/UTF-16 behavior), since `Utr30Folding.fold` does not check for unpaired surrogates on its own.

### 3. Unicode 16.0 (Lucene 10.6.0) vs Unicode 17.0 (`aughtone-normalize`)

Apache Lucene 10.6.0 pins `icu4j 77.1` (Unicode 16.0), whereas the upcoming `aughtone-normalize` tables target Unicode 17.0.0. Inspecting the UCD diff from 16.0 to 17.0 quantifies the exact divergence:

- **Newly assigned in Unicode 17.0:** `4,803` code points (`1` with a decomposition: `U+A7F1`; `54` with case mappings).
- **Changes to existing Unicode 16.0 code points:**
  - `Script`: `0` changes.
  - Decompositions: `0` changes.
  - Case folding: `0` changes.
  - `Script_Extensions`: `16` changes (`U+0306`, `U+0308`, `U+0320`, `U+0323`, `U+0331`, `U+0951`, `U+0952`, `U+1CD5`–`U+1CD8`, `U+1CE2`, `U+1CE9`–`U+1CEB`, `U+1CED`).
  - `General_Category`: `1` change (`U+0295`, `Ll` → `Lo`).

Three options were weighed for handling this version gap:

1. **Option 1 — Unicode-16 compatibility view in Kucene (proposal to evaluate):** Wrap `aughtone-normalize`'s Unicode 17 tables in a small compatibility layer that masks the `4,803` age-17.0 code points as unassigned (`Script=Unknown`, `Cn`, identity under normalization/casefold/folding) and applies the `16` `Script_Extensions` overrides plus the `U+0295` category override, paired with UTR #30 tables generated from Lucene's Unicode 16 data (commit before `fe5a12300c6`).
   - *Open check required before committing:* verify whether any of the `4,803` Unicode 17.0 code points carry a non-zero `Canonical_Combining_Class` or participate in canonical compositions inside `UnicodeProperties.composeWith`, because segment-level masking around `composeWith` would not hide combining classes unless handled at segment boundaries or pre-check. Also note that `Utr30Folding`'s version assertion assumes matching table version when delegating to `composeWith`.
2. **Option 2 — Target Unicode 17.0 directly:** Simplest implementation (`TextPolicy.NfkcCasefoldU17` + Unicode 17 UTR #30 tables directly), at the cost of either an explicit diff allowlist in `jvmTest` against Lucene 10.6.0 (`icu4j 77.1`) or differing behavior on the `4,803` new code points and `16` `Script_Extensions` edits until Lucene advances to ICU 78+.
3. **Option 3 — Carry full standalone Unicode 16.0 normalization tables in Kucene:** Achieves exact 10.6.0 parity independent of `aughtone-normalize`, at the cost of duplicating UCD normalization/composition tables that `aughtone-normalize` already maintains.

### 4. Open questions outside `aughtone-normalize`

1. **Collation keys (`ICUCollationKeyAnalyzer`, `ICUCollationDocValuesField`, `ICUCollationAttributeFactory`, `ICUCollatedTermAttributeImpl`):**
   - *Option A — Pure-Kotlin UCA (UTS #10) + CLDR collation engine:* Exact `commonMain` support would require bundling DUCET weights, CLDR root and locale tailorings, contraction/expansion state, and ICU's compressed sort-key encoding (`RawCollationKey`). Note that Lucene itself warns that ICU `RawCollationKey` byte layouts are versioned per ICU release and not standardized across major versions.
   - *Option B — Platform `expect`/`actual` delegating to host collators:* Breaks JS and WasmJS parity because `Intl.Collator` compares strings without exposing sort-key byte arrays, and diverges across Android/Apple/JVM host ICU versions.
   - *Option C — Pluggable collation-key SPI / ADR deferral:* Reuse Kucene's `CollationKeyGenerator` pattern (`CollationApis.kt`) for deterministic pure-Kotlin keys (or DUCET root only if needed) and defer full CLDR locale-tailored ICU `RawCollationKey` byte compatibility unless required, recorded explicitly in an ADR (`ADR-0007` pattern).
2. **Transliteration (`ICUTransformFilter`, `ICUTransformFilterFactory`):**
   - *Option A — Full pure-Kotlin `RuleBasedTransliterator` + CLDR transforms:* Implementing ICU's full compound-ID resolver, bidirectional rule parser, context filters, variable expansion, and hundreds of CLDR transform scripts is a substantial standalone subsystem.
   - *Option B — Focused built-in search transforms + pluggable `Transliterator` SPI:* Provide a pure-Kotlin `Transliterator` abstraction implementing common search transforms explicitly named by Lucene (`Fullwidth-Halfwidth`, `Hiragana-Katakana`, `Traditional-Simplified`, `Latin-ASCII`, basic case/normalization compound steps) while deferring arbitrary CLDR rule files in an ADR.
3. **Word breaking (`ICUTokenizer`, `DefaultICUTokenizerConfig`, `ICUTokenizerFactory`):**
   - *Tier 1 (unblocked once `UnicodeScript` lands):* `ScriptIterator`, `ScriptAttribute`, `CompositeBreakIterator`, UAX #29 word segmentation (`Default.rbbi`, leveraging Kucene's existing UAX #29 tokenizer infrastructure), and `MyanmarSyllable.rbbi` (which needs only `Indic_Syllabic_Category`, `Word_Break`, and `Line_Break=Word_Joiner` properties plus ~30 lines of syllable rules).
   - *Tier 2 (open — dictionary breaking for Thai, Lao, Khmer, Myanmar words, and CJK words):* `DefaultICUTokenizerConfig(cjkAsWords = true, myanmarAsWords = true)` relies on ICU's dictionary break engines (`cjdict`, `thaidict`, `laodict`, `khmerdict`, `burmesedict`), multi-megabyte compressed tries + DP segmentation (note `:kucene-analysis-smartcn` / `:kucene-analysis-kuromoji` / `:kucene-analysis-nori` already exist separately in Kucene, whereas `Thailand`/Lao/Khmer/Myanmar `lucene-analysis-icu` uses ICU's dictionaries). Embedding all ICU dictionaries into `commonMain` substantially increases artifact/Wasm bundle size; modularizing dictionary packs or deferring dictionary break engines (or starting with `cjkAsWords = false, myanmarAsWords = false` UAX #29 + syllable mode) needs an ADR trade-off call.
   - *Tier 3 (open — custom `rulefiles` on `ICUTokenizerFactory`):* Compiling arbitrary `.rbbi` rule files at runtime requires porting ICU's full RBBI regex-to-DFA table compiler. Alternatives: support `cjkAsWords` / `myanmarAsWords` / named built-in configs (`Default`, `MyanmarSyllable`) and Kotlin `ICUTokenizerConfig` callbacks while rejecting or deferring dynamic `.rbbi` compilation unless an RBBI compiler is added.
4. **`UnicodeSet` filter argument (`ICUNormalizer2FilterFactory`, `ICUNormalizer2CharFilterFactory`, `ICUFoldingFilterFactory`):**
   - All three SPI factories accept `filter` as an ICU `UnicodeSet` pattern (e.g. `[^åäö]`). Decide whether to implement a compact `UnicodeSet` parser (character classes, ranges, negation, UCD `General_Category`/`Script`/`Block` subsets) or restrict patterns at launch.

## Findings

### Measured

1. **UTR #30 merge & ICU equivalence (`ICUFoldingFilter`):** In the UTR #30 reference generator, merging `BasicFoldings.txt`, `DiacriticFolding.txt`, `DingbatFolding.txt`, `HanRadicalFolding.txt`, `NativeDigitFolding.txt`, then derived `nfc`, `nfkc`, and `nfkc_cf` with later-mapping-wins yields `0` differences against ICU4J `78.3` loading Lucene's Unicode 17 `utr30.nrm` across `1,812,064` inputs (every code point, `300,000` random strings, and `400,000` fold-weighted strings); earlier-wins disagrees on `27,288` of `1,412,064` inputs. Both the conformance build test and frozen ICU corpus test pass with `0` failures against the upcoming `aughtone-normalize` release. `Block=Superscripts_And_Subscripts` is redundant because `NFKC_Casefold` already covers every digit in that block.
2. **UCD 16.0 → 17.0 delta:** Across existing Unicode 16.0 code points there are `0` `Script` changes, `0` decomposition changes, `0` case-folding changes, `16` `Script_Extensions` changes (`U+0306`, `U+0308`, `U+0320`, `U+0323`, `U+0331`, `U+0951`, `U+0952`, `U+1CD5`–`U+1CD8`, `U+1CE2`, `U+1CE9`–`U+1CEB`, `U+1CED`), and `1` `General_Category` change (`U+0295`, `Ll` → `Lo`); `4,803` new code points are added (`1` with a decomposition: `U+A7F1`; `54` with case mappings).
3. **Runtime dependency split:** `2` normalization/folding families (`ICUNormalizer2*`, `ICUFolding*`) and Tier 1 `ICUTokenizer` (`ScriptIterator`, `CompositeBreakIterator`, UAX #29 word breaking, `MyanmarSyllable`) require no collation, transliteration, or word-dictionary payloads once `aughtone-normalize` publishes `NfkcCasefoldU17`, `UnicodeScript`, and `composeWith`.

### Open / Unverified

1. **Unicode-16 compatibility view interaction with `composeWith`:** Unverified whether any of the `4,803` Unicode 17.0 code points carry a non-zero combining class or participate in canonical compositions inside `UnicodeProperties.composeWith`, and whether `Utr30Folding` needs an explicit 16-view bypass when compiled against Lucene's pre-`fe5a12300c6` UTR #30 files.
2. **ICU dictionary byte sizes and engine complexity:** Exact compressed table sizes and break-engine effort for ICU's CJK, Thai, Lao, Khmer, and Burmese dictionaries in KMP targets (especially JS/Wasm bundle impact) have not yet been measured.
3. **Collation key & transliteration usage vs ADR scope:** Whether full CLDR `RawCollationKey` binary compatibility or full `RuleBasedTransliterator` rules are needed by callers or should be deferred/scoped via an ADR (`ADR-0007` style).

## Recommendation

Wait for the next `io.github.aughtone.normalize:unicode` release (`NfkcCasefoldU17`, `UnicodeScript`, `composeWith`), then decide the open architectural questions in an ADR before creating `:kucene-analysis-icu` (GitHub #25):

1. **Run a small spike on the Unicode-16 compatibility view** (age-17.0 mask + `16` `Script_Extensions` overrides + `U+0295` category override + pre-`fe5a12300c6` UTR #30 files) against Lucene 10.6.0 (`icu4j 77.1`) across all Unicode code points to verify zero hidden differences in `composeWith`, `nfkc_cf`, `utr30`, and `ScriptIterator`; decide between the Unicode-16 view (Option 1) vs Unicode 17 parity allowlist (Option 2).
2. **Stage `:kucene-analysis-icu` in clear phases recorded in the ADR:**
   - **Phase 1 (normalization, folding, script tokenization):** `ICUNormalizer2Filter`/`CharFilter` (+ factories), `ICUFoldingFilter` (+ factory, bundling the five Lucene UTR #30 source files, generator/conformance tests, and `NOTICE` attribution), and `ICUTokenizer` Tier 1 (`ScriptIterator`, `ScriptAttribute`, `CompositeBreakIterator`, `Default` UAX #29 rules, `MyanmarSyllable`).
   - **Phase 2 / ADR decisions:** Explicitly settle dictionary-based word breaking (Thai/Lao/Khmer/Myanmar/CJK footprint and optional packaging), `ICUCollation*` (pluggable `CollationKeyGenerator` / DUCET vs CLDR deferral), `ICUTransform*` (core search transliterators vs full CLDR rules), dynamic `.rbbi` `rulefiles`, and `UnicodeSet` filter syntax coverage.

# ICU transliteration for ICUTransformFilter

RAD-0007 · 2026-12-16 · Status: decided
Measured against: Apache Lucene 10.6.0, ICU4J 77.1 (CLDR 47, Unicode 16.0.0)

## Question

How should Kucene port Apache Lucene 10.6.0's `ICUTransformFilter` and `ICUTransformFilterFactory` in pure Kotlin Multiplatform (`commonMain`), specifically: which ICU built-in, compound, and custom rule-based transliterator IDs should be supported, how big are ICU4J 77.1's transliteration data tables, what runtime engine scope is required for exact ICU4J 77.1 parity, and whether the rule corpus should live in `kucene-analysis-icu` or an optional artifact like `kucene-analysis-icu-dictionaries`?

## Trail

### 1. What Lucene 10.6.0 uses

Lucene's transliteration API consists of two classes:

- **`ICUTransformFilter`:** Wraps `CharTermAttribute` in an ICU `Replaceable` adapter and invokes `transform.filteredTransliterate(...)` on each token. If `transform.getFilter() == null` and `transform` is a `RuleBasedTransliterator`, it calls `transform.getSourceSet()` and sets that `UnicodeSet` as a pre-filter so non-matching characters bypass rule evaluation.
- **`ICUTransformFilterFactory` (SPI name `"icuTransform"`):** Accepts mandatory `id` (any compound or single ICU transliterator ID) and optional `direction` (`"forward"` or `"reverse"`, default `"forward"`), instantiating via `Transliterator.getInstance(id, dir)`.

Lucene's own test suites (`TestICUTransformFilter` and `TestICUTransformFilterFactory`) exercise:

- Named rule-based and alias IDs: `Traditional-Simplified`, `Katakana-Hiragana`, `Fullwidth-Halfwidth`, `Han-Latin`, `Cyrillic-Latin` (both forward and reverse `Latin-Cyrillic`).
- Algorithmic / compound IDs: `Any-Latin`, `NFD; [:Nonspacing Mark:] Remove`, `Traditional-Simplified; CaseFold`, `Null`.
- Custom rule compilation via `Transliterator.createFromRules(id, rules, direction)`, including sequential rule cascading (`a > b; b > c;`), left context (`c { a > b;`), supplementary code point escapes (`\U00020087 > x;`), and `getSourceSet()` filter extraction.

### 2. ICU4J 77.1 engine inventory

ICU4J's transliteration subsystem spans `73` `Translit*.class` files totaling `202,399 B` of bytecode (`21` top-level transliterator/parser/registry classes plus `Replaceable`, `UnicodeMatcher`, `UnicodeReplacer`, `StringMatcher`, `Quantifier`, `StringReplacer`, and `FunctionReplacer`):

- **Core dispatch & parsing:** `Transliterator`, `TransliteratorIDParser`, `TransliteratorRegistry`, `CompoundTransliterator`.
- **Rule compiler & execution:** `RuleBasedTransliterator`, `TransliterationRuleSet`, `TransliterationRule`, `TransliteratorParser`, `StringMatcher`, `Quantifier`, `StringReplacer`, `FunctionReplacer`.
- **Algorithmic / special built-ins:** `AnyTransliterator` (script-run segmentation + per-script `<Source>-<Target>` fallback), `NullTransliterator` (`Any-Null`), `RemoveTransliterator` (`Any-Remove`), `NormalizationTransliterator` (`NFC`/`NFD`/`NFKC`/`NFKD`/`FCD`/`FCC`), `LowercaseTransliterator`, `UppercaseTransliterator`, `TitlecaseTransliterator`, `CaseFoldTransliterator`, `EscapeTransliterator`/`UnescapeTransliterator` (`Any-Hex*`/`Hex-Any*`), `BreakTransliterator` (`Any-BreakInternal`), and `UnicodeNameTransliterator`/`NameUnicodeTransliterator` (`Any-Name`/`Name-Any`).

### 3. ICU4J 77.1 data and rule inventory

Inspecting `icu4j-77.1.jar` shows `816` public IDs from `Transliterator.getAvailableIDs()`: `228` algorithmic / `Any-*` / `Hex-*` / `Name` IDs plus entries resolved through `icudata/translit/root.res` (`1,097,856 B` raw, `335,818 B` zip-compressed; `en.res` at `320 B` and `el.res` at `160 B` hold display names only and no transform rules).

Inside `root.res`, `RuleBasedTransliteratorIDs` contains `1,007` entries:

- `588` aliases (e.g., `Traditional-Simplified -> Hant-Hans`, `Han-Latin -> Hani-Latn`, `Katakana-Hiragana -> Kana-Hira`, `Cyrillic-Latin -> Cyrl-Latn`).
- `387` public rule resources and `32` internal helper rules, backed by `372` distinct rule strings totaling `527,011` UTF-16 characters.

Measured serialized sizes of the complete rule table:

- All `372` unique rule strings: `954,997 B` UTF-8 (`322,189 B` raw deflate).
- Complete `1,007`-entry ID and alias index: `27,894 B` UTF-8 (`5,961 B` raw deflate).
- Combined ID index + rule corpus: `982,891 B` UTF-8 (`328,467 B` raw deflate).

The largest individual rule files account for most of the byte volume:

- `am_Ethi-am_Ethi/Geminate`: `95,660` chars
- `Hani-Latn`: `72,690` chars (`165,829 B` UTF-8, `119,431 B` raw deflate alone)
- `Bopo-Latn` / `Latn-Bopo`: `31,605` chars
- `ru-zh`: `22,729` chars
- `Hans-Hant` / `Hant-Hans`: `19,673` chars
- `Latin-ASCII`: `7,215` chars
- `Fullwidth-Halfwidth`: `1,141` chars

A `34`-rule core search subset excluding `Hani-Latn` (`Hant-Hans`, `Kana-Hira`, `Fullwidth-Halfwidth`, `Latin-ASCII`, `Cyrl-Latn`, `Grek-Latn`, `Arab-Latn`, `Hebr-Latn`, Indic/InterIndic, Hangul/Jamo, `Thai-Latn`) measures `103,739 B` UTF-8 (`45,128 B` raw deflate).

### 4. Rule engine features and overlap with `UnicodeSet` property expressions

Scanning all `372` distinct ICU rule strings shows which engine features are exercised:

- Compound `::` sub-transforms and global `:: [...] ;` filters (`337` rule sets)
- Left/right matching context `{` and `}` (`119` rule sets)
- Quantifiers `*`, `+`, `?` (`69` rule sets)
- Cursor positioning `|` (`45` rule sets)
- Segment captures and backreferences `$1`.. (`41` rule sets)
- Function calls `&function(...)` (`6` rule sets: `&lower(`, `&Any-Lower(`, `&Any-Upper(`, `&Any-Title(`, `&NumericPinyin-Pinyin(`, `&Pinyin-NumericPinyin(`)
- Word boundary insertion `Any-BreakInternal` (`1` rule set: `Thai-Latn`, which can reuse Kucene's `DefaultWordBreakIterator` and Thai dictionary break engine)

Crucially, the rule corpus uses `70` distinct `UnicodeSet` property expressions across `Script`/`sc`, `General_Category`, `Canonical_Combining_Class` (`ccc`), `Word_Break`, `Block=Arabic` / `Block=Thaana`, and `7` binary properties (`Cased`, `Case_Ignorable`, `Lower`/`Lowercase`, `Upper`/`Uppercase`, `Soft_Dotted`, `Ideographic`, `Logical_Order_Exception`). Compound filter expressions such as `NFD; [:Nonspacing Mark:] Remove` rely on the same `UnicodeSet` property support.

Root Unicode 16 case tables required for `Lower`, `Upper`, `Title`, and `CaseFold` built-ins are small: `1,460`, `1,552`, `1,478`, and `1,557` non-identity code points respectively (plus `SpecialCasing` context rules). Only `Any-Name` and `Name-Any` (and `[:Name=...:]` sets) require Unicode's full character name database (~1.5+ MB raw), which fits cleanly as a compressed table inside the optional `kucene-analysis-icu-translit` pack rather than bloating `kucene-analysis-icu`.

### 5. Packaging options evaluated

1. **Option A — Bundle the full rule corpus directly in `kucene-analysis-icu`:** Simplest consumer experience with zero extra dependency; adds `~328 KB` deflated (~440 KB encoded) plus Unicode names if included to `kucene-analysis-icu` including JS/Wasm targets even for callers who only use `ICUNormalizer2Filter`, `ICUFoldingFilter`, or `ICUTokenizer`.
2. **Option B — Engine + algorithmic built-ins in `kucene-analysis-icu`, full ICU 77.1 rule corpus and names in an optional `kucene-analysis-icu-translit` artifact:** Mirrors the `kucene-analysis-icu-dictionaries` split (`ICUTransliterationRules.install()`). `kucene-analysis-icu` ships the `Transliterator` engine, `Transliterator.createFromRules(...)`, compound `::` parsing, algorithmic built-ins (`Null`, `Remove`, `NFC`/`NFD`/`NFKC`/`NFKD`/`FCD`/`FCC`, `Lower`/`Upper`/`Title`/`CaseFold`, `Hex/*`, `Any-BreakInternal`, `Any-*`), `ICUTransformFilter`, and `ICUTransformFilterFactory`. Rule-based built-in IDs (`Traditional-Simplified`, `Latin-ASCII`, `Han-Latin`, `Any-Latin`, etc.) and compressed UCD 16 Unicode names data (for `Any-Name` / `Name-Any` and `[:Name=...:]`) live in the optional `kucene-analysis-icu-translit` pack and throw a clear `UnsupportedOperationException` naming the ID/feature and artifact when absent.
3. **Option C — Split a small search subset into `kucene-analysis-icu` and full rules into `kucene-analysis-icu-translit`:** Putting `34` rules (`~45 KB` deflated) without `Hani-Latn` (`~119 KB` deflated) into core leaves `Han-Latin` and `Any-Latin` (both exercised in Lucene's basic tests) incomplete unless the optional artifact is present anyway, creating confusing partial-built-in behavior.

## Findings

### Measured

1. **Full ICU 77.1 rule data size:** All `1,007` ID/alias entries and `372` unique rule strings total `982,891 B` UTF-8 and `328,467 B` raw deflate (`Hani-Latn` alone is `119,431 B` deflated; all other rules + index combined are `~209 KB` deflated). Locale bundles `en.res` and `el.res` contain no rules.
2. **Complete feature set of ICU 77.1 rules:** Supporting compound `::` rules, forward/reverse rule compilation (`TransliteratorParser` + `RuleBasedTransliterator`), context `{`/`}`, quantifiers, cursor `|`, backreferences, `&function(...)`, `UnicodeSet` properties (`70` distinct expressions across all rule files), algorithmic normalization/casing/hex/remove/null/any transliterators, and `BreakInternal` covers all `372` built-in rule files (`814` of `816` available IDs directly, and all `816` once compressed UCD 16 names data for `Any-Name`/`Name-Any` is included).
3. **Shared dependency on `UnicodeSet` property expressions (measured):** Both Lucene filter/transliterator expressions (`NFD; [:Nonspacing Mark:] Remove`) and ICU's built-in rule strings share `UnicodeSet` property support (`[:...:]` / `\p{...}` / `\P{...}`).
4. **Compressed Unicode 16 names table footprint (measured):** Explicit non-algorithmic UCD 16.0.0 character names (`34,137` entries across `154,998` named code points alongside algorithmic ranges) serialize to `940,684 B` raw (`UnicodeNamesData.kt`) and compress with raw DEFLATE (`164,508 B` compressed), verified against ICU4J 77.1 across all `1,114,112` code points.
5. **Case mapping parity (measured):** Unicode 16 root `Lower`, `Upper`, `Title`, and `CaseFold` mappings plus `Final_Sigma` and `Titlecase` rules verify with `0` diffs against ICU4J 77.1 across all `1,114,112` code points.

### Open / Unverified

- **Locale-tailored casing outside rule files:** Non-rule locale casing variants remain outside the root algorithmic `Lower`/`Upper`/`Title` built-ins (Greek uppercasing accent stripping is provided by the `el-Upper` rule entry in `kucene-analysis-icu-translit`).

## Recommendation

1. **Implement the full ICU 77.1 transliteration engine rather than a narrow hardcoded transform subset**, covering custom rules (`Transliterator.createFromRules`), compound IDs (`;`, global filters), forward and reverse lookup, `UnicodeSet` source-set filtering, and all algorithmic built-ins (`Null`, `Remove`, normalization, casing, `Hex`, `BreakInternal`, `Any-*`), plus `Any-Name` / `Name-Any` backed by compressed UCD 16 names data (throwing a clear `UnsupportedOperationException` until the optional pack/names table is available, never permanently refused).
2. **Use Option B (`kucene-analysis-icu-translit` with `ICUTransliterationRules.install()`),** keeping `kucene-analysis-icu` small alongside `kucene-analysis-icu-dictionaries` while delivering complete built-in ICU 77.1 parity when the optional artifact is installed.
3. **Land `UnicodeSet` property expressions first**, resolving UCD 16.0 properties directly in `UnicodeSet` so both filter factories (`NFD; [:Nonspacing Mark:] Remove`) and all `372` rule sets share one verified `UnicodeSet` implementation tested against `ICU4J 77.1` and Lucene `10.6.0`.

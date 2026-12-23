# ICU analysis on Kucene's own Unicode 16 data

ADR-0013 · 2026-12-16 · Status: accepted
Keywords: ICU, Normalizer2, nfkc_cf, utr30, ICUFoldingFilter, ICUNormalizer2CharFilter, ICUTokenizer, Unicode 16, gennorm2, UnicodeSet

## Context

Lucene 10.6's `lucene-analysis-icu` delegates normalization, search folding and segmentation to ICU4J 77.1, which implements Unicode 16.0.0. Kucene cannot use ICU4J outside the JVM. The Unicode library Kucene otherwise relies on, aughtone-normalize, implements Unicode 17.0.0, and its output differs from ICU 77 for the 4,803 characters Unicode 17 added and for a few properties of older ones (RAD-0005). Matching Lucene exactly therefore needs Unicode 16 data, not 17 masked down to 16.

ICU builds its normalizers with `gennorm2` from plain-text sources: `nfc.txt`, `nfkc.txt`, `nfkc_cf.txt` and `nfkc_scf.txt` for its built-in instances, and, for `ICUFoldingFilter`, Lucene's own `utr30` directory (five folding files plus Lucene's `nfc.txt`, in which decompositions containing a diacritic are one-way, and the ICU files). These sources are published, Unicode-licensed, and exactly what ICU 77 and Lucene 10.6 compile.

## Decision

**`kucene-analysis-icu` generates its own Unicode 16.0.0 tables from the same source files ICU 77 and Lucene 10.6 compile, and checks every generated property against ICU4J 77.1.**

- The normalization generator reads the source files in `gennorm2`'s order, later files winning, and emits full decompositions, canonical compositions and combining classes for `nfc`, `nfkc`, `nfkc_cf`, `nfkc_scf` and `utr30`. The quick-check and boundary properties that `gennorm2` derives without spelling them out (which decide `spanQuickCheckYes`, `hasBoundaryBefore` and `hasBoundaryAfter`, and so where `ICUNormalizer2CharFilter` cuts its input and records offsets) are read from ICU4J 77.1's own data at generation time. The generator runs as a JVM test that fails when the committed tables are stale.
- Script, Script_Extensions and the segmentation properties come from the UCD 16.0.0 files, checked against ICU4J 77.1 for every code point.
- Parity is tested for every code point and on random text: normalized output, quick checks and boundaries of every data set and mode, filter and char-filter output and every corrected offset, script runs and tokens.
- `UnicodeSet` patterns support ICU's syntax, property expressions included, with the property data generated from UCD 16.0.0 and checked against ICU4J 77.1.
- Dictionary-based word breaking (Thai, Lao, Khmer, Burmese and, by default, Chinese and Japanese) is ported with ICU's break engines and byte and UTF-16 tries. ICU 77's dictionaries, about 3 MB, ship in a separate optional artifact, `kucene-analysis-icu-dictionaries`, registered at startup; without it the tokenizer refuses text that needs a dictionary instead of segmenting it differently.
- aughtone-normalize is not a dependency of this module while Lucene is on Unicode 16, even though it exposes its tables and the primitives this module would need (`composeWith`, `NfkcCasefoldU17`, `UnicodeScript`): those tables are Unicode 17. When Lucene moves to an ICU on the same Unicode release as aughtone-normalize, this decision is revisited and the generated tables give way to it.

## Consequences

- Kucene's ICU filters produce Lucene 10.6's tokens and offsets on every target, including for text with characters Unicode 17 added, which pass through unchanged as in Lucene 10.6.
- The module carries about 650 KB of generated tables as Kotlin source, and the dictionaries artifact about 4 MB of encoded dictionary data.
- Upgrading Lucene's ICU means refreshing the checked-in source files and regenerating; the parity tests show the difference.
- Collation and transliteration are not covered by this decision and are not ported yet.

## Alternatives rejected

- **aughtone-normalize's Unicode 17 data with a Unicode 16 mask:** composition, quick-check and boundary behaviour would still come from Unicode 17 tables, and every difference would need its own override; generating from the Unicode 16 sources needs none.
- **Accepting Unicode 17 output:** a different token for every newly assigned character, against the project's parity goal.
- **Hand-deriving the quick-check properties from the source files:** `gennorm2`'s classification is intricate and undocumented; reading it from ICU4J at generation time is exact by construction and still leaves no ICU dependency at runtime.

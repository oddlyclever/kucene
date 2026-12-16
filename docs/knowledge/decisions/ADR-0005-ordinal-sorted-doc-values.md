# Ordinal-based sorted doc values

ADR-0005 · 2026-12-15 · Status: accepted
Keywords: SortedDocValues, SortedSetDocValues, ordValue, nextOrd, lookupOrd, getValueCount, lookupTerm, termsEnum, OrdinalMap, doc values, faceting, grouping, sorting

## Context

Lucene's `SortedDocValues` and `SortedSetDocValues` work in ordinals. Each segment has a sorted dictionary of the distinct values. A document holds ordinals into it (`ordValue`, or `nextOrd` with `docValueCount`), and `lookupOrd`, `lookupTerm`, `getValueCount` and `termsEnum` read the dictionary. Faceting, grouping, joins, collapsing, string sorting and most custom collectors written against Lucene count and compare ordinals, not strings.

Kucene's versions hand back strings: `stringValue()`, and `stringValues()` for sets. Code that uses ordinals can't be ported as it stands, and results that depend on ordinal order can drift. The project's goal is identical behaviour to Lucene 10.6.

## Decision

**Both doc-values types expose Lucene's ordinal API, and the string accessors become conveniences built on it.**

- **`SortedDocValues`** gains `ordValue()`, `lookupOrd(ord)` (the value's UTF-8 bytes), `getValueCount()`, `lookupTerm(key)` (the ordinal, or `-insertionPoint - 1` when absent, as in Lucene) and `termsEnum()`. `stringValue()` keeps working, as `lookupOrd(ordValue())` decoded.
- **`SortedSetDocValues`** gains `docValueCount()`, `nextOrd()`, `lookupOrd`, `getValueCount`, `lookupTerm` and `termsEnum()`. `stringValues()` keeps working, decoded from the document's ordinals.
- **Ordinals follow Lucene's rule:** they are ranks in the segment's dictionary of distinct values, in unsigned UTF-8 byte order, starting at 0. The Lucene-format readers take them from the file. Readers built in memory compute them from their values, which gives the same numbers, since a Lucene segment's dictionary holds exactly the values its documents use.
- **Wrappers** (filter, multi-reader, sorting and empty doc values) delegate ordinals or remap them. A multi-segment view maps segment ordinals to global ordinals through `OrdinalMap`, as Lucene's `MultiDocValues` does.

## Consequences

- Lucene code that counts, sorts or groups by ordinal ports directly.
- Every `SortedDocValues` and `SortedSetDocValues` implementation must supply ordinals. Most build on one shared implementation over arrays of documents and values.
- The string accessors stay, so existing Kucene callers keep working while internals move onto ordinals where Lucene uses them.

## Alternatives rejected

- **Keeping strings only:** this blocks drop-in ports of ordinal-based code, which goes against the compatibility goal.
- **A separate ordinal interface next to the string one:** two ways to read the same values, and Lucene code would still not compile against Kucene's types.

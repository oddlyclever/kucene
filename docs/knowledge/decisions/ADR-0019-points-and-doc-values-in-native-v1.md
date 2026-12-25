# Store points and doc values in the native v1 format, in Lucene's encoding

ADR-0019 · 2026-12-25 · Status: accepted
Keywords: native format, kseg, KuceneNative1, points, BKD, doc values, sort, range query, Lucene90PointsFormat, Lucene90DocValuesFormat, format version, compatibility, unsupported field

## Context

The native v1 format had sections for field infos, stored fields, norms, terms, postings and vectors, and none for points or doc values. `NativeIndexWriter` accepted numeric, location and doc-values fields and left them out without an error, so a range query on them matched nothing and a sort did not order the results.

No release with the native format has been published to a package repository. A format change costs little now, and every change after the first published release has to keep reading the files that release wrote.

ADR-0002 already sets the rule for encodings: the native format uses Lucene's unless its own is truly simpler, more efficient or a better fit for Kotlin Multiplatform.

## Decision

- **Sections.** A `.kseg` segment stores points as Lucene's `Lucene90PointsFormat` (`.kdm`, `.kdi`, `.kdd`) and doc values as `Lucene90DocValuesFormat` (`.dvm`, `.dvd`, `.dvs`, `.dvp`), each file as one section. They come from the same code the Lucene modules use. A segment without such fields has none of these sections.
- **Declared in the field infos.** Each field's doc-values type and point dimensions are recorded in the segment's field infos. A reader looks for the sections only when a field declares them, and refuses a segment that declares them without having them.
- **The version stays 1.** Older v1 files declare no points or doc values, so a new reader reads them correctly as indexes without any.
- **Nothing is dropped.** The writer stores every field of a document or refuses the document. It refuses what one segment or a merge cannot hold: a second value for a single-valued doc-values field, a doc-values type, point shape or vector shape that differs from what the index already has for the field, and values over Lucene's limits. The codec refuses term vectors, which still have no section.

## Alternatives

- **Refuse the fields instead of storing them** is less work and also ends the silent loss, but leaves the native format unable to sort or filter by number.
- **A native encoding for doc values and points** would need its own reader, writer and tests, with no measurement that says Lucene's encoding does badly on any target.
- **A v2 format in its own module**, as ADR-0002 plans for format changes, protects files that users already have. There are none yet, and it would make the first published format one that is already superseded.

## Consequences

- Sorting, range, location and other doc-values queries work on native indexes as they do on Lucene ones.
- A build of Kucene from before this change opens a new segment without an error and does not see its points or doc values. This affects unpublished builds only. After the first published release, a change an older reader would misread needs a new format version.
- A segment's doc values are decoded into memory together, the first time any of them is used. Opening a segment for text search does not read them.

## References

- [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md): one module per format version, and Lucene's encoding by default
- [RAD-0001](../research/RAD-0001-native-storage-format.md): native storage format research

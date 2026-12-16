# Architecture Decision Records

One hard-to-reverse choice per record, with the forces behind it and the alternatives that lost. The decision is append-only: reversing it takes a new record that supersedes this one. Facts that turn out wrong are corrected in place under `## Corrections`. An investigation that has not landed on a decision belongs in Research instead.

| ID | Decision | Status |
|---|---|---|
| [ADR-0001](ADR-0001-split-storage-lucene-and-native.md) | Split index storage into a Lucene-format module and a Kucene-native module behind one interface | superseded by ADR-0002 |
| [ADR-0002](ADR-0002-read-write-lucene-one-module-per-major.md) | Read and write Lucene format, with one storage module per Lucene major version plus the native format | accepted |
| [ADR-0003](ADR-0003-browser-opfs-commit-durability.md) | Browser OPFS commit durability via dual-superblock container | accepted |
| [ADR-0004](ADR-0004-one-query-execution-model.md) | One query execution model for built-in and custom queries | accepted, implemented |
| [ADR-0005](ADR-0005-ordinal-sorted-doc-values.md) | Ordinal-based sorted doc values | accepted |
| [ADR-0006](ADR-0006-locale-dates-in-query-parsers.md) | Locale-aware date ranges in the query parsers | accepted |

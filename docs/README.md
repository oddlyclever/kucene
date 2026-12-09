# How This Documentation Works

Project knowledge lives in `docs/knowledge/`, one section per kind of record. Each section's `README.md` says what belongs there.

- `knowledge/decisions/`: Architecture Decision Records (`ADR-NNNN`). One hard-to-reverse choice each, with the alternatives that lost. A decision is never rewritten; a changed decision is a new ADR that supersedes the old one.
- `knowledge/research/`: R&D logs (`RAD-NNNN`). The trail behind a technical question: options compared, dead ends, findings and a recommendation. Undecided things live here, not in ADRs.

Records are numbered per type, zero-padded, with the number in the filename and on the metadata line under the title, never in the heading. There is no knowledge-base sync on this project yet, so `docs/knowledge/` is git-native.

Work in progress (tasks, bugs, status) is not documented here; it lives in GitHub issues. [modules.md](modules.md) describes what each module contains.

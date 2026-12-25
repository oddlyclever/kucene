# Project Development Guide

This document is the master instruction set for AI agents contributing to this repository.

# Working in this repository

## Treat this repository as public

The repository is private today and will be made public. Write everything as if it already were: once it opens, everything committed here is world-readable and permanent, and a public git history cannot be unpublished, only added to. Write for a stranger who found this repo, not for the maintainer.

**Never commit personal details.** Concretely, that means no real names in prose or code comments, no personal email addresses, no machine or hostnames, no absolute home paths, no employer, client or private project names, no names of private tools or internal services, no internal tracker keys or instance URLs, and nothing about the maintainer's business, billing, tax position or working habits. Verbatim quotes from a working conversation are the most common way all of this leaks at once; a design discussion is full of them.

The exceptions are deliberate and narrow: the copyright line in `LICENSE` and `NOTICE`, maintainer attribution in `README.md`, and the published Maven coordinates (`com.oddlyclever.kucene:kucene-*`) used in build files and as worked examples. Do not add to that list without being asked, and do not strip what is on it.

Authorship of the library is fine; identity beyond it is not. A GitHub handle is the right granularity: it is already public, and it is the name the project is known by.

**Document the pattern, not the person.** When a design came out of someone's specific situation (how they work, what tools they use, what their client expects), the reusable content is the *pattern*: this is a common way developers work, here is why the obvious design fails against it, here is how this one covers it. Written that way, the reasoning survives intact and nothing traces back to an individual. If a fact only makes sense as "the maintainer does X", it does not belong here.

This applies hardest to documents an agent generates from a conversation: RADs, ADRs, design notes, session summaries. Those are written while the conversation is still in context, which is exactly when quoting feels natural and is most dangerous. The same goes for naming the agents or tools that took part: record what each position argued, not who or what argued it.

**Examples use placeholders.** `acme`, `example.com`, `PROJ-123`, `owner/repo`. Never a real project, org or instance, even one that happens to be public; a real name in an example reads as a live reference and invites someone to go look.

**Check before you commit.** Grep your own additions for names, emails, hosts, home paths and project names before proposing them. If something is borderline, leave it out and say so: it is far cheaper to add a detail later than to remove one from a public history.

## Project conventions

- **Kotlin Multiplatform first.** Production code lives in `commonMain` and stays pure Kotlin: no JVM-only dependency in common code. Never wire source sets by hand with `dependsOn(...)`; use the default hierarchy template.
- **Lucene parity is tested, not assumed.** Behaviour that mirrors Apache Lucene is verified by differential tests in each module's `jvmTest` against the Lucene version pinned in `gradle/libs.versions.toml`. A parity claim in KDoc needs a test behind it.
- **Documentation comments are part of the change.** Update the KDoc of anything you modify, and anything that describes it, in the same change.
- **Decisions and research** live in `docs/knowledge/` (see `docs/README.md`): `decisions/` holds ADRs, `research/` holds RADs. A changed decision is a new ADR that supersedes the old one.
- **Commits** are one subject line, a blank line, then one short line per distinct change, with no tool or assistant attribution.

# Locale-aware date ranges in the query parsers

ADR-0006 · 2026-12-16 · Status: accepted
Keywords: QueryParser, StandardQueryParser, setLocale, setTimeZone, setDateResolution, DateFormat, CLDR, aughtone-types, aughtone-format, kotlinx-datetime

## Context

Lucene's classic and flexible standard parsers turn a range bound that reads as a date into a `DateTools` string, when a date resolution is set. They read the date with `DateFormat.getDateInstance(DateFormat.SHORT, locale)`, leniently, in the JVM's default time zone, and run an inclusive upper bound to the end of its day in the parser's time zone. `setLocale` and `setTimeZone` choose those, and both default to the platform's current settings.

Common Kotlin has no locale data, no date formats and no time-zone rules, so a pure common port could only hard-code one layout (US `M/d/yy`) and one zone. That is not Lucene's behaviour in any other locale.

## Decision

**`kucene-queryparser` depends on `io.github.aughtone:types` for `Locale`, on `io.github.aughtone:format-datetime` for each locale's CLDR short date layout, and on `kotlinx-datetime` for time zones.**

- `QueryParser` and `StandardQueryParser` take `locale` (an aughtone `Locale`, the current one by default) and `timeZone` (a `kotlinx.datetime.TimeZone`, the system zone by default), like Lucene's `setLocale` and `setTimeZone`. The flexible configuration gains `LOCALE` and `TIMEZONE` keys.
- The short date layout comes from formatting a sample date in the locale, which yields the order of month, day and year and the literals between them. Bounds are then read with `SimpleDateFormat`'s lenient rules: spaces before numbers skipped, trailing text ignored, months and days rolled over, and a two-digit year placed in the century starting 80 years before now.
- `locale` and `timeZone` are public API types, so `types` and `kotlinx-datetime` are `api` dependencies. `format-datetime` is an implementation detail.

## Consequences

- Date ranges match Lucene 10.6 in every locale the differential test covers, with the system and parser time zones varied independently.
- Two gaps remain, documented on the parser: a locale whose short form spells the month in words or writes non-ASCII digits reads no bound as a date; and dates before 1900 can differ, because Java's legacy calendar switches to Julian before 1582 and uses different offsets before a zone's first recorded transition.
- The JDK and the aughtone libraries may carry different CLDR versions, so a locale whose short pattern changed between them can differ until both agree.

## Alternatives rejected

- **US short dates in UTC only:** correct only under `Locale.US`, and silently wrong elsewhere.
- **A caller-supplied parsing function:** moves Lucene's behaviour onto every caller and still leaves the default wrong.
- **Bundling CLDR date patterns in Kucene:** duplicates data the aughtone libraries already maintain for every Kotlin target.

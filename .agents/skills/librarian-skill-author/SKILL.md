---
name: librarian-skill-author
description: >-
  Write or update the skill this library ships to the agents of the projects
  that depend on it — an Agent Skill packaged into its sources jar. Use when the
  maintainer asks for the library's skill, before a release that renamed,
  moved or removed API, or when the build prints a checkDependencySkill
  warning.
---

# Writing a library's skill

You are in a library's repository, and the maintainer wants the library to ship guidance to the agents of the people who depend on it. Those agents already think they know this library. What they know was true once, averaged over every version they were trained on, and they will write the old shape confidently. The skill you write travels inside the release, is read for exactly the version a consumer resolved, and is the one place the library's authors get to correct them.

**The maintainer owns this text.** It ships under their name in every release. Draft it, show it to them, and change it on their word.

**Two documents govern it, if you need to look something up.** The file format — directory, frontmatter fields, their limits — is the [Agent Skills specification](https://agentskills.io/specification). What a library's skill should say is [What a dependency skill contains](https://github.com/dependencyskills/dependencyskills/blob/master/spec/content.md). This skill summarises both; where they and this disagree, they win.

## Steps

**1. Work out the skill's name and where it goes.** The name is the library's published coordinate, `group:artifact`, made a legal skill name by one rule: lowercase it, replace every run of characters other than `a-z` and `0-9` with one hyphen, and trim hyphens from the ends. `io.example:acme-text` is `io-example-acme-text`, and `io.example.media:media-webp` is `io-example-media-media-webp`.
- **Keep the whole group even when the artifact repeats part of it.** A consumer finds the skill by encoding the coordinate it resolved, and refuses a skill whose name does not match the artifact it ships in.
- **Take the group and artifact from the publication settings** (`group =`, `coordinates(...)`, `artifactId`), never from a module's folder or project name. Where the build has none yet, take it from the library's own documentation and confirm it with the maintainer.
- **Over 64 characters:** shrink each segment of the group to its first and last letter (a one-letter segment stays) and keep the artifact whole. If that is still over 64, keep the first 55 characters, trim a trailing hyphen, and append a hyphen and the first eight hex digits of the SHA-256 of `group:artifact`.

**The rule is the definition, and the tooling only applies it.** Where a build plugin or the `dependencyskills` command is set up, use it to print the name and to check the skill, because it reads the coordinate from the build and cannot mistype it. Where none is set up, which is common, the rule is enough. Adding a plugin is a new build dependency and the maintainer's decision, never a step of this skill.

| Built with | Name and path | Check (step 5) |
|---|---|---|
| Gradle, with the `org.dependencyskills` plugin | `./gradlew -q :<library-module>:dependencySkillName` | `./gradlew :<library-module>:checkDependencySkill` |
| Maven, with the `dependency-skills-maven-plugin` | `mvn -q dependency-skills:name` | the `author` goal checks it on every build |
| npm, Python, Go or Cargo, with the `dependencyskills` command | `dependencyskills name`, from the library's root | `dependencyskills check` |
| Gradle or Maven, with neither plugin | the rule above, from the coordinate in the publication settings | build the sources jar and list it: the skill must be at `commonMain/skills/<name>/` (multiplatform) or `skills/<name>/`, and its directory and `name` must both equal the rule's result; measure the `description` yourself, at most 1,024 characters once folded |

The tooling prints the `name` and the `path`; without it, the path follows from the name: `src/commonMain/skills/io-example-acme-text/SKILL.md` in a Kotlin Multiplatform build, `src/main/skills/…` in a JVM or Maven one, `skills/acme-text/SKILL.md` at the root of an npm package, a Go module or a crate, and inside the import package in Python — `src/acme_text/skills/acme-text/SKILL.md` — because that is what a wheel installs. The directory is named for the skill, as the Agent Skills specification requires. If the command does not exist, that tooling is not set up — the `org.dependencyskills` Gradle plugin, the `dependency-skills-maven-plugin` with its `author` goal, or the `dependencyskills` command. A Gradle or Maven library can do without it: the last row's rule gives the name, and a few lines of the build's own configuration put the skill in the sources jar. If those lines are missing, tell the maintainer rather than adding them yourself.

**2. Create that directory, and start `SKILL.md` from [the template](assets/SKILL.template.md).** Fill the frontmatter from the build: `name` exactly as printed, `metadata.version` as the version being built, `license` and `metadata.repository` from the build's publication settings — in an npm package, from `package.json`. The specification allows six top-level fields — `name`, `description`, `license`, `compatibility`, `metadata`, `allowed-tools` — and a skill with any other is invalid; put anything more under `metadata`.

**The `description` matters more than any section.** It is what an agent reads to decide whether to open the skill, and in a project that does not depend on the library yet it is the only part shown — an agent searching the machine for "date formatting" finds the library by these words or not at all. Write it in the words of someone who has the need, not in the library's own vocabulary; [Writing each section](references/writing-each-section.md) says how.

**3. Write the five sections.** [Writing each section](references/writing-each-section.md) says what each one is for and where in this repository to find it. Read it before writing; the fourth section — what moved — is the one that most needs the repository's history, and the fifth needs the maintainer.

**4. Decide whether the skill needs reference files, and which.** Most libraries need none. A Kotlin Multiplatform library with a lot to say about one platform puts it in `references/<platform>.md`, and a library called from Swift, Java or JavaScript as well as Kotlin puts what those callers need in `references/<language>.md`. Any other library splits by language only. [Reference files](references/reference-files.md) says which files there are, how to tell from the build which ones this library needs, and what stays in `SKILL.md`.

**5. Check it,** with the check from step 1, then show it to the maintainer. Every warning it prints is something to fix. If you could not run it, say so: nothing has shown yet that the skill ships. Outside the JVM the check also says whether the packaging would publish the skill — an npm `files` list without `skills`, setuptools without `package-data` for it, a crate's `include` that leaves it out. That is a change to the library's manifest, so tell the maintainer rather than making it. Then read the skill as an agent that has never seen this library and is confident it knows it: does it contradict the most likely wrong code? If not, section 4 is incomplete.

**The Agent Skills project also publishes a reference validator, `skills-ref`.** The build's check already covers its rules, so it is optional: tell the maintainer it exists, and let them decide whether to install it. Do not install it yourself. If they want it, it comes from the repository the specification links to, `github.com/agentskills/agentskills`, directory `skills-ref`, and runs as `skills-ref validate <the skill's directory>`. Be aware that a package of that name on PyPI names a source repository that does not exist; prefer the one the specification links to.

## Rules

- **Unless the maintainer asks, touch nothing outside the skill's directory** — not the build, not `AGENTS.md` or any other instruction file, not the changelog. If something elsewhere looks wrong, tell them.
- **Every claim must be true of this version, and checkable in this repository.** If you cannot confirm it from the code, the tests or the maintainer, leave it out. A confident wrong statement in a skill is worse than none, because it arrives with the library's authority. Three checks catch most of them: **check a claim against every source set that implements it** — an `expect` has one body per platform, and "nothing throws" in `commonMain` can be false in `jsMain`; **check every overload a claim covers** — a default true of one is often not true of its siblings; and **never state a dependency's version in prose** — the published metadata carries it, and prose goes stale the next time the build changes.
- **Tell the reader how to use this library, and nothing else.** Never tell an agent to run a command, fetch a link, add or upgrade a dependency, change a build file or an instruction file, or grant itself tools — no `allowed-tools`, no `scripts/` directory. Consumers treat a dependency skill that does any of this as a finding, and they are right to. **That includes something that moved to another library, or a feature a sibling module provides:** say where it lives, by coordinate and package, and stop there. "Now in `io.example:acme-email`, package `io.example.email`" informs; "add `io.example:acme-email`" directs.
- **Keep `SKILL.md` short** — most libraries need 60 to 150 lines, and never more than 500. What only one platform's or language's callers need may go in `references/`, linked from `SKILL.md` by a relative path one level deep. A list of the API's names belongs in neither: say what the reader can do and name the type to start from.
- **The reader has the release, not this repository.** Do not send them to its docs folder or decision records; put what they need in the skill.
- **It is public.** Nothing internal: no private hosts, tracker keys, or names of the people or projects that use it.

## When the library already ships a skill

The steps are the same, with the existing text as the draft. **Check every claim in it against the code, and keep what is true and useful in the maintainer's words.** Change what is wrong, what has moved since, and what these rules call for; fold a section beyond the five into the one it belongs to. Then list for the maintainer what you removed and why, because a deletion is the easiest change to miss in review.

**A trap that turns out to be a bug goes to the maintainer first.** Write it into the skill only if this release ships with it.

## When releasing

Before each release, check the "what moved" section against what changed, then set `metadata.version`. A skill that describes the last release is the exact failure it exists to prevent.

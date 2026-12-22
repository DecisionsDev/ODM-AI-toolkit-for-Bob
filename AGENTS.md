# AGENTS.md

This file provides guidance to agents when working with code in this repository.

## ODM work: use the skill

For anything about IBM ODM (XOM, BOM, vocabulary, BAL rules, decision tables, ruleflows, build, deployment), use the **odm-builder** skill in [`skills/odm-builder/`](skills/odm-builder/SKILL.md). It is the single source of truth for ODM conventions and build gotchas, and its `odm` CLI (`skills/odm-builder/scripts/odm.jar`) scaffolds, checks, compiles and exports projects. Don't restate or override its rules here.

If your agent doesn't load skills automatically, read `skills/odm-builder/SKILL.md` before you change an ODM project.

## Repository layout

- `sample_projects/<Domain>/<Project Name>/`: rule projects, each next to its XOM project `<domain>-xom/`
- `skills/odm-builder/`: the skill (instructions, references, `odm` CLI)
- `buildcommand/rules-compiler/`: the IBM rules compiler, installed with `odm compiler` (licensed: never commit it)
- `buildcommand/decision-runner/`: the Decision Runner runtime `odm run-tests` uses to run tests as Decision Center does, installed with `odm decision-runner` (licensed: never commit it)
- `buildcommand/licenses/`: the IBM license terms copied from the ODM image by those two commands. Both install nothing until the user accepts the terms (`--accept-license`); an agent never accepts them for the user
- `tools/odm-report-generator.py`: Markdown report of a rule project

---

## Commands

- **Compile XOM** (MUST use `--release 21`):
  `cd sample_projects/<Project_Dir>/<domain>-xom && javac --release 21 -cp "lib/*" -d bin src/<pkg>/*.java`
- **Package XOM JAR**:
  `cd sample_projects/<Project_Dir>/<domain>-xom && jar cf <domain>-xom.jar -C bin .`
- **Build / Validate Decision Service (single project)**:
  ```bash
  cd sample_projects/<Project_Dir>
  java -jar ../../buildcommand/rules-compiler/rules-compiler.jar -config <ProjectName>.properties
  ```
  - Build properties file: `sample_projects/<Project_Dir>/<ProjectName>.properties` (paths inside are relative to that dir)
  - **CRITICAL — `dep` key must equal the `.dep` `<name>` value**, not the ruleApp name. Wrong `dep` value → `"The deployment configuration named 'X' was not found"`.
- **Single Test / JSON Execution (POJO test)**:
  `cd sample_projects/<Project_Dir>/<domain>-xom && java -cp "bin:lib/*" com.<pkg>.JsonExample`
- **Generate Rule Project Markdown Report**:
  `python3 tools/odm-report-generator.py "sample_projects/<Project_Dir>/<Rule Project Name>" [output.md]`
  - See `tools/README-ODM-REPORT-GENERATOR.md` for full usage, quality scoring, and CI/CD integration.

---

## Critical Conventions & Gotchas

- **Java Version**: JDK 21 is mandatory (`--release 21` flag required when compiling XOM). Never use JDK 8, 11, or 26+. See the JDK compatibility table in [AI_Context.md](AI_Context.md).
- **XOM Serialization**: Do not implement `java.io.Serializable`. Use Jackson POJOs:
  - Add `@JsonInclude(JsonInclude.Include.NON_NULL)` at class level.
  - Add `@JsonIgnore` to all computed getter methods without matching setters (`isX()`, `hasX()`) to prevent JSON round-trip deserialization failure.
  - Initialise all nested objects in the default constructor — **never instantiate objects inside BAL rules**.
- **BOM Format**: Plain text BRL syntax only (never XML). Must start with property headers (`property loadGetterSetterAsProperties "true"`).
- **BOM/XOM three-pattern rule** (see [AI_Context.md §4.2](AI_Context.md) for full detail):
  - **Pattern 1** — standard getter+setter: omit from BOM (auto-mapped).
  - **Pattern 2** — `isX()` getter, no setter: declare `public readonly boolean x property "factory.ignore" "true";`.
  - **Pattern 3** — `hasX()` / `requiresX()` / `canX()` getter, no setter: declare as method call `public boolean hasX();` (parentheses required). Vocabulary phrase must also include `()`. Declaring as a property causes `GBREX0021E Cannot find attribute 'hasX' in execution class`.
- **Boolean BOM Mapping**: Boolean getter `isPregnant()` + `setPregnant()` maps to BOM `public boolean pregnant;` (strip `is` prefix; do NOT declare `isPregnant`).
- **Vocabulary Locales**: Files must match `{project-name}_{LOCALE}.voc` (default `en_US`).
- **Vocabulary unsafe tokens** — never use inside `{…}` phrase labels: `score`, `risk`, `elapsed`, `km`, `distance`, `travel`, `speed`, `increase`, `decrease`, `by`, `points`, `to`, `from`, `at`, `with`. All tokens inside `{…}` must be **all-lowercase** (case mismatch → `"The word 'XYZ' is expected in place of 'xyz'"`).
- **BAL Syntax Constraints**:
  - Comparison: Use `is at least`, `is at most`, `is more than`, `is less than` (never `>=`, `<=`, `>`, `<`, `==`).
  - String equality: plain `is "X"` / `it is not true that … is "X"` (never `is equal to "X"` → `The word 'January' is expected in place of 'equal'`).
  - Set Membership: `the X is one of { "A", "B" }` (never `is in { }`).
  - Negation: `it is not true that 'the var' is <adj>` (never `'the var' is not <adj>`).
  - Null check: `is null` / `is not null` (never `is not defined`).
  - Semicolons: every action statement in `then` must end with ` ;`.
  - No comments inside CDATA: never put `/* */` inside `<definition><![CDATA[…]]>` — BAL has no comment syntax (cascading `"The word '/' is not required"` errors).
  - Reserved words: never use `elapsed`, `distance`, `speed`, `minutes`, `points`, `increase`, `decrease`, `by` as custom phrase labels.
- **UUID Linkage**: `.dop` `<targetRuleProject href="../../ProjectName#[UUID]"/>` must match the exact `<uuid>` from `.ruleproject`. See [AI_Context.md §5](AI_Context.md) for the full cross-file linkage checklist.
- **Constructor synchronisation**: before declaring a constructor in BOM, verify the matching constructor (same parameter count, types, order) exists in XOM. Missing constructors produce `GBRET0009E: Failed to transform usage of constructor`.
- **`dep` key**: must equal the `.dep` `<name>` element value, not the ruleApp or project name.

---

## Dependency Analysis (Mandatory Before Writing Rules)

Before writing a single `.brl` rule or `.rfl` ruleflow, complete a dependency analysis. The skill's [`references/ruleflow-design.md`](skills/odm-builder/references/ruleflow-design.md) and `odm deps` are the reference; see also [AI_Context.md §10](AI_Context.md). In brief:

1. Build a **Read/Write matrix** — which rule package reads and writes which fields (`odm deps` prints it).
2. Derive **task execution order** from the matrix (data-flow dependencies between packages).
3. **Every RuleTask uses `Fastpath`, always.** Never `RetePlus` or `Sequential`: `odm init` and `odm ruleflow` refuse them, `odm check` warns, and `odm export` refuses the project. When rules *within* a package depend on each other's output (rule B reads a field written by rule A), split the package into sequential packages so the order is explicit in the ruleflow.
4. Identify **mutual exclusion groups** — rules that must not both fire share a guard on the decision field (e.g., `fraudDecision is "PENDING"`).
5. Ask the user to validate the ordering before generating any project files.
6. Create a `glossary.md` or `DEPENDENCIES.md` in the project root documenting the above.

---

## Quick error → fix reference

| Error | Fix |
|-------|-----|
| `GBREX0011E: Cannot find method 'resume()'` | Switch build JVM to JDK 21 |
| `UnsupportedClassVersionError` on XOM during B2X | Recompile XOM with `javac --release 21 …` |
| `GBREX0021E: Cannot find attribute 'hasX'` | Change BOM to method syntax: `public boolean hasX();` |
| `GBRET0009E: Failed to transform constructor` | Add matching constructor to XOM, recompile |
| `"The deployment configuration named 'X' was not found"` | Set `dep` = `.dep` `<name>` value (not the ruleApp name) |
| `"The word 'is' is expected in place of 'to'"` | Use `make it true/false that {this} is {adjective}` for booleans |
| `"The word 'January' is expected in place of 'equal'"` | Use bare `is "X"` for string equality, not `is equal to "X"` |
| `"The word '/' is not required"` + cascading errors | Remove `/* */` comment from inside `<definition><![CDATA[…]]>` |
| `{score} of {this}` phrase conflict | Rename phrase label to `{scoring}` |
| `{risk tier}` phrase conflict | Use `{country tier}` or another non-conflicting label |
| `"The word 'XYZ' is expected in place of 'xyz'"` | Lowercase all tokens inside `{…}` in vocabulary |
| `"The word 'each' is expected in place of 'a'"` | Initialise nested objects in XOM constructor — never create in rules |
| `Cannot find attribute 'isX'` | Strip `is` prefix: `public boolean x;` not `public boolean isX;` |
| `Ambiguous sentence` | Two vocabulary phrases share a prefix — make the full phrase unique |
| `A RuleApp name cannot be empty` | Add `ruleAppName="…"` to `.dep` root element |
| `Classic rule projects are not supported` | Add `isADecisionService="true"` and `OperationFolder` named `deployment` in `.ruleproject` |
| `Cannot load operation` | UUID mismatch — re-read `.dop` `<uuid>` and align `.dep` and `.ruleproject` |

# ODM Testing: TSTX test suites for Decision Center

## How it works

A Decision Center test suite built on a **custom data provider** is a `.tstx` file: a `scenarioSuiteFormat` XML descriptor (namespace `http://schemas.ibm.com/rules/cdi/format`, schema `schemas/scenarioSuiteFormat_1_0.xsd`). It does **not** contain scenarios: the format has no element for them. It declares:

- **properties**: parameters handed to the job (here one `stringProperty` named `testCases` that carries the test cases as JSON),
- a **JSR 352 job** (`jobDescriptor`) whose **reader** class builds the scenarios at run time,
- **predicates**: the tests. Each has an `id`, an `operand` (a path from a ruleset variable, e.g. `transaction.riskScore.totalScore`) and an `operator`. Decision Center compiles them into the test ruleset; for each scenario the reader sends the expected value of each predicate id.

The reader is `odm.toolkit.testing.JsonScenarioReader`, shipped with the skill (`assets/test-reader/odm-json-reader.jar`). ODM has no built-in JSON reader. `odm export` adds the reader class to the **managed XOM library** whenever the project has `tests/*.tstx`. The Decision Runner loads batch artifacts from the managed XOM class loader, so nothing has to be installed on the server and the user needs no ODM jar.

## `odm test` command

```
java -jar <skill>/scripts/odm.jar test <RuleProjectDir> <SuiteName> --cases <json-file> [--force]
```

Writes two files:
- `<RuleProjectDir>/.validation/<SuiteName>.tst`: the test suite bundled in the rule project. Decision Center shows it in the **Tests** tab after import. It also declares the `.validation` folder in `.ruleproject` if it's missing.
- `<RuleProjectDir>/tests/<SuiteName>.tstx`: the same suite as a plain file, readable and uploadable by hand (Tests → New test suite → File format "Test Data Provider").

Options:
- `--operation <name>`: the `.dop` stem the suite runs against (default: first `.dop` in `deployment/`).
- `--locale <locale>`: suite locale (default `en_US`, written as `en-US`).
- `--force`: overwrite an existing suite. The `.tst` keeps its `<uuid>`, so re-importing updates the same suite in Decision Center.

The command reads the ruleset variables from `rules/*.var`, the BOM attributes from `bom/*.bom` and the navigation phrases from `bom/*.voc`. It stops with an error, writing nothing, if an input isn't a ruleset variable, an operator is unknown, or a check can't be mapped to a path.

### Test cases JSON

```json
[
  {
    "name": "Approve low-risk EEA transaction",
    "description": "optional",
    "input": {
      "transaction": { "transactionId": "TXN-001", "amount": 50.0, "customer": { "kycComplete": true } }
    },
    "checks": [
      { "expression": "the fraud decision of the transaction", "value": "APPROVE" },
      { "expression": "the total score of the risk score of the transaction", "value": 30, "operator": "IsLessThanOrEquals" },
      { "expression": "transaction.riskScore.triggeredRules", "value": ["CBF-101"], "operator": "EqualsUnordered" }
    ]
  }
]
```

- **`input`**: one key per ruleset variable (the `.var` name). The value is the JSON of the XOM object; the reader converts it with Jackson into the `.var` type. Use only fields with a setter (or a constructor/creator) in the XOM. Never include `@JsonIgnore` computed getters.
- **`expression`**: either a path from a ruleset variable (`transaction.riskScore.totalScore`, BOM attribute names), or a vocabulary navigation built from `{label} of {this}` phrases (`the total score of the risk score of the transaction`). Boolean phrases such as `{this} is KYC complete` are not resolved: write the path instead (`transaction.customer.kycComplete`).
- **`value`**: a JSON value. The reader converts it to the operand's Java type (read from the XOM getters): `30` becomes an `int`, `["A","B"]` a `List<String>`.
- **`operator`** (default `Equals`): `Equals`, `DoesNotEqual`, `IsGreaterThan`, `IsGreaterThanOrEquals`, `IsLessThan`, `IsLessThanOrEquals`, `EqualsUnordered`, `EqualsOrdered`, `Contains`, `DoesNotContain`. These are Decision Center's own operator names (`com.ibm.rules.cdi.testing.OperatorKind`): any other name makes Decision Center fail the whole suite before it runs. `odm test` rewrites `NotEquals` to `DoesNotEqual` and `NotContains` to `DoesNotContain`, with a warning.

Each distinct (path, operator) pair becomes one predicate, with id `<path> <operator>` (the convention Decision Center uses). A scenario only tests the predicates it gives a value for.

## Bundled `.tst` (`.validation/`)

Same shape as a test suite exported from Decision Center:

```xml
<com.ibm.rules.studio.model.validation:TestSuite xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI"
    xmlns:com.ibm.rules.studio.model.validation="http://com.ibm.rules.studio/model/validation.ecore">
  <name>My Suite</name>
  <uuid>SUITE-UUID</uuid>
  <operationId>DOP-UUID</operationId>             <!-- <uuid> of the .dop -->
  <reportName>Report</reportName>
  <serverName>Test and Simulation Execution</serverName>
  <descriptorFormat>TestDataProvider</descriptorFormat>
  <testCaseKey>My Suite.tstx</testCaseKey>
  <descriptorXml>1F8B…</descriptorXml>          <!-- GZIP+hex of a Java properties XML, format.name=TestDataProvider -->
  <testCaseValue>1F8B…</testCaseValue>          <!-- GZIP+hex of the .tstx itself -->
</com.ibm.rules.studio.model.validation:TestSuite>
```

## Generated `.tstx`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<scenarioSuiteFormat xmlns="http://schemas.ibm.com/rules/cdi/format" xmlns:jsl="http://xmlns.jcp.org/xml/ns/javaee"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" version="1.0" name="My Suite" displayName="My Suite" locale="en-US">
  <properties>
    <property xsi:type="stringProperty" name="testCases" displayName="Test cases (JSON)">
      <value>{"variables":{"transaction":"com.fraud.crossborder.Transaction"},"tests":{...},"scenarios":[...]}</value>
    </property>
  </properties>
  <jobDescriptor>
    <jsl:job id="simulation1" version="1.0" xmlns="http://xmlns.jcp.org/xml/ns/javaee">
      ... standard execution.* job properties and listeners ...
      <jsl:step id="execution1">
        <jsl:chunk item-count="100">
          <jsl:reader ref="odm.toolkit.testing.JsonScenarioReader">
            <jsl:properties>
              <jsl:property name="testCases" value="#{jobParameters['testCases']}"/>
            </jsl:properties>
          </jsl:reader>
          <jsl:processor ref="com.ibm.rules.cdi.runtime.batch.artifacts.ScenarioProcessor"/>
          <jsl:writer ref="com.ibm.rules.cdi.runtime.batch.artifacts.ScenarioWriter"/>
        </jsl:chunk>
      </jsl:step>
    </jsl:job>
  </jobDescriptor>
  <predicates>
    <predicate id="transaction.fraudDecision Equals" name="transaction.fraudDecision Equals"
               operand="transaction.fraudDecision" operator="Equals"/>
  </predicates>
</scenarioSuiteFormat>
```

Rules when you edit a `.tstx` by hand:
- `locale` is an `xs:language`: `en-US`, not `en_US`.
- No `<scenarios>`, `<scenario>` or `<predicateValues>` elements: they don't exist in the format.
- `<predicates>` isn't in the 1.0 XSD, but Decision Center reads it (IBM's own `.tstx` samples carry it). Everything else validates against `schemas/scenarioSuiteFormat_1_0.xsd`.
- Each `<predicate id>` must match a key of `tests` and of each scenario's `expected` in the JSON.

## Workflow

1. After `odm build` succeeds, write the JSON test cases file.
2. `odm test <RuleProjectDir> MySuite --cases my-cases.json` creates `.validation/MySuite.tst` and `tests/MySuite.tstx`.
3. `odm run-tests <parent>/<Name>.properties` runs them locally. Fix the rules or the test cases until they pass, then go on to Decision Center.
4. `odm export <RuleProjectDir>` builds the Decision Center ZIP: it contains `.validation/MySuite.tst`, and the test reader is added to the XOM library (it prints `adding the test reader`). The `tests/` folder isn't in the ZIP.
5. Import the ZIP into Decision Center (`decisionServicesImport`, or `branchImport` for an existing decision service).
6. In the Business console: decision service → **Tests** → open **MySuite** → **Run**. Results show pass/fail per predicate. To try a suite without re-importing, upload `tests/MySuite.tstx` instead (New test suite → File format "Test Data Provider").

## Troubleshooting

| Symptom | Fix |
|---|---|
| Test suite not visible after import | `.ruleproject` has no `ValidationFolder` for `.validation`: re-run `odm test` (it adds it), re-export, re-import |
| `Cannot find operation` | The `.tst` `<operationId>` doesn't match the `.dop` `<uuid>`: re-run `odm test --force` (pass `--operation` if there are several `.dop`) |
| `Cannot load artifact odm.toolkit.testing.JsonScenarioReader` | The XOM library has no reader: re-run `odm export` (the project must have `tests/*.tstx`) and re-import |
| `JsonScenarioReader: the 'testCases' property is empty` | The `testCases` property was cleared in Decision Center: regenerate the `.tstx` and upload it again |
| Scenario error `Input 'x': Unrecognized field ...` | The JSON input has a field with no setter in the XOM: remove it from the test cases |
| Test error `Expected value of ...` | The value can't be converted to the operand's type (e.g. text for an `int`) |
| `GBRED0040E: The ruleset variable 'x' is read but never written` | The `.dop` has no `<referencedVariables>` entry for `x`: run `odm check`, add it with `direction="IN_OUT"`, re-export and re-import |
| Test report `FAILED` with no scenario run, `testingScenarioFilePredicateErrors_key`; the server log says `No enum constant com.ibm.rules.cdi.testing.OperatorKind.X` | A predicate uses an operator Decision Center doesn't know (e.g. `NotEquals`): use `DoesNotEqual`, re-run `odm test --force`, re-export and re-import |
| `run-tests`: `note: no Decision Runner runtime, running on the rules compiler's engine` | Not an error. For Decision Center's runtime, run `odm decision-runner --dir <project-root>` (it may pull the ODM image), then `run-tests` again |
| `run-tests --engine decision-runner`: `no Decision Runner runtime found` | Run the `odm decision-runner` command it prints, or drop `--engine decision-runner` |
| `run-tests`: `WARN  built with rules compiler ODM X, tested on ODM Y` | Run `odm compiler --force` (same `--tag` as the runtime), then `odm build`, then `run-tests` |
| `odm decision-runner`: `… is IBM-licensed … Nothing was installed` | Expected without `--accept-license`: give the user the license file it names; rerun with `--accept-license` only after they accept |
| `odm decision-runner`: `DecisionRunner.war has no jar matching: …` | That ODM release packs Decision Runner differently: use `run-tests --engine rules-compiler` |
| `check '...': cannot map it to a ruleset variable path` | Write the check as a path (`transaction.fraudDecision`), or fix the phrase to match the `.voc` |

## Running the tests locally

```
java -jar <skill>/scripts/odm.jar run-tests <parent>/<Name>.properties [--suite <SuiteName>] [--ruleset <name>] [--html <file>] [--engine auto|decision-runner|rules-compiler]
```

Runs every `tests/*.tstx` of the project (or only `--suite`) on the ruleset of the last `odm build`, with no Decision Center and no Rule Execution Server. It runs on one of two engines:

- **The Decision Runner runtime** (preferred). Decision Center doesn't run tests itself: it sends them to Decision Runner, which runs them on its embedded J2SE execution unit. `run-tests` uses that same code: Decision Runner's `RESService` deploys the RuleApp's `ruleset.dsar` in J2SE mode, each scenario runs in the same session class, and the scenarios are built by the `JsonScenarioReader` Decision Center runs. The runtime is the set of jars `odm decision-runner` installs (see below). The output line says `Decision Runner runtime ODM <version>`.
- **The rules compiler's engine** (fallback). The Decision Engine inside `rules-compiler.jar`, with the inputs converted by the runner. It needs nothing beyond what `odm build` uses. The output line says `rules compiler engine` and, when the runtime is missing, a `note:` explains how to install it.

`--engine auto` (default) takes the Decision Runner runtime when it finds one, otherwise the rules compiler's engine. `--engine decision-runner` fails if the runtime is missing, `--engine rules-compiler` never uses it. The runtime is looked up in `buildcommand/decision-runner/` of the working directory and of the project root, then `--decision-runner <dir>`, then `$ODM_DECISION_RUNNER`. Either way it runs on the JDK of that ODM release, and it warns when the RuleApp was built by a rules compiler of another fix level (run `odm compiler --force`, then `odm build`).

### Installing the Decision Runner runtime

```
java -jar <skill>/scripts/odm.jar decision-runner --dir <project-root> [--tag 9.6] [--force] [--accept-license]
java -jar <skill>/scripts/odm.jar decision-runner --dir <project-root> --war <DecisionRunner.war> [--accept-license]   # no Docker: a war file or exploded directory
```

The jars are IBM-licensed. Without `--accept-license` (or `LICENSE=accept`) the command copies only the license terms of the image to `buildcommand/licenses/` and stops with `Nothing was installed`. Give the user that file, and add `--accept-license` only after they accept the terms; never accept them on their behalf (see `references/prerequisites.md`, "Accepting the IBM license"). The acceptance is recorded in `buildcommand/decision-runner/LICENSE-ACCEPTED.txt`.

It copies 10 jars (about 50 MB) out of `DecisionRunner.war/WEB-INF/lib` of the ODM image (`icr.io/cpopen/odm-k8s/odm:<tag>`, created with `--pull always`, no server started, container removed) into `<project-root>/buildcommand/decision-runner/`: `jrules-engine`, `jrules-res-…-execution`, `continuous-decision-improvement-core` and `-runtime`, Jackson (3 jars), `javax.batch-api`, `javax.inject`, `jakarta.resource-api`. Take the same `--tag` as `odm compiler`, so the RuleApp is built and tested at the same fix level as Decision Center. Like the compiler, the jars are IBM-licensed: don't commit `buildcommand/decision-runner/`.

```
== Cross-Border Fraud Detection Suite (Cross-Border Fraud Detection Suite.tstx)
FAIL  APPROVE — low-risk EEA-to-EEA transaction
  PASS transaction.fraudDecision Equals "APPROVE"
  FAIL transaction.decisionReasonCode Equals "CBF-001-LOW-RISK-APPROVED"   (actual: "CBF-002-EEA-SEPA-EXEMPT")
PASS  BLOCK — sanctioned country

7 passed, 4 failed, 0 error(s)
```

- It also writes an HTML report, `<output>/test-report.html` by default (`--html <file>` to choose): verdict, counts, a pass/fail bar, then one block per scenario with each check's expected and actual value. Failing scenarios open by default, and a checkbox hides the passing ones. It is a single file with no external resources, so it can be attached to a CI run or e-mailed.
- Exit code `0` when every check passes, `1` when one fails or a scenario errors, so it can gate a CI job.
- It refuses a RuleApp older than the rule project or the XOM jar: run `odm build` first.
- Comparisons follow the suite settings: numbers to 2 decimals, enums and other objects by their text, `EqualsUnordered` ignores order, `Contains` works on lists (one value or all of a list) and on text.
- The checks are evaluated by the runner on either engine. Decision Center instead compiles them into a test ruleset (functions such as `com_ibm_rules_cdi_evaluateTests`, generated by its own build), which neither `rules-compiler.jar` nor the Decision Runner jars can produce. So the rule execution matches Decision Center on the Decision Runner runtime, but rare operator edge cases (rounding, odd types) can still differ. Decision Center stays the reference.
- The Decision Runner runtime keeps its execution-unit repository in a scratch directory that `run-tests` deletes afterwards, and keeps traces in memory (`dvs-dw.properties` in the runner jar).
- Only Decision Engine rulesets run locally (`buildMode="DecisionEngine"`, the default for new projects).

## Rebuilding the reader and the runner

`assets/test-reader/odm-json-reader.jar` is prebuilt. Only maintainers rebuild it, after changing `assets/test-reader/src`, against the ODM product libraries (`<ODM>/executionserver/lib`):

```
L=<ODM>/executionserver/lib
javac --release 17 -cp "$L/jrules-cdi-api.jar:$L/javax.batch-api-ibm-1.0-patch5407.jar:$L/javax.inject-1.jar:$L/jackson-databind-2.16.0.jar:$L/jackson-core-2.16.0.jar:$L/jackson-annotations-2.16.0.jar" \
  -d build assets/test-reader/src/odm/toolkit/testing/JsonScenarioReader.java
jar cf assets/test-reader/odm-json-reader.jar -C build .
```

The local runner, `assets/test-runner/odm-test-runner.jar`, holds both runners (`LocalTestRunner` for the rules compiler's engine, `J2seTestRunner` for the Decision Runner runtime) and `dvs-dw.properties`. It is rebuilt against the Decision Runner jars and the reader (they include the Decision Engine API `LocalTestRunner` uses):

```
CP="$(ls buildcommand/decision-runner/*.jar | tr '\n' ':')skills/odm-builder/assets/test-reader/odm-json-reader.jar"
javac --release 17 -cp "$CP" -d build-runner skills/odm-builder/assets/test-runner/src/odm/toolkit/testing/*.java
cp skills/odm-builder/assets/test-runner/src/dvs-dw.properties build-runner/
jar cf skills/odm-builder/assets/test-runner/odm-test-runner.jar -C build-runner .
```

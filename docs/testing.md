# Write and Run Test Suites Yourself

[← Back to README](../README.md)


The agent can write and run the tests for you, but you can also do it yourself from a terminal, with no agent and no Decision Center. Use this to check a rule change before you commit it, or to run the tests from a script.

**What you need**: a JDK, and the rules compiler installed once with `odm compiler` (see [Installation, step 3](installation.md#3-rules-compiler-nothing-to-do)). The `odm` CLI picks the JDK that matches your ODM release (set `ODM_JAVA_HOME` if it doesn't find it).

The examples use the [Mineral Classification](../sample_projects/Mineral_Classification) sample and run from its folder. Define a shortcut first:

```bash
cd sample_projects/Mineral_Classification
odm() { java -jar ../../skills/odm-builder/scripts/odm.jar "$@"; }
```

## 1. Describe the test cases in JSON

Each test case gives the input of the decision service and the expected results. See [`mineral-classification-test-cases.json`](../sample_projects/Mineral_Classification/mineral-classification-test-cases.json):

```json
[
  {
    "name": "Silicate - olivine is a nesosilicate",
    "input": { "specimen": { "specimenId": "MIN-004", "mohsHardness": 6.5, "containsSiliconOxygenTetrahedra": true, "isolatedTetrahedra": true } },
    "checks": [
      { "expression": "specimen.mineralClass", "value": "Silicate" },
      { "expression": "specimen.silicateSubclass", "value": "Nesosilicate" }
    ]
  }
]
```

- **`input`**: one key per ruleset variable (the name in `rules/*.var`), whose value is the JSON of the Java object. Use only fields that have a setter in the XOM.
- **`expression`**: the value to check, as a path from a ruleset variable (`specimen.mineralClass`) or as a vocabulary phrase (`the mineral class of the specimen`).
- **`value`**: the expected value.
- **`operator`** (optional, default `Equals`): `DoesNotEqual`, `IsGreaterThan`, `IsGreaterThanOrEquals`, `IsLessThan`, `IsLessThanOrEquals`, `EqualsUnordered`, `EqualsOrdered`, `Contains`, `DoesNotContain`.

## 2. Generate the test suite

```bash
odm test MineralClassification "Mineral Classification Suite" --cases mineral-classification-test-cases.json
```

This writes the suite twice: in `tests/Mineral Classification Suite.tstx`, which the local run uses, and in `.validation/`, which Decision Center uses. After you change the JSON, run the command again with `--force` to replace the suite.

## 3. Build the ruleset

```bash
odm xom   mineral-classification-xom          # only after a change to the Java classes
odm build MineralClassification.properties    # must print BUILD SUCCESS
```

## 4. Run the tests

```bash
odm run-tests MineralClassification.properties
```

```
== Mineral Classification Suite (Mineral Classification Suite.tstx)
PASS  Native element - single chemical element
PASS  Carbonate - reacts with acid with effervescence
FAIL  Halide - salty, soluble, evaporite
  FAIL specimen.mineralClass Equals "Sulfide"   (actual: "Halide")
PASS  Silicate - olivine is a nesosilicate
PASS  Silicate - quartz is a tectosilicate

6 passed, 1 failed, 0 error(s)
report: MineralClassification/output/test-report.html
```

- A failed check shows the expected value and the `actual` value the rules produced: fix the rules or the test case, then build and run again.
- Open `test-report.html` in a browser for the details of each scenario. It is a single file you can attach to a ticket or share.
- The command returns exit code `0` when every check passes and `1` otherwise, so a script can stop on a failure.
- Options: `--suite <name>` runs only one suite, `--ruleset <name>` picks a ruleset when the RuleApp has several, `--html <file>` writes the report elsewhere.

## Good to know

- **Build first.** If you changed a rule or the XOM since the last build, `run-tests` stops with `… is older than the rule project or the XOM: run odm build first`.
- **Decision Center is the reference.** The local run reimplements the test operators, so rare cases (rounding, unusual types) can differ. To run the same suite in Decision Center, run `odm export MineralClassification`, import the ZIP, then open the decision service's **Tests** tab.
- Only Decision Engine rulesets run locally (the default for new projects).

More details: [`testing.md`](../skills/odm-builder/references/testing.md).

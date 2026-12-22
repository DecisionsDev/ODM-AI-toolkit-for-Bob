# Use Cases

[← Back to README](../README.md)

The ODM Builder skill works on new and existing rule projects alike. Each prompt below works as is with the [sample projects](../sample_projects/) or with your own projects. Write it in any language: *"Analyse les dépendances entre les règles et propose un ruleflow."*

- [Create a Decision Service from a specification](#create-a-decision-service-from-a-specification)
- [Evolve an existing rule project](#evolve-an-existing-rule-project)
- [Review a project against ODM best practices](#review-a-project-against-odm-best-practices)
- [Fix the rule order](#fix-the-rule-order)
- [Generate and run test suites](#generate-and-run-test-suites)
- [Deploy](#deploy)

---

## Create a Decision Service from a Specification

**From a policy document (recommended):**

```
Generate an ODM rule project based on the Cross-Border Transaction Fraud Detection policy
in files/Cross-Border-Transaction-Fraud-Detection-Compliance-Policy.txt
```

**From a natural language description:**

```
Generate a fraud validation ODM rule project based on geo location transaction
```

**From a data set:**

```
Create an ODM rule project based on a decision table using the
https://raw.githubusercontent.com/DecisionsDev/policy-corpus/refs/heads/main/loan/loan_compliance/loan_policy_test_dataset_100.csv file
```

The skill first analyses which rules read and write which data, proposes the rule packages and their order, and asks you to validate it. Then it generates:

- the Java XOM (domain model)
- the BOM and its natural language vocabulary
- business rules in Business Action Language (BAL), and decision tables
- the ruleflow
- the deployment configuration

It builds the project with the rules compiler and stops only on `BUILD SUCCESS`.

### Why use a policy document?

A structured policy document, such as [`Cross-Border-Transaction-Fraud-Detection-Compliance-Policy.txt`](../files/Cross-Border-Transaction-Fraud-Detection-Compliance-Policy.txt), gives:

- **More complete rules**: every business requirement is captured
- **Regulatory compliance**: the thresholds and compliance details come from the source
- **Better structure**: organized rule packages and ruleflows
- **Easier maintenance**: each rule can be traced back to the policy

---

## Evolve an Existing Rule Project

Most rule projects live for years and change often. Point the agent at the project and describe the change.

**Add input data and a decision table:**

```
In the loan validation rule project, add the state of residency to the borrower input data
and include a sample eligibility decision table showing that the loan request is not
accepted for the states in New England.
```

The agent:

1. reads the project: its XOM, BOM, vocabulary, rule packages and ruleflow
2. adds the state of residency to the borrower class in the Java XOM, the BOM and the vocabulary
3. writes the eligibility decision table (Connecticut, Maine, Massachusetts, New Hampshire, Rhode Island and Vermont are rejected) in the right rule package
4. checks where the table runs in the ruleflow, so that it comes before the rules that use its result
5. runs `odm check` and rebuilds until `BUILD SUCCESS`

Your existing rules, names and conventions are left as they were.

**Other changes:**

```
Change the maximum loan amount in the loan validation project from 1,000,000 to 1,500,000.
```

```
Add a rule to the CrossBorderFraudDetection project that flags transactions above 10,000 EUR
to a country on the high-risk list.
```

```
The build of my rule project fails with "GBREX0021E: Cannot find attribute". Find the cause and fix it.
```

---

## Review a Project against ODM Best Practices

```
Review the CrossBorderFraudDetection rule project against ODM design best practices.
```

The agent runs `odm check` and explains each finding: rule layout, one action per rule, no `else`, `or` or priorities, Fastpath-only ruleflows, decision table size, and more. See [`best-practices.md`](../skills/odm-builder/references/best-practices.md).

---

## Fix the Rule Order

```
Why does the rule block-high-score never fire in sample_projects/CrossBorder_Fraud_Detection/CrossBorderFraudDetection?
Analyse the dependencies between the rules and fix the ruleflow.
```

`odm deps` finds which rules write what other rules read, and flags rules that read a value before it is written. `odm ruleflow` rewrites the ruleflow in the right order. See [`ruleflow-design.md`](../skills/odm-builder/references/ruleflow-design.md).

---

## Generate and Run Test Suites

```
Generate test cases for the CrossBorderFraudDetection rule project and run them locally.
```

`odm test` turns test cases described in JSON (input values and expected results) into a Decision Center test suite, bundled in the rule project. After `odm export` and import, the suite is in the decision service's **Tests** tab with no extra setup. `odm run-tests` runs the same suites locally on the built ruleset, without Decision Center, and writes an HTML report. To do it yourself without an agent, see [Write and run test suites yourself](testing.md).

---

## Deploy

These prompts need the ODM Management MCP Server: see [Installation, step 4](installation.md#4-optional-configure-deployment). The agent always asks before it imports or deploys anything.

**To Decision Center:**

```
Deploy the CrossBorderFraudDetection rule project to Decision Center.
```

**To the Rule Execution Server:**

```
Build the CrossBorderFraudDetection RuleApp and deploy it to the RES console.
```

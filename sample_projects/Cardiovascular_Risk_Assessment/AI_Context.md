# AI_Context.md — Cardiovascular Risk Assessment

Part of the ODM examples in this repository. For format-level explanations (what each file type is, the syntax rules, the error table) read the root [AI_Context.md](../../AI_Context.md); this file describes only this project.

## Purpose

- Rule project folder: `CardiovascularRiskAssessment/` (name `CardiovascularRiskAssessment`); XOM Java project: `cardiovascular-risk-xom/`.
- Source policy used to generate it: <https://raw.githubusercontent.com/DecisionsDev/policy-corpus/refs/heads/main/healthcare/cardiovascular_risk/cardiovascular_risk.txt>

## Build status

Builds successfully (`BUILD SUCCESS`) with IBM Semeru JDK 21 and `rules-compiler.jar`, XOM compiled from `src/`.

## Decision interface

- Variable `patient` of type `com.healthcare.cvd.Patient`, verbalized `the patient` (rules write `'the patient'`), direction `IN_OUT`.
- Operation `CardiovascularRiskAssessmentOperation`: ruleset `Cardiovascular_Risk_Assessment_Ruleset`, ruleflow `cardiovascular-risk-ruleflow`.
- Deployment config: `CardiovascularRiskAssessment.dep`, `dep` name `CardiovascularRiskAssessment`, RuleApp `Cardiovascular_Risk_Assessment`.

## XOM and BOM

Package `com.healthcare.cvd`. Business classes and their members (from `bom/cardiovascular-risk.bom`):

- **Patient**: age, sex, systolicBP, diastolicBP, ldlCholesterol, hdlCholesterol, triglycerides, smokingHistory, hasDiabetes, hasFamilyHistory, onBPMedication, onCholesterolMedication, riskLevel, messages, requiresManualReview; methods: addMessage, flagForManualReview

XOM sources: `src/com/healthcare/cvd/Patient.java`.

## Ruleflow (execution order)

| # | Rule package | Mode |
|---|---|---|
| 1 | validation | Fastpath |
| 2 | high-risk | Fastpath |
| 3 | medium-risk | Fastpath |
| 4 | low-risk | Fastpath |

Every task is Fastpath: each rule of a task is evaluated once at task entry, and rules that depend on each other sit in separate packages, in order.

## Rules by package

### `rules/validation/` — Rules for data validation and missing data handling
- `check-critical-fields.brl` (rule): check-critical-fields

### `rules/high-risk/` — Rules for high risk classification
- `high-risk-age-bp.brl` (rule): high-risk-age-bp
- `high-risk-current-smoker.brl` (rule): high-risk-current-smoker
- `high-risk-diabetes.brl` (rule): high-risk-diabetes
- `high-risk-family-history.brl` (rule): high-risk-family-history
- `high-risk-ldl.brl` (rule): high-risk-ldl

### `rules/medium-risk/` — Rules for medium risk classification
- `medium-risk-age.brl` (rule): medium-risk-age
- `medium-risk-bp.brl` (rule): medium-risk-bp
- `medium-risk-former-smoker.brl` (rule): medium-risk-former-smoker
- `medium-risk-ldl.brl` (rule): medium-risk-ldl
- `medium-risk-low-hdl.brl` (rule): medium-risk-low-hdl

### `rules/low-risk/` — Rules for low risk classification (default)
- `default-low-risk.brl` (rule): default-low-risk

## Representative rule

`rules/medium-risk/medium-risk-age.brl` — the BAL inside `<definition><![CDATA[ … ]]>`:

```
if
    the risk level of 'the patient' is ""
    and the age of 'the patient' is at least 45
    and the age of 'the patient' is at most 59
then
    set the risk level of 'the patient' to "Medium" ;
    add "Medium risk: Age between 45 and 59" to the messages of 'the patient' ;
```

## Design notes

- Severity tiers: `validation` → `high-risk` → `medium-risk` → `low-risk`, all Fastpath. `low-risk/default-low-risk.brl` is the fallback that fires last.
- Single business class `Patient`: `smokingHistory` is a string; clinical flags are booleans (`hasDiabetes`, `hasFamilyHistory`, `onBPMedication`, `onCholesterolMedication`, `requiresManualReview`), auto-mapped from getters/setters.
- The fallback works by state, not by a special construct: `default-low-risk.brl` tests `the risk level of 'the patient' is ""` (nothing assigned yet) and then sets `"Low"`. That is why the low-risk package must run last.

## File inventory

```
CardiovascularRiskAssessment/.ruleproject
CardiovascularRiskAssessment/bom/cardiovascular-risk.b2xa
CardiovascularRiskAssessment/bom/cardiovascular-risk.bom
CardiovascularRiskAssessment/bom/cardiovascular-risk_en_US.voc
CardiovascularRiskAssessment/deployment/CardiovascularRiskAssessment.dep
CardiovascularRiskAssessment/deployment/CardiovascularRiskAssessmentOperation.dop
CardiovascularRiskAssessment/rules/CardiovascularRiskAssessmentParameters.var
CardiovascularRiskAssessment/rules/cardiovascular-risk-ruleflow.rfl
CardiovascularRiskAssessment/rules/high-risk/.rulepackage
CardiovascularRiskAssessment/rules/high-risk/high-risk-age-bp.brl
CardiovascularRiskAssessment/rules/high-risk/high-risk-current-smoker.brl
CardiovascularRiskAssessment/rules/high-risk/high-risk-diabetes.brl
CardiovascularRiskAssessment/rules/high-risk/high-risk-family-history.brl
CardiovascularRiskAssessment/rules/high-risk/high-risk-ldl.brl
CardiovascularRiskAssessment/rules/low-risk/.rulepackage
CardiovascularRiskAssessment/rules/low-risk/default-low-risk.brl
CardiovascularRiskAssessment/rules/medium-risk/.rulepackage
CardiovascularRiskAssessment/rules/medium-risk/medium-risk-age.brl
CardiovascularRiskAssessment/rules/medium-risk/medium-risk-bp.brl
CardiovascularRiskAssessment/rules/medium-risk/medium-risk-former-smoker.brl
CardiovascularRiskAssessment/rules/medium-risk/medium-risk-ldl.brl
CardiovascularRiskAssessment/rules/medium-risk/medium-risk-low-hdl.brl
CardiovascularRiskAssessment/rules/validation/.rulepackage
CardiovascularRiskAssessment/rules/validation/check-critical-fields.brl
CardiovascularRiskAssessment/tests/Cardiovascular Risk Suite.tstx
```

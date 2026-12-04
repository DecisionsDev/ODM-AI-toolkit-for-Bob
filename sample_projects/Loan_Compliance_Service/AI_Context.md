# AI_Context.md — Loan Compliance Service

Part of the ODM examples in this repository. For format-level explanations (what each file type is, the syntax rules, the error table) read the root [AI_Context.md](../../AI_Context.md); this file describes only this project.

## Purpose

- Rule project folder: `LoanComplianceService/` (name `LoanComplianceService`); XOM Java project: `loan-compliance-xom/`.
- Source policy used to generate it: <https://raw.githubusercontent.com/DecisionsDev/policy-corpus/refs/heads/main/loan/loan_compliance/loan_policy_test_dataset_100.csv>

## Build status

Builds successfully (`BUILD SUCCESS`, ODM 9.6, JDK 21) with `LoanCompliance.properties`, and the `Loan Compliance Suite` test suite passes (`odm run-tests LoanCompliance.properties`: 8 checks).

## Decision interface

- Variable `request` of type `com.loan.compliance.LoanRequest`, verbalized `the request` (rules write `'the request'`), direction `IN_OUT`.
- Operation `LoanComplianceOperation`: ruleset `Loan_Compliance_Service_Ruleset`, ruleflow `loan-compliance-ruleflow`.
- Deployment config: `LoanComplianceDeployment.dep`, `dep` name `LoanComplianceDeployment`.

## XOM and BOM

Package `com.loan.compliance`. Business classes and their members (from `bom/loan-compliance.bom`):

- **Address**: country, state, city, zipCode
- **Applicant**: birthDate, address, creditScore, annualIncome, incomeDocument, employmentStatus, financialRecordPresent, monthlyDebtAmount, monthlyGrossIncome; computed (`readonly`, `factory.ignore`): age, debtToIncomeRatio
- **LoanRequest**: applicant, coSigner, loanAmount, eligible, interestRate, reason, messages, violations; methods: addMessage, addViolation

XOM sources: `src/com/loan/compliance/Address.java`, `src/com/loan/compliance/Applicant.java`, `src/com/loan/compliance/LoanRequest.java`.

## Ruleflow (execution order)

| # | Rule package | Mode |
|---|---|---|
| 1 | initialization | Fastpath |
| 2 | validation | Fastpath |
| 3 | pricing | Fastpath |
| 4 | approval | Fastpath |

Every task is Fastpath: each rule of a task is evaluated once at task entry, and rules that depend on each other sit in separate packages, in order.

## Rules by package

### `rules/pricing/` — Interest rate pricing rules based on credit score
- `interest-rate-by-credit-score.dta` (decision table): interest-rate-by-credit-score

### `rules/initialization/` — Marks an application with an applicant as eligible
- `initialize-eligibility.brl` (rule): initialize-eligibility

### `rules/validation/` — Validation rules for loan eligibility
- `check-age.brl` (rule): check-age
- `check-debt-to-income.brl` (rule): check-debt-to-income

### `rules/approval/` — Approves an eligible loan once pricing has set its interest rate
- `approve-eligible-loan.brl` (rule): approve-eligible-loan

## Representative rule

`rules/validation/check-age.brl` — the BAL inside `<definition><![CDATA[ … ]]>`:

```
if
    the applicant of 'the request' is not null
    and the age of the applicant of 'the request' is less than 18
then
    make it false that 'the request' is eligible ;
    set the reason of 'the request' to "Applicant must be at least 18 years old" ;
    add "Age requirement not met - applicant is under 18" to the violations of 'the request' ;
```

## Design notes

- Generated from a decision-table prompt: pricing is a `.dta` decision table (`interest-rate-by-credit-score.dta`) with open-ended first/last rows and interval rows in between, setting `interest rate`.
- `initialization` sets `eligible`, `validation` rejects on age < 18 and on debt-to-income, `pricing` applies the table, and `approval` reads both `eligible` and the interest rate. Each step is its own package because each one reads what the previous one wrote: in one Fastpath task, a rule never sees another rule's changes.
- `approve-eligible-loan` used to sit in `validation`, before `pricing`, so it never saw an interest rate and never fired.
- Use it to learn the decision-table XML, but do not copy its XOM: it still implements `Serializable` (older convention), and its `.voc` lists phrases (`hasCoSigner`, `combinedCreditScore`, `combinedAnnualIncome`, `loanToIncomeRatio`) whose members are not declared in the `.bom`.

## File inventory

```
LoanComplianceService/.ruleproject
LoanComplianceService/bom/loan-compliance.b2xa
LoanComplianceService/bom/loan-compliance.bom
LoanComplianceService/bom/loan-compliance_en_US.voc
LoanComplianceService/deployment/LoanComplianceDeployment.dep
LoanComplianceService/deployment/LoanComplianceOperation.dop
LoanComplianceService/rules/LoanComplianceParameters.var
LoanComplianceService/rules/loan-compliance-ruleflow.rfl
LoanComplianceService/rules/approval/.rulepackage
LoanComplianceService/rules/approval/approve-eligible-loan.brl
LoanComplianceService/rules/initialization/.rulepackage
LoanComplianceService/rules/initialization/initialize-eligibility.brl
LoanComplianceService/rules/pricing/.rulepackage
LoanComplianceService/rules/pricing/interest-rate-by-credit-score.dta
LoanComplianceService/rules/validation/.rulepackage
LoanComplianceService/rules/validation/check-age.brl
LoanComplianceService/rules/validation/check-debt-to-income.brl
LoanComplianceService/tests/Loan Compliance Suite.tstx
```

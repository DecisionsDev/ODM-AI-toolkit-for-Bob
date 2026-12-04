# AI_Context.md — AML Detection Service

Part of the ODM examples in this repository. For format-level explanations (what each file type is, the syntax rules, the error table) read the root [AI_Context.md](../../AI_Context.md); this file describes only this project.

## Purpose

- Rule project folder: `AMLDetection/` (name `AMLDetection`); XOM Java project: `aml-detection-xom/`.
- Source policy used to generate it: <https://raw.githubusercontent.com/DecisionsDev/policy-corpus/refs/heads/main/banking/aml/anti_money_laundering_simple_detection.txt>

## Build status

Builds successfully (`BUILD SUCCESS`) with IBM Semeru JDK 21 and `rules-compiler.jar`, XOM compiled from `src/`.

## Decision interface

- Variable `request` of type `com.banking.aml.AMLRequest`, verbalized `the request` (rules write `'the request'`), direction `IN_OUT`.
- Operation `AMLDetectionOperation`: ruleset `AML_Detection_Ruleset`, ruleflow `aml-detection-ruleflow`.
- Deployment config: `AMLDetection.dep`, `dep` name `AMLDetection`, RuleApp `AMLDetection`.

## XOM and BOM

Package `com.banking.aml`. Business classes and their members (from `bom/aml-detection.bom`):

- **Transaction**: transactionId, customerId, accountId, amount, currency, timestamp, transactionType, counterpartyAccountId, counterpartyJurisdiction, crossBorder, roundNumber; computed (`readonly`, `factory.ignore`): amountRoundNumber
- **Customer**: customerId, name, industry, geographicLocation, riskScore, kycComplete, kycLastUpdated, priorCrossBorderActivity, linkedAccountIds; computed (`readonly`, `factory.ignore`): highRisk, mediumRisk, kycOutdated; methods: addLinkedAccount
- **Account**: accountId, customerId, lastActivityDate, dormant, daysSinceLastActivity, reactivationDate; computed (`readonly`, `factory.ignore`): dormantAccount, recentlyReactivated
- **Alert**: alertId, ruleTriggered, severity, description, transactionId, customerId, accountId, alertTimestamp, escalated
- **AMLRequest**: currentTransaction, customer, account, recentTransactions, alerts, highRiskJurisdictions, ruleTriggeredCount, requiresManualReview, escalateToCompliance, overallRiskLevel; computed (`readonly`, `factory.ignore`): totalRecentTransactionAmount, recentTransactionCount, multipleRulesTriggered; methods: addAlert, addHighRiskJurisdiction, addRecentTransaction, createAndAddAlert, incrementRuleCount, isHighRiskJurisdiction

XOM sources: `src/com/banking/aml/AMLRequest.java`, `src/com/banking/aml/Account.java`, `src/com/banking/aml/Alert.java`, `src/com/banking/aml/Customer.java`, `src/com/banking/aml/Transaction.java`.

## Ruleflow (execution order)

| # | Rule package | Mode |
|---|---|---|
| 1 | high-value-transactions | Fastpath |
| 2 | jurisdiction-monitoring | Fastpath |
| 3 | customer-risk-scoring | Fastpath |
| 4 | account-monitoring | Fastpath |
| 5 | escalation | Fastpath |

Every task is Fastpath: each rule of a task is evaluated once at task entry, and rules that depend on each other sit in separate packages, in order.

## Rules by package

### `rules/high-value-transactions/` — Rules for detecting high-value transactions
- `flag-cumulative-24h-transactions.brl` (rule): flag-cumulative-24h-transactions
- `flag-single-high-value-transaction.brl` (rule): flag-single-high-value-transaction

### `rules/jurisdiction-monitoring/` — Rules for monitoring high-risk jurisdictions
- `flag-first-cross-border-transaction.brl` (rule): flag-first-cross-border-transaction
- `flag-high-risk-jurisdiction.brl` (rule): flag-high-risk-jurisdiction

### `rules/customer-risk-scoring/` — Rules for customer risk scoring and assessment
- `flag-high-risk-customer-transaction.brl` (rule): flag-high-risk-customer-transaction
- `require-manual-review-medium-risk.brl` (rule): require-manual-review-medium-risk

### `rules/account-monitoring/` — Rules for dormant account reactivation and rapid fund movement
- `flag-dormant-account-large-deposit.brl` (rule): flag-dormant-account-large-deposit

### `rules/escalation/` — Rules for alert escalation and compliance reporting
- `escalate-multiple-rules-triggered.brl` (rule): escalate-multiple-rules-triggered

## Representative rule

`rules/account-monitoring/flag-dormant-account-large-deposit.brl` — the BAL inside `<definition><![CDATA[ … ]]>`:

```
if
    the account of 'the request' is not null
    and the current transaction of 'the request' is not null
    and the account of 'the request' is dormant account
    and the account of 'the request' is recently reactivated
    and the amount of the current transaction of 'the request' is at least 5000
then
    set the overall risk level of 'the request' to "HIGH" ;
    increment rule count of 'the request' ;
    create alert on 'the request' with rule "RULE_4_DORMANT_REACTIVATION" severity "HIGH" and description "Dormant account reactivated with deposit >= $5,000 USD" ;
```

## Design notes

- Root object `AMLRequest` bundles a `Transaction`, `Customer`, `Account` and a list of `Alert`s.
- Rules create alerts through a custom action: `create alert on 'the request' with rule "…" severity "HIGH" and description "…" ;`, and bump a counter with `increment rule count of 'the request' ;`.
- `escalation` (Fastpath) runs last: `'the request' has multiple rules triggered` (three or more, per the rule's alert text) sets the overall risk level to `"CRITICAL"` and creates an alert. The four detection packages run before it, each as its own Fastpath task.
- A XOM jar and compiled `bin/` folder are committed next to `src/`.

## File inventory

```
AMLDetection/.gitignore
AMLDetection/.ruleproject
AMLDetection/bom/aml-detection.b2xa
AMLDetection/bom/aml-detection.bom
AMLDetection/bom/aml-detection_en_US.voc
AMLDetection/deployment/AMLDetection.dep
AMLDetection/deployment/AMLDetectionOperation.dop
AMLDetection/rules/AMLDetectionParameters.var
AMLDetection/rules/aml-detection-ruleflow.rfl
AMLDetection/rules/account-monitoring/.rulepackage
AMLDetection/rules/account-monitoring/flag-dormant-account-large-deposit.brl
AMLDetection/rules/customer-risk-scoring/.rulepackage
AMLDetection/rules/customer-risk-scoring/flag-high-risk-customer-transaction.brl
AMLDetection/rules/customer-risk-scoring/require-manual-review-medium-risk.brl
AMLDetection/rules/escalation/.rulepackage
AMLDetection/rules/escalation/escalate-multiple-rules-triggered.brl
AMLDetection/rules/high-value-transactions/.rulepackage
AMLDetection/rules/high-value-transactions/flag-cumulative-24h-transactions.brl
AMLDetection/rules/high-value-transactions/flag-single-high-value-transaction.brl
AMLDetection/rules/jurisdiction-monitoring/.rulepackage
AMLDetection/rules/jurisdiction-monitoring/flag-first-cross-border-transaction.brl
AMLDetection/rules/jurisdiction-monitoring/flag-high-risk-jurisdiction.brl
AMLDetection/tests/AML Detection Suite.tstx
```

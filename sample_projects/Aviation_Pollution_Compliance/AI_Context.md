# AI_Context.md — Aviation Pollution Compliance

Part of the ODM examples in this repository. For format-level explanations (what each file type is, the syntax rules, the error table) read the root [AI_Context.md](../../AI_Context.md); this file describes only this project.

## Purpose

- Rule project folder: `AviationPollutionCompliance/` (name `AviationPollutionCompliance`); XOM Java project: `aviation-compliance-xom/`.
- Source policy used to generate it: <https://raw.githubusercontent.com/DecisionsDev/policy-corpus/refs/heads/main/air_transport/airplane_pollution_compliance.txt>

## Build status

Builds successfully (`BUILD SUCCESS`) with IBM Semeru JDK 21 and `rules-compiler.jar`, XOM compiled from `src/`.

## Decision interface

- Variable `request` of type `com.aviation.compliance.ComplianceRequest`, verbalized `the request` (rules write `'the request'`), direction `IN_OUT`.
- Operation `AviationPollutionComplianceOperation`: ruleset `Aviation_Pollution_Compliance_Ruleset`, ruleflow `aviation-compliance-ruleflow`.
- Deployment config: `Aviation_Pollution_Compliance.dep`, `dep` name `Aviation_Pollution_Compliance`, RuleApp `AviationPollutionCompliance`.

## XOM and BOM

Package `com.aviation.compliance`. Business classes and their members (from `bom/aviation-pollution-compliance.bom`):

- **Aircraft**: aircraftId, aircraftModel, certificationDate, ratedThrustKn, certifiedNoxGramsPerKn, certifiedCo2PerRpk, meetsGaea2025Standard, requiresRetrofit, retrofitDeadline, phaseOutDate; computed (`readonly`, `factory.ignore`): certifiedAfter2025
- **ComplianceRequest**: flight, aircraft, airlineOperator, overallViolations, overallMessages, overallComplianceStatus, totalPenaltyAmount; methods: addOverallMessage, addOverallViolation, addToPenalty
- **Flight**: aircraftId, flightNumber, departureAirport, arrivalAirport, flightDate, flightTimeHours, fuelType, fuelVolumeKg, co2EmissionsKg, noxEmissionsGrams, particulateMatterMg, safBlendPercentage, safCertified, safLifecycleReduction, apuUsed, fegpAvailable, passengerCount, distanceKm, violations, messages, complianceStatus; computed (`readonly`, `factory.ignore`): co2PerRpk, pmPerKgFuel, compliant; methods: addMessage, addViolation
- **Operator**: operatorId, operatorName, annualCo2EmissionsMetricTons, baselineEmissions2019_2020, offsetCreditsRequired, offsetCreditsPurchased, safCreditsEarned, violations, messages, penaltyAmount, routeRightsSuspended; computed (`readonly`, `factory.ignore`): excessEmissions, netOffsetObligation, offsetDeficit; methods: addMessage, addPenalty, addViolation

XOM sources: `src/com/aviation/compliance/Aircraft.java`, `src/com/aviation/compliance/ComplianceRequest.java`, `src/com/aviation/compliance/Flight.java`, `src/com/aviation/compliance/Operator.java`.

## Ruleflow (execution order)

| # | Rule package | Mode |
|---|---|---|
| 1 | monitoring | Fastpath |
| 2 | emissions-limits | Fastpath |
| 3 | fleet-compliance | Fastpath |
| 4 | saf-incentives | Fastpath |
| 5 | corsia | Fastpath |
| 6 | corsia-deficit | Fastpath |
| 7 | ground-operations | Fastpath |
| 8 | penalties | Fastpath |

Every task is Fastpath: each rule of a task is evaluated once at task entry, and rules that depend on each other sit in separate packages, in order.

## Rules by package

### `rules/monitoring/` — Rules for emissions monitoring validation
- `validate-flight-data.brl` (rule): validate-flight-data

### `rules/emissions-limits/` — Rules for emissions limits compliance
- `check-co2-per-rpk.brl` (rule): check-co2-per-rpk
- `check-nox-emissions.brl` (rule): check-nox-emissions
- `check-particulate-matter.brl` (rule): check-particulate-matter

### `rules/fleet-compliance/` — Rules for fleet compliance and aircraft certification
- `check-aircraft-certification.brl` (rule): check-aircraft-certification

### `rules/saf-incentives/` — Rules for Sustainable Aviation Fuel incentives
- `calculate-saf-credits.brl` (rule): calculate-saf-credits

### `rules/corsia/` — Rules for CORSIA carbon offsetting compliance
- `check-corsia-participation.brl` (rule): check-corsia-participation

### `rules/corsia-deficit/` — CORSIA offset deficit check, run after the participation rule
- `check-offset-deficit.brl` (rule): check-offset-deficit

### `rules/ground-operations/` — Rules for ground operations compliance
- `check-apu-usage.brl` (rule): check-apu-usage

### `rules/penalties/` — Rules for calculating penalties and determining compliance status
- `calculate-offset-penalty.brl` (rule): calculate-offset-penalty

## Representative rule

`rules/saf-incentives/calculate-saf-credits.brl` — the BAL inside `<definition><![CDATA[ … ]]>`:

```
if
    the flight of 'the request' is not null
    and the airline operator of 'the request' is not null
    and the SAF blend percentage of the flight of 'the request' is at least 10
    and the flight of 'the request' has certified SAF
    and the SAF lifecycle reduction percentage of the flight of 'the request' is at least 80
then
    set the SAF credits earned of the airline operator of 'the request' to ( the SAF credits earned of the airline operator of 'the request' + ( the fuel volume in kg of the flight of 'the request' * 2.5 ) ) ;
    add "Section 4.2: SAF credit earned - 2.5 kg CO2-eq per liter for lifecycle reduction >= 80%" to the messages of the flight of 'the request' ;
```

## Design notes

- Eight packages named after policy sections (`emissions-limits`, `corsia`, `penalties`, `saf-incentives`, …). Rule messages cite the policy section (e.g. `"Section 7.1: Penalty of $100 per metric ton …"`).
- The property `airlineOperator` replaces the natural but reserved name `operator`.
- `penalties/calculate-offset-penalty.brl` shows parenthesised arithmetic; every rule tests intermediate objects for `is not null` first.
- Every task is Fastpath. The CORSIA offset deficit check sits in its own `corsia-deficit` package after `corsia`, because it reads what the participation rule sets.

## File inventory

```
AviationPollutionCompliance/.ruleproject
AviationPollutionCompliance/bom/aviation-pollution-compliance.b2xa
AviationPollutionCompliance/bom/aviation-pollution-compliance.bom
AviationPollutionCompliance/bom/aviation-pollution-compliance_en_US.voc
AviationPollutionCompliance/deployment/AviationPollutionComplianceOperation.dop
AviationPollutionCompliance/deployment/Aviation_Pollution_Compliance.dep
AviationPollutionCompliance/rules/AviationPollutionComplianceParameters.var
AviationPollutionCompliance/rules/aviation-compliance-ruleflow.rfl
AviationPollutionCompliance/rules/corsia/.rulepackage
AviationPollutionCompliance/rules/corsia/check-corsia-participation.brl
AviationPollutionCompliance/rules/corsia-deficit/.rulepackage
AviationPollutionCompliance/rules/corsia-deficit/check-offset-deficit.brl
AviationPollutionCompliance/rules/emissions-limits/.rulepackage
AviationPollutionCompliance/rules/emissions-limits/check-co2-per-rpk.brl
AviationPollutionCompliance/rules/emissions-limits/check-nox-emissions.brl
AviationPollutionCompliance/rules/emissions-limits/check-particulate-matter.brl
AviationPollutionCompliance/rules/fleet-compliance/.rulepackage
AviationPollutionCompliance/rules/fleet-compliance/check-aircraft-certification.brl
AviationPollutionCompliance/rules/ground-operations/.rulepackage
AviationPollutionCompliance/rules/ground-operations/check-apu-usage.brl
AviationPollutionCompliance/rules/monitoring/.rulepackage
AviationPollutionCompliance/rules/monitoring/validate-flight-data.brl
AviationPollutionCompliance/rules/penalties/.rulepackage
AviationPollutionCompliance/rules/penalties/calculate-offset-penalty.brl
AviationPollutionCompliance/rules/saf-incentives/.rulepackage
AviationPollutionCompliance/rules/saf-incentives/calculate-saf-credits.brl
AviationPollutionCompliance/tests/Aviation Compliance Suite.tstx
```

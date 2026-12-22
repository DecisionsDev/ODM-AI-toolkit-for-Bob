<?xml version="1.0" encoding="UTF-8"?>
<com.ibm.rules.studio.model.validation:TestSuite xmi:version="2.0"
    xmlns:xmi="http://www.omg.org/XMI"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xmlns:com.ibm.rules.studio.model.validation="http://com.ibm.rules.studio/model/validation.ecore">
  <name>Cross-Border Fraud Detection Suite</name>
  <uuid>209e29d3-0985-4dac-8cc7-5ed0e3001c8d</uuid>
  <operationId>d038c2de-0d36-43a6-a685-d8ac3dae673e</operationId>
  <testCases>
    <name>APPROVE — low-risk EEA-to-EEA transaction, KYC complete, score &lt;= 30</name>
    <uuid>3ae8075f-8411-4a12-a371-7086f001d3b4</uuid>
    <dataProvider
        xsi:type="ilog.rules.studio.model.dt:CustomDataProvider"
        xmlns:ilog.rules.studio.model.dt="http://ilog.rules.studio/model/dt.ecore"
        className="ilog.rules.teststudio.se.CustomJsonDataProvider">
      <variableData>
        <name>transaction</name>
        <value><![CDATA[{"transactionId":"TXN-APPROVE-001","amount":120.0,"currency":"EUR","cardIssuingCountry":"FR","merchantCountryCode":"DE","merchantCategory":"RETAIL","merchantIsOffshore":false,"merchantIsOnGreyList":false,"merchantIsOnRegulatedWhitelist":true,"ipCountryCode":"DE","sanctionedCountry":false,"highRiskAmlJurisdiction":false,"exoticCurrency":false,"mandatoryReporting":false,"travelDeclared":false,"crossBorderTransactionCountLast24Hours":1.0,"totalCrossBorderAmountLast24Hours":120.0,"distinctCurrencyZonesLast24Hours":1.0,"customer":{"customerId":"CUST-001","residenceCountryCode":"FR","kycComplete":true,"hasVerifiedAddress":true,"hasIdDocument":true,"hasBusinessProfile":false,"riskTier":"STANDARD","knownTransactionCountries":["DE","ES","IT"],"travelNotifications":[]}}]]></value>
      </variableData>
    </dataProvider>
    <checks>
      <expression><![CDATA[the fraud decision of the transaction]]></expression>
      <value><![CDATA[APPROVE]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the decision reason code of the transaction]]></expression>
      <value><![CDATA[CBF-001-LOW-RISK-APPROVED]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the recommended action of the transaction]]></expression>
      <value><![CDATA[APPROVE_WITH_MONITORING]]></value>
    </checks>
  </testCases>
  <testCases>
    <name>BLOCK — sanctioned country (CBF-201 override regardless of score)</name>
    <uuid>ff02ed3a-606d-4520-9d64-f8ab2f9dae3a</uuid>
    <dataProvider
        xsi:type="ilog.rules.studio.model.dt:CustomDataProvider"
        xmlns:ilog.rules.studio.model.dt="http://ilog.rules.studio/model/dt.ecore"
        className="ilog.rules.teststudio.se.CustomJsonDataProvider">
      <variableData>
        <name>transaction</name>
        <value><![CDATA[{"transactionId":"TXN-BLOCK-SANCTION-001","amount":500.0,"currency":"USD","cardIssuingCountry":"US","merchantCountryCode":"IR","merchantCategory":"FINANCE","merchantIsOffshore":false,"merchantIsOnGreyList":false,"merchantIsOnRegulatedWhitelist":false,"ipCountryCode":"IR","sanctionedCountry":true,"highRiskAmlJurisdiction":true,"exoticCurrency":false,"mandatoryReporting":true,"travelDeclared":false,"crossBorderTransactionCountLast24Hours":1.0,"totalCrossBorderAmountLast24Hours":500.0,"distinctCurrencyZonesLast24Hours":1.0,"customer":{"customerId":"CUST-002","residenceCountryCode":"US","kycComplete":true,"hasVerifiedAddress":true,"hasIdDocument":true,"hasBusinessProfile":false,"riskTier":"STANDARD","knownTransactionCountries":[],"travelNotifications":[]}}]]></value>
      </variableData>
    </dataProvider>
    <checks>
      <expression><![CDATA[the fraud decision of the transaction]]></expression>
      <value><![CDATA[BLOCK]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the decision reason code of the transaction]]></expression>
      <value><![CDATA[CBF-201-SANCTIONED-JURISDICTION]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the recommended action of the transaction]]></expression>
      <value><![CDATA[BLOCK_AND_ESCALATE_TO_COMPLIANCE]]></value>
    </checks>
  </testCases>
  <testCases>
    <name>BLOCK — high composite score (&gt; 60), offshore merchant + exotic currency + AML jurisdiction</name>
    <uuid>527b7674-b46e-40ef-a203-033b23a49037</uuid>
    <dataProvider
        xsi:type="ilog.rules.studio.model.dt:CustomDataProvider"
        xmlns:ilog.rules.studio.model.dt="http://ilog.rules.studio/model/dt.ecore"
        className="ilog.rules.teststudio.se.CustomJsonDataProvider">
      <variableData>
        <name>transaction</name>
        <value><![CDATA[{"transactionId":"TXN-BLOCK-SCORE-001","amount":25000.0,"currency":"XOF","cardIssuingCountry":"FR","merchantCountryCode":"BJ","merchantCategory":"MONEY_SERVICES","merchantIsOffshore":true,"merchantIsOnGreyList":true,"merchantIsOnRegulatedWhitelist":false,"ipCountryCode":"NG","sanctionedCountry":false,"highRiskAmlJurisdiction":true,"exoticCurrency":true,"mandatoryReporting":true,"travelDeclared":false,"crossBorderTransactionCountLast24Hours":8.0,"totalCrossBorderAmountLast24Hours":80000.0,"distinctCurrencyZonesLast24Hours":4.0,"customer":{"customerId":"CUST-003","residenceCountryCode":"FR","kycComplete":false,"hasVerifiedAddress":false,"hasIdDocument":true,"hasBusinessProfile":false,"riskTier":"HIGH","knownTransactionCountries":[],"travelNotifications":[]}}]]></value>
      </variableData>
    </dataProvider>
    <checks>
      <expression><![CDATA[the fraud decision of the transaction]]></expression>
      <value><![CDATA[BLOCK]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the decision reason code of the transaction]]></expression>
      <value><![CDATA[CBF-202-HIGH-COMPOSITE-SCORE]]></value>
    </checks>
    <checks>
      <expression><![CDATA[the recommended action of the transaction]]></expression>
      <value><![CDATA[BLOCK_AND_INITIATE_EDD_SAR]]></value>
    </checks>
  </testCases>
  <testCases>
    <name>REVIEW — mid-range score (31-60), AML jurisdiction but KYC complete</name>
    <uuid>595c2dff-fc46-4aa0-8891-8831a1186a49</uuid>
    <dataProvider
        xsi:type="ilog.rules.studio.model.dt:CustomDataProvider"
        xmlns:ilog.rules.studio.model.dt="http://ilog.rules.studio/model/dt.ecore"
        className="ilog.rules.teststudio.se.CustomJsonDataProvider">
      <variableData>
        <name>transaction</name>
        <value><![CDATA[{"transactionId":"TXN-REVIEW-001","amount":3500.0,"currency":"USD","cardIssuingCountry":"US","merchantCountryCode":"MX","merchantCategory":"RETAIL","merchantIsOffshore":false,"merchantIsOnGreyList":false,"merchantIsOnRegulatedWhitelist":false,"ipCountryCode":"MX","sanctionedCountry":false,"highRiskAmlJurisdiction":true,"exoticCurrency":false,"mandatoryReporting":false,"travelDeclared":false,"crossBorderTransactionCountLast24Hours":3.0,"totalCrossBorderAmountLast24Hours":5000.0,"distinctCurrencyZonesLast24Hours":1.0,"customer":{"customerId":"CUST-004","residenceCountryCode":"US","kycComplete":true,"hasVerifiedAddress":true,"hasIdDocument":true,"hasBusinessProfile":false,"riskTier":"STANDARD","knownTransactionCountries":["MX"],"travelNotifications":[]}}]]></value>
      </variableData>
    </dataProvider>
    <checks>
      <expression><![CDATA[the fraud decision of the transaction]]></expression>
      <value><![CDATA[REVIEW]]></value>
    </checks>
  </testCases>
  <testCases>
    <name>BLOCK — KYC incomplete, high-value transaction</name>
    <uuid>19aa4f49-6c05-48c8-a8b8-7cb81294d934</uuid>
    <dataProvider
        xsi:type="ilog.rules.studio.model.dt:CustomDataProvider"
        xmlns:ilog.rules.studio.model.dt="http://ilog.rules.studio/model/dt.ecore"
        className="ilog.rules.teststudio.se.CustomJsonDataProvider">
      <variableData>
        <name>transaction</name>
        <value><![CDATA[{"transactionId":"TXN-BLOCK-KYC-001","amount":15000.0,"currency":"GBP","cardIssuingCountry":"GB","merchantCountryCode":"AE","merchantCategory":"JEWELLERY","merchantIsOffshore":false,"merchantIsOnGreyList":false,"merchantIsOnRegulatedWhitelist":false,"ipCountryCode":"AE","sanctionedCountry":false,"highRiskAmlJurisdiction":false,"exoticCurrency":false,"mandatoryReporting":true,"travelDeclared":false,"crossBorderTransactionCountLast24Hours":2.0,"totalCrossBorderAmountLast24Hours":15000.0,"distinctCurrencyZonesLast24Hours":1.0,"customer":{"customerId":"CUST-005","residenceCountryCode":"GB","kycComplete":false,"hasVerifiedAddress":false,"hasIdDocument":false,"hasBusinessProfile":false,"riskTier":"STANDARD","knownTransactionCountries":[],"travelNotifications":[]}}]]></value>
      </variableData>
    </dataProvider>
    <checks>
      <expression><![CDATA[the fraud decision of the transaction]]></expression>
      <value><![CDATA[BLOCK]]></value>
    </checks>
  </testCases>
</com.ibm.rules.studio.model.validation:TestSuite>

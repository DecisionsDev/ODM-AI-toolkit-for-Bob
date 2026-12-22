import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Tests of the odm CLI: pure helpers first, then subcommands run in-process on throw-away projects.
 * Run with `mvn -q test` (or `mvn -q package`, which runs them before writing odm.jar).
 * Subcommands that need the licensed rules compiler (build, run-tests) are not covered here.
 */
class OdmTest {

    /** Output and exit code of one in-process `odm ...` run; Fail becomes its exit code, like main() does. */
    record Result(int code, String out) {}

    static Result odm(String... argv) throws IOException {
        PrintStream old = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int rc;
        System.setOut(new PrintStream(buf, true, StandardCharsets.UTF_8));
        try {
            rc = Odm.run(argv);
        } catch (Odm.Fail f) {
            if (f.getMessage() != null) System.out.println(f.getMessage());
            rc = f.code;
        } finally {
            System.setOut(old);
        }
        return new Result(rc, buf.toString(StandardCharsets.UTF_8));
    }

    static Result init(Path dir, String name) throws IOException {
        return odm("init", "--name", name, "--xom", "demo-xom", "--base", "demo", "--package", "com.ex.demo",
                "--var", "request:Request", "--packages", "validation,pricing", "--dir", dir.toString());
    }

    static String read(Path p) throws IOException { return Files.readString(p, StandardCharsets.UTF_8); }

    // ------------------------------------------------------------------ helpers

    @Nested
    class Helpers {
        @Test
        void quoteAndUnquoteRoundTrip() {
            assertEquals("Loan%20Service.dop", Odm.quote("Loan Service.dop"));
            assertEquals("a/b_c.d-e~f", Odm.quote("a/b_c.d-e~f"));
            assertEquals("%C3%A9", Odm.quote("é"));
            for (String s : List.of("Loan Service", "é à", "100%", "a+b")) assertEquals(s, Odm.unquote(Odm.quote(s)));
            assertEquals("100%", Odm.unquote("100%"), "a lone % is kept");
            assertEquals("%zz", Odm.unquote("%zz"), "a bad escape is kept");
        }

        @Test
        void findAllReturnsEveryUuid() {
            String a = "0535a758-9a72-4f8c-a11d-0f6fca4c674b", b = "ffa0712c-9ab1-4bc7-9a0c-161015e03312";
            assertEquals(List.of(a, b), Odm.findAll(Odm.ANY_UUID, "x " + a + " y#" + b));
        }

        @Test
        void escapeXmlAndAttr() {
            assertEquals("a &amp;&lt;b&gt; \"", Odm.escapeXml("a &<b> \""));
            assertEquals("a &amp;&lt;b> &quot;", Odm.escapeAttr("a &<b> \""));
            assertEquals("", Odm.escapeXml(null));
        }

        @Test
        void parsePkgsIsFastpathOnly() {
            List<Odm.Pkg> pkgs = Odm.parsePkgs("validation, scoring:Fastpath");
            assertEquals(2, pkgs.size());
            assertEquals("scoring", pkgs.get(1).name());
            assertThrows(Odm.Fail.class, () -> Odm.parsePkgs("validation:RetePlus"));
            assertThrows(Odm.Fail.class, () -> Odm.parsePkgs("validation:Sequential"));
            assertThrows(Odm.Fail.class, () -> Odm.parsePkgs("validation,,pricing"));
        }

        @Test
        void renameInReplacesOnceAndOnlyWholeTokens() {
            assertEquals("../../LoanDemoTwo rules/LoanDemoTwoParameters.var LoanDemoTwoOperation",
                    Odm.renameIn("../../LoanDemo rules/LoanDemoParameters.var LoanDemoOperation", "LoanDemo", "LoanDemoTwo"));
            assertEquals("MyLoanDemo", Odm.renameIn("MyLoanDemo", "LoanDemo", "Other"), "a longer name that ends with it stays");
            assertEquals("New.dop New.dop", Odm.renameIn("Loan%20Service.dop Loan Service.dop", "Loan Service", "New"));
        }

        @Test
        void sccsFindsCycles() {
            Map<String, java.util.Set<String>> g = new LinkedHashMap<>();
            g.put("a", java.util.Set.of("b"));
            g.put("b", java.util.Set.of("a", "c"));
            g.put("c", java.util.Set.of());
            List<List<String>> out = Odm.sccs(List.of("a", "b", "c"), g);
            assertTrue(out.contains(List.of("a", "b")), out.toString());
            assertTrue(out.contains(List.of("c")), out.toString());
        }

        /** Every release of the ODM/JDK table, named as IBM names its jars: without and with an interim fix. */
        static Stream<String> odmVersions() {
            return Odm.ODM_JDK.keySet().stream().sorted().flatMap(mm -> Stream.of(mm + ".0.0", mm + ".0.0-IF001"));
        }

        /**
         * WEB-INF/lib of a DecisionRunner.war for ODM {@code v} (an excerpt: the jars run-tests needs, and neighbours),
         * named as IBM names them. The third-party versions are arbitrary: the selection must not depend on them either.
         */
        static List<String> decisionRunnerLib(String v) {
            return List.of(
                    "continuous-decision-improvement-core-" + v + ".jar", "continuous-decision-improvement-dvs-" + v + ".jar",
                    "continuous-decision-improvement-runtime-" + v + ".jar", "continuous-decision-improvement-tooling-" + v + ".jar",
                    "icu4j-77.1.jar", "jackson-annotations-2.22.jar", "jackson-core-2.22.4.jar", "jackson-databind-2.22.4.jar",
                    "jakarta.resource-api-2.1.0.jar", "javax.batch-api-ibm-1.0-patch5407.jar", "javax.inject-1.jar",
                    "jrules-engine-" + v + ".jar", "jrules-res-" + v + "-execution.jar", "jrules-res-manage-tools-" + v + ".jar",
                    "poi-5.4.1.jar", "slf4j-api-1.7.36.jar");
        }

        @ParameterizedTest
        @MethodSource("odmVersions")
        void selectDecisionRunnerJarsTakesTheTenRunTestsNeeds(String v) {
            List<String> picked = Odm.selectDecisionRunnerJars(decisionRunnerLib(v));
            assertEquals(10, picked.size(), picked.toString());
            assertTrue(picked.contains("jrules-res-" + v + "-execution.jar"));
            assertFalse(picked.contains("jrules-res-manage-tools-" + v + ".jar"), "only the execution jar of jrules-res");
            assertFalse(picked.contains("continuous-decision-improvement-dvs-" + v + ".jar"));
        }

        @Test
        void selectDecisionRunnerJarsNamesWhatIsMissing() {
            String v = odmVersions().findFirst().orElseThrow();
            List<String> lib = new java.util.ArrayList<>(decisionRunnerLib(v));
            lib.remove("jrules-engine-" + v + ".jar");
            lib.remove("jackson-core-2.22.4.jar");
            Odm.Fail f = assertThrows(Odm.Fail.class, () -> Odm.selectDecisionRunnerJars(lib));
            assertTrue(f.getMessage().contains("jrules-engine-"), f.getMessage());
            assertTrue(f.getMessage().contains("(3 jars)"), f.getMessage());
            assertTrue(f.getMessage().contains("--engine rules-compiler"), f.getMessage());
        }
    }

    // ------------------------------------------------------------------ BAL lint

    @Nested
    class Lint {
        @Test
        void cleanRuleHasNoWarnings() {
            assertEquals(List.of(), Odm.lintBal("if\n  the amount of 'the request' is more than 10\nthen\n  set the rate of 'the request' to 2 ;\n"));
        }

        @Test
        void flagsSymbolsAndBadPhrases() {
            assertTrue(has(Odm.lintBal("if the a of b >= 3 then set x to 1 ;"), "is at least"));
            assertTrue(has(Odm.lintBal("if the a of b is equal to \"X\" then set x to 1 ;"), "'is equal to'"));
            assertTrue(has(Odm.lintBal("if the a of b is in { \"X\" } then set x to 1 ;"), "is one of"));
            assertTrue(has(Odm.lintBal("if the a of b is not defined then set x to 1 ;"), "is not null"));
        }

        @Test
        void ignoresOperatorsInsideStrings() {
            assertEquals(List.of(), Odm.lintBal("if\n  the a of b is \"x >= y\"\nthen\n  set the c of b to \"<= 2\" ;\n"));
        }

        @Test
        void flagsMissingSemicolonElseOrAndPrint() {
            assertTrue(has(Odm.lintBal("if the a of b is 1 then set x to 1"), "must end with ';'"));
            assertTrue(has(Odm.lintBal("if the a of b is 1 then set x to 1 ; else set x to 2 ;"), "no 'else'"));
            assertTrue(has(Odm.lintBal("if the a of b is 1 or the c of b is 2 then set x to 1 ;"), "'or'"));
            assertTrue(has(Odm.lintBal("if the a of b is 1 then print \"x\" ;"), "'print'"));
        }

        boolean has(List<String> msgs, String part) {
            return msgs.stream().anyMatch(m -> m.contains(part));
        }
    }

    // ------------------------------------------------------------------ JSON

    @Nested
    class Json {
        @Test
        void parsesTestCases() {
            List<Map<String, Object>> cases = Odm.parseJsonArray(
                    "[{\"name\":\"a\\\"b\\u00e9\",\"n\":-12,\"d\":1.5e2,\"t\":true,\"z\":null,\"arr\":[\"x\",{}],\"o\":{}}]");
            Map<String, Object> c = cases.get(0);
            assertEquals("a\"bé", c.get("name"));
            assertEquals(-12L, c.get("n"));
            assertEquals(150.0, c.get("d"));
            assertEquals(Boolean.TRUE, c.get("t"));
            assertTrue(c.containsKey("z") && c.get("z") == null);
            assertEquals(List.of("x", Map.of()), c.get("arr"));
        }

        @Test
        void serializesBackToTheSameValue() {
            String json = "[{\"s\":\"tab\\there \\\"q\\\" \\\\ \\u0001\",\"n\":3,\"l\":[1,2.5,false,null],\"o\":{\"k\":\"v\"}}]";
            List<Map<String, Object>> once = Odm.parseJsonArray(json);
            String back = "[" + Odm.toJsonValue(once.get(0)) + "]";
            assertEquals(once, Odm.parseJsonArray(back));
        }

        @Test
        void rejectsBadJson() {
            for (String bad : List.of("{}", "[", "[{\"a\":}]", "[{\"a\" 1}]", "[\"abc]", "[1 2]", "[tru]", "[\"\\u12\"]")) {
                assertThrows(Odm.Fail.class, () -> Odm.parseJsonArray(bad), bad);
            }
        }
    }

    // ------------------------------------------------------------------ arguments

    @Nested
    class Arguments {
        @Test
        void defaultsRequiredAndRepeat() {
            Odm.Args a = Odm.Args.parse(Odm.INIT, new String[]{"--name", "X", "--xom", "x", "--base", "x", "--package", "p",
                    "--var", "a:A", "--var=b:B", "--packages", "v"});
            assertEquals("en_US", a.get("locale"));
            assertEquals(List.of("a:A", "b:B"), a.all("var"));
            assertFalse(a.flag("force"));
        }

        @Test
        void errorsExitWith2() throws IOException {
            assertEquals(2, odm("check").code(), "missing positional");
            assertEquals(2, odm("check", "a", "b").code(), "extra positional");
            assertEquals(2, odm("check", "a", "--bogus").code(), "unknown option");
            assertEquals(2, odm("check", "a", "--no-lint=1").code(), "flag with a value");
            assertEquals(2, odm("nope").code(), "unknown subcommand");
            assertEquals(0, odm("check", "-h").code(), "help");
            assertTrue(odm("--version").out().contains(Odm.VERSION));
        }
    }

    // ------------------------------------------------------------------ subcommands on a new project

    @Nested
    class Cli {
        @TempDir Path dir;

        /** The newest release of the ODM/JDK table: the install must read it from the engine jar, never assume one. */
        static final String FAKE_ODM_VERSION = Odm.ODM_JDK.keySet().stream().max(java.util.Comparator.naturalOrder()).orElseThrow() + ".0.0";

        /** A DecisionRunner.war holding empty jars named as IBM names them (no IBM content); only the engine jar has a manifest version. */
        Path fakeDecisionRunnerWar() throws IOException {
            Path war = dir.resolve("DecisionRunner.war");
            try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(Files.newOutputStream(war))) {
                for (String n : Helpers.decisionRunnerLib(FAKE_ODM_VERSION)) {
                    z.putNextEntry(new java.util.zip.ZipEntry("WEB-INF/lib/" + n));
                    ByteArrayOutputStream jar = new ByteArrayOutputStream();
                    java.util.jar.Manifest mf = new java.util.jar.Manifest();
                    mf.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
                    if (n.startsWith("jrules-engine-")) mf.getMainAttributes().put(java.util.jar.Attributes.Name.IMPLEMENTATION_VERSION, FAKE_ODM_VERSION);
                    new java.util.jar.JarOutputStream(jar, mf).close();
                    z.write(jar.toByteArray());
                    z.closeEntry();
                }
            }
            return war;
        }

        @Test
        void decisionRunnerInstallsNothingUntilTheLicenseIsAccepted() throws IOException {
            assumeTrue(!"accept".equalsIgnoreCase(System.getenv("LICENSE")), "LICENSE=accept is set in this environment");
            Path war = fakeDecisionRunnerWar(), root = dir.resolve("project");
            Result r = odm("decision-runner", "--dir", root.toString(), "--war", war.toString());
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("IBM-licensed"), r.out());
            assertTrue(r.out().contains("Nothing was installed"), r.out());
            assertTrue(r.out().contains("--accept-license"), r.out());
            assertFalse(Files.exists(root.resolve("buildcommand/decision-runner")), "no jar before the license is accepted");
        }

        @Test
        void decisionRunnerInstallsTheJarsOnceTheLicenseIsAccepted() throws IOException {
            Path war = fakeDecisionRunnerWar(), root = dir.resolve("project"), dest = root.resolve("buildcommand/decision-runner");
            Result r = odm("decision-runner", "--dir", root.toString(), "--war", war.toString(), "--accept-license");
            assertEquals(0, r.code(), r.out());
            try (Stream<Path> s = Files.list(dest)) {
                assertEquals(10, s.filter(p -> p.toString().endsWith(".jar")).count());
            }
            String record = read(dest.resolve("LICENSE-ACCEPTED.txt"));
            assertTrue(record.contains("--accept-license") && record.contains(war.toString()), record);
            Result again = odm("decision-runner", "--dir", root.toString(), "--war", war.toString());
            assertEquals(0, again.code(), again.out());
            assertTrue(again.out().contains("already installed"), again.out());
            assertTrue(again.out().contains("(ODM " + FAKE_ODM_VERSION + ";"), "version read from the engine jar: " + again.out());
        }

        @Test
        void initGivesAProjectThatChecks() throws IOException {
            assertEquals(0, init(dir, "LoanDemo").code());
            Path rp = dir.resolve("LoanDemo");
            for (String f : List.of(".ruleproject", ".project", "bom/demo.bom", "bom/demo_en_US.voc", "rules/main-ruleflow.rfl",
                    "rules/LoanDemoParameters.var", "deployment/LoanDemoOperation.dop", "deployment/LoanDemo.dep",
                    "rules/validation/.rulepackage", "rules/pricing/.rulepackage")) {
                assertTrue(Files.exists(rp.resolve(f)), f);
            }
            assertTrue(read(rp.resolve("rules/main-ruleflow.rfl")).contains("ExecutionMode=\"Fastpath\""));
            Result check = odm("check", rp.toString());
            assertEquals(0, check.code(), check.out());
            assertTrue(check.out().contains("0 error(s)"), check.out());
        }

        @Test
        void initRefusesBadNamesAndModes() throws IOException {
            assertEquals(1, init(dir, "Loan Demo").code());
            assertEquals(1, odm("init", "--name", "X", "--xom", "x", "--base", "x", "--package", "p", "--var", "r:R",
                    "--packages", "a:RetePlus", "--dir", dir.toString()).code());
        }

        @Test
        void ruleWritesABrlAndLints() throws IOException {
            init(dir, "LoanDemo");
            Path rp = dir.resolve("LoanDemo"), bal = dir.resolve("r.bal");
            Files.writeString(bal, "if\n  the amount of 'the request' >= 10\nthen\n  set the rate of 'the request' to 2 ;\n");
            Result r = odm("rule", rp.toString(), "newpkg", "Check Amount!", "--file", bal.toString());
            assertEquals(0, r.code(), r.out());
            Path brl = rp.resolve("rules/newpkg/check-amount.brl");
            assertTrue(Files.exists(brl));
            assertTrue(Files.exists(rp.resolve("rules/newpkg/.rulepackage")));
            assertTrue(read(brl).contains("<![CDATA[if"), read(brl));
            assertTrue(r.out().contains("lint: use 'is at least"), r.out());
            assertTrue(r.out().contains("new package 'newpkg'"), r.out());
        }

        @Test
        void checkFindsABrokenUuidLink() throws IOException {
            init(dir, "LoanDemo");
            Path dop = dir.resolve("LoanDemo/deployment/LoanDemoOperation.dop");
            String t = read(dop);
            Files.writeString(dop, Pattern.compile("(rules/LoanDemoParameters\\.var#)[0-9a-f-]{36}").matcher(t)
                    .replaceFirst("$100000000-0000-0000-0000-000000000000"));
            Result check = odm("check", dir.resolve("LoanDemo").toString());
            assertEquals(1, check.code(), check.out());
            assertTrue(check.out().contains("does not match"), check.out());
        }

        @Test
        void renameToANameThatContainsTheOldOne() throws IOException {
            init(dir, "LoanDemo");
            Result r = odm("fix", dir.resolve("LoanDemo").toString(), "--rename", "LoanDemoTwo");
            assertEquals(0, r.code(), r.out());
            Path rp = dir.resolve("LoanDemoTwo");
            assertFalse(Files.exists(dir.resolve("LoanDemo")));
            assertTrue(Files.exists(rp.resolve("deployment/LoanDemoTwoOperation.dop")));
            assertTrue(Files.exists(rp.resolve("deployment/LoanDemoTwo.dep")));
            assertTrue(Files.exists(rp.resolve("rules/LoanDemoTwoParameters.var")));
            try (Stream<Path> s = Files.walk(rp)) {
                for (Path f : s.filter(Files::isRegularFile).toList()) assertFalse(read(f).contains("LoanDemoTwoTwo"), f.toString());
            }
            String props = read(dir.resolve("LoanDemo.properties"));
            assertTrue(props.contains("project = LoanDemoTwo\n"), props);
            assertTrue(props.contains("output = LoanDemoTwo/output\n"), props);
            assertTrue(props.contains("dep = LoanDemoTwo\n"), props);
            Result check = odm("check", rp.toString());
            assertEquals(0, check.code(), check.out());
        }

        @Test
        void renameRefusesAnExistingTarget() throws IOException {
            init(dir, "LoanDemo");
            Files.createDirectories(dir.resolve("Other"));
            assertEquals(1, odm("fix", dir.resolve("LoanDemo").toString(), "--rename", "Other").code());
            assertTrue(Files.exists(dir.resolve("LoanDemo/.ruleproject")), "nothing moved");
        }

        @Test
        void newUuidsKeepTheProjectConsistent() throws IOException {
            init(dir, "LoanDemo");
            Path rp = dir.resolve("LoanDemo");
            String before = read(rp.resolve(".ruleproject"));
            assertEquals(0, odm("fix", rp.toString(), "--new-uuids").code());
            assertFalse(before.equals(read(rp.resolve(".ruleproject"))));
            assertEquals(0, odm("check", rp.toString()).code());
        }

        @Test
        void fixRemovesTargetsAndSetsFastpath() throws IOException {
            init(dir, "LoanDemo");
            Path rp = dir.resolve("LoanDemo"), dep = rp.resolve("deployment/LoanDemo.dep"), rfl = rp.resolve("rules/main-ruleflow.rfl");
            Files.writeString(dep, read(dep).replace("</name>", "</name>\n  <targets href=\"x\"/>"));
            Files.writeString(rfl, read(rfl).replace("ExecutionMode=\"Fastpath\"", "ExecutionMode=\"RetePlus\""));
            Result check = odm("check", rp.toString());
            assertTrue(check.out().contains("RetePlus") || check.out().contains("Fastpath"), check.out());
            assertEquals(0, odm("fix", rp.toString(), "--fastpath").code());
            assertFalse(read(dep).contains("<targets"));
            assertFalse(read(rfl).contains("RetePlus"));
        }

        @Test
        void ruleflowRewritesTasksAndKeepsTheUuid() throws IOException {
            init(dir, "LoanDemo");
            Path rp = dir.resolve("LoanDemo"), rfl = rp.resolve("rules/main-ruleflow.rfl");
            String uuid = Odm.group(Odm.UUID_TAG, read(rfl), 1);
            Result r = odm("ruleflow", rp.toString(), "--packages", "pricing,validation");
            assertEquals(0, r.code(), r.out());
            String t = read(rfl);
            assertEquals(uuid, Odm.group(Odm.UUID_TAG, t, 1));
            assertTrue(t.indexOf("pricing") < t.indexOf("validation"), t);
            assertEquals(1, odm("ruleflow", rp.toString(), "--packages", "pricing:RetePlus").code());
        }
    }

    // ------------------------------------------------------------------ subcommands on a sample project

    /** Copies of sample_projects/Loan_Compliance_Service (skipped when the samples are not next to the skill). */
    @Nested
    class Sample {
        static final Path LOAN = Paths.get("../../../sample_projects/Loan_Compliance_Service").toAbsolutePath().normalize();
        @TempDir Path dir;

        Path copy() throws IOException {
            assumeTrue(Files.isDirectory(LOAN.resolve("LoanComplianceService")), "sample project not found: " + LOAN);
            try (Stream<Path> s = Files.walk(LOAN)) {
                for (Path p : s.toList()) {
                    String rel = LOAN.relativize(p).toString();
                    if (rel.contains("output") || rel.endsWith(".zip")) continue;
                    Path to = dir.resolve(rel);
                    if (Files.isDirectory(p)) Files.createDirectories(to); else Files.copy(p, to);
                }
            }
            return dir.resolve("LoanComplianceService");
        }

        @Test
        void sampleChecksClean() throws IOException {
            Result r = odm("check", copy().toString());
            assertEquals(0, r.code(), r.out());
        }

        @Test
        void depsAgreesWithTheRuleflow() throws IOException {
            Result r = odm("deps", copy().toString());
            assertEquals(0, r.code(), r.out());
            assertTrue(r.out().contains("initialization"), r.out());
        }

        @Test
        void testGeneratesASuiteAndKeepsItsUuid() throws IOException {
            Path rp = copy(), cases = dir.resolve("loan-compliance-test-cases.json");
            Result r = odm("test", rp.toString(), "Demo Suite", "--cases", cases.toString());
            assertEquals(0, r.code(), r.out());
            Path tstx = rp.resolve("tests/Demo Suite.tstx"), tst = rp.resolve(".validation/Demo Suite.tst");
            String x = read(tstx);
            assertTrue(x.contains("<scenarioSuiteFormat"), x);
            assertTrue(x.contains("operator=\"Equals\""), x);
            assertTrue(x.contains(Odm.TEST_READER_CLASS), x);
            String uuid = Odm.group(Odm.UUID_TAG, read(tst), 1);

            assertEquals(1, odm("test", rp.toString(), "Demo Suite", "--cases", cases.toString()).code(), "exists without --force");
            assertEquals(0, odm("test", rp.toString(), "Demo Suite", "--cases", cases.toString(), "--force").code());
            assertEquals(uuid, Odm.group(Odm.UUID_TAG, read(tst), 1), "--force keeps the suite UUID");
        }

        @Test
        void testRewritesOperatorAliasesAndRejectsUnknownOnes() throws IOException {
            Path rp = copy(), cases = dir.resolve("c.json");
            Files.writeString(cases, "[{\"name\":\"a\",\"input\":{\"request\":{}},\"checks\":[{\"expression\":\"request.eligible\",\"value\":true,\"operator\":\"NotEquals\"}]}]");
            Result r = odm("test", rp.toString(), "Alias", "--cases", cases.toString());
            assertEquals(0, r.code(), r.out());
            assertTrue(read(rp.resolve("tests/Alias.tstx")).contains("operator=\"DoesNotEqual\""));

            Files.writeString(cases, "[{\"name\":\"a\",\"input\":{\"request\":{}},\"checks\":[{\"expression\":\"request.eligible\",\"value\":true,\"operator\":\"Bogus\"}]}]");
            Result bad = odm("test", rp.toString(), "Bad", "--cases", cases.toString());
            assertEquals(1, bad.code());
            assertTrue(bad.out().contains("unknown operator 'Bogus'"), bad.out());
            assertFalse(Files.exists(rp.resolve("tests/Bad.tstx")), "nothing written on error");
        }

        @Test
        void testRejectsUnknownVariablesAndExpressions() throws IOException {
            Path rp = copy(), cases = dir.resolve("c.json");
            Files.writeString(cases, "[{\"name\":\"a\",\"input\":{\"nope\":{}},\"checks\":[{\"expression\":\"request.noSuchField\",\"value\":1}]}]");
            Result r = odm("test", rp.toString(), "Bad", "--cases", cases.toString());
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("'nope' is not a ruleset variable"), r.out());
        }
    }
}

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the test feature: `odm test` (suite generation) is in OdmTest; here are
 *   - the comparison logic of LocalTestRunner (compiled from its source),
 *   - `odm run-tests` end to end on a copy of the Loan sample (build, all checks pass, then a broken expectation fails),
 *     on the rules compiler's engine and on the Decision Runner runtime (skipped when `odm decision-runner` has not run),
 *   - `odm export` shipping JsonScenarioReader in the XOM library, for Decision Center.
 * Everything here needs the licensed rules compiler at <repo>/buildcommand/rules-compiler/rules-compiler.jar (or
 * $ODM_RULES_COMPILER) and is skipped without it. JsonScenarioReader itself only runs inside Decision Center
 * (it needs com.ibm.rules.cdi.*), so it is checked as shipped, not executed.
 */
class TestFeatureTest {

    static final Path SKILL = Paths.get("..").toAbsolutePath().normalize();
    static final Path LOAN = Paths.get("../../../sample_projects/Loan_Compliance_Service").toAbsolutePath().normalize();

    static Path compiler() {
        String env = System.getenv("ODM_RULES_COMPILER");
        Path p = env != null ? Paths.get(env) : Paths.get("../../../buildcommand/rules-compiler/rules-compiler.jar").toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(p), "rules compiler not found (" + p + "): install it with `odm compiler`");
        return p;
    }

    /** The Decision Runner runtime installed by `odm decision-runner` ($ODM_DECISION_RUNNER, else <repo>/buildcommand/decision-runner). */
    static Path decisionRunner() throws IOException {
        String env = System.getenv("ODM_DECISION_RUNNER");
        Path p = env != null ? Paths.get(env) : Paths.get("../../../buildcommand/decision-runner").toAbsolutePath().normalize();
        assumeTrue(Odm.decisionRunnerEngine(p) != null, "Decision Runner runtime not found (" + p + "): install it with `odm decision-runner`");
        return p;
    }

    // ------------------------------------------------------------------ LocalTestRunner logic

    /** LocalTestRunner compiled from its source against rules-compiler.jar, its static methods called by reflection. */
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class Runner {
        Class<?> runner;

        @BeforeAll
        void compile(@TempDir Path out) throws Exception {
            Path jar = compiler();
            Path src = SKILL.resolve("assets/test-runner/src/odm/toolkit/testing/LocalTestRunner.java");
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            int rc = javac.run(null, null, null, "--release", "17", "-nowarn", "-cp", jar.toString(), "-d", out.toString(), src.toString());
            assertEquals(0, rc, "LocalTestRunner.java does not compile");
            URLClassLoader cl = new URLClassLoader(new URL[] { out.toUri().toURL(), jar.toUri().toURL() }, getClass().getClassLoader());
            runner = cl.loadClass("odm.toolkit.testing.LocalTestRunner");
        }

        Object call(String name, Object... args) throws Exception {
            for (Method m : runner.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                    m.setAccessible(true);
                    try {
                        return m.invoke(null, args);
                    } catch (InvocationTargetException e) {
                        if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
                        throw e;
                    }
                }
            }
            throw new NoSuchMethodException(name);
        }

        boolean check(String op, Object actual, Object expected) throws Exception {
            return (Boolean) call("check", op, actual, expected);
        }

        @Test
        void equalsComparesNumbersToTwoDecimals() throws Exception {
            assertTrue(check("Equals", 10.5, 10.5));
            assertTrue(check("Equals", 10.5f, 10.50));
            assertTrue(check("Equals", 3, 3.0));
            assertTrue(check("Equals", 10.504, 10.5), "rounded to 2 decimals");
            assertFalse(check("Equals", 10.51, 10.5));
            assertTrue(check("Equals", new java.math.BigDecimal("7.10"), "7.1"), "numeric text is a number");
        }

        @Test
        void equalsOnTextBooleansEnumsAndNull() throws Exception {
            assertTrue(check("Equals", "APPROVED", "APPROVED"));
            assertFalse(check("Equals", "APPROVED", "approved"));
            assertTrue(check("Equals", true, true));
            assertTrue(check("Equals", Boolean.FALSE, "false"));
            assertTrue(check("Equals", java.time.DayOfWeek.MONDAY, "MONDAY"), "enums compare by their text");
            assertTrue(check("Equals", null, null));
            assertFalse(check("Equals", null, "x"));
        }

        @Test
        void doesNotEqualAndItsOldAlias() throws Exception {
            assertTrue(check("DoesNotEqual", "A", "B"));
            assertFalse(check("DoesNotEqual", 1, 1.0));
            assertTrue(check("NotEquals", "A", "B"), "suites generated before the Decision Center names still run");
        }

        @Test
        void orderingOperators() throws Exception {
            assertTrue(check("IsGreaterThan", 700, 650));
            assertFalse(check("IsGreaterThan", 650, 650));
            assertTrue(check("IsGreaterThanOrEquals", 650, 650.0));
            assertTrue(check("IsLessThan", 0.35, 0.4));
            assertTrue(check("IsLessThanOrEquals", 0.4, "0.40"));
            assertThrows(IllegalArgumentException.class, () -> check("IsLessThan", null, 1));
        }

        @Test
        void collectionOperators() throws Exception {
            List<String> l = List.of("a", "b", "c");
            assertTrue(check("EqualsOrdered", l, List.of("a", "b", "c")));
            assertFalse(check("EqualsOrdered", l, List.of("c", "b", "a")));
            assertTrue(check("EqualsUnordered", l, List.of("c", "a", "b")));
            assertFalse(check("EqualsUnordered", l, List.of("a", "b")));
            assertFalse(check("EqualsUnordered", List.of("a", "a"), List.of("a", "b")), "duplicates count");
            assertTrue(check("Contains", l, "b"));
            assertTrue(check("Contains", l, List.of("a", "c")), "every expected item");
            assertFalse(check("Contains", l, List.of("a", "z")));
            assertTrue(check("Contains", "Age requirement not met", "requirement"), "text contains text");
            assertTrue(check("DoesNotContain", l, "z"));
            assertTrue(check("DoesNotContain", null, "z"), "a null value contains nothing");
        }

        @Test
        void unknownOperatorIsAnError() {
            assertThrows(IllegalArgumentException.class, () -> check("IsBetweenII", 1, 2));
        }

        @Test
        void navigateFollowsGettersAndIsGetters() throws Exception {
            Map<String, Object> values = Map.of("t", new Thread("worker"), "o", new Object());
            assertEquals("worker", call("navigate", values, "t.name"));
            assertEquals(Boolean.FALSE, call("navigate", values, "t.daemon"), "isX() getter");
            assertThrows(IllegalArgumentException.class, () -> call("navigate", values, "nope.x"));
            assertThrows(IllegalArgumentException.class, () -> call("navigate", values, "o.noSuchThing"));
        }

        @Test
        void htmlEscaping() throws Exception {
            assertEquals("&lt;b&gt; &amp; &quot;x&quot;", call("esc", "<b> & \"x\""));
            assertEquals("", call("esc", (Object) null));
        }
    }

    // ------------------------------------------------------------------ run-tests and export on the Loan sample

    @Nested
    class EndToEnd {
        @TempDir Path dir;

        Path copyLoan() throws IOException {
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

        /** Copies the sample, compiles its XOM and builds its RuleApp. */
        Path built() throws IOException {
            Path jar = compiler();
            copyLoan();
            Path props = dir.resolve("LoanCompliance.properties");
            OdmTest.Result xom = OdmTest.odm("xom", dir.resolve("loan-compliance-xom").toString(), "--jar", jar.toString());
            assertEquals(0, xom.code(), xom.out());
            OdmTest.Result build = OdmTest.odm("build", props.toString(), "--jar", jar.toString());
            assertEquals(0, build.code(), build.out());
            return props;
        }

        @Test
        void runTestsPassesThenCatchesAWrongExpectation() throws IOException {
            Path props = built(), jar = compiler(), report = dir.resolve("report.html");
            OdmTest.Result ok = OdmTest.odm("run-tests", props.toString(), "--jar", jar.toString(), "--html", report.toString());
            assertEquals(0, ok.code(), ok.out());
            assertTrue(ok.out().contains(" 0 failed, 0 error(s)"), ok.out());
            String html = Files.readString(report);
            assertTrue(html.contains("class=\"verdict pass\""), "report verdict");

            // Expect 11.0 where the rules set 10.5: regenerate the suite (no rebuild needed: tests/ is not compiled)
            Path rp = dir.resolve("LoanComplianceService"), cases = dir.resolve("loan-compliance-test-cases.json");
            Files.writeString(cases, Files.readString(cases).replaceFirst("\"value\": 10\\.5", "\"value\": 11.0"));
            OdmTest.Result gen = OdmTest.odm("test", rp.toString(), "Loan Compliance Suite", "--cases", cases.toString(), "--force");
            assertEquals(0, gen.code(), gen.out());
            OdmTest.Result ko = OdmTest.odm("run-tests", props.toString(), "--jar", jar.toString(), "--html", report.toString());
            assertEquals(1, ko.code(), ko.out());
            assertTrue(ko.out().contains("1 failed"), ko.out());
            assertTrue(ko.out().contains("(actual: 10.5"), ko.out());
            html = Files.readString(report);
            assertTrue(html.contains("class=\"verdict fail\""), "report verdict");
        }

        @Test
        void runTestsOnTheDecisionRunnerRuntime() throws IOException {
            Path dr = decisionRunner();
            Path props = built(), report = dir.resolve("report.html");
            OdmTest.Result ok = OdmTest.odm("run-tests", props.toString(), "--engine", "decision-runner",
                    "--decision-runner", dr.toString(), "--html", report.toString());
            assertEquals(0, ok.code(), ok.out());
            assertTrue(ok.out().contains("Decision Runner runtime ODM"), ok.out());
            assertTrue(ok.out().contains(" 0 failed, 0 error(s)"), ok.out());
            assertTrue(Files.readString(report).contains("Decision Runner J2SE runtime"), "report names the runtime");

            Path rp = dir.resolve("LoanComplianceService"), cases = dir.resolve("loan-compliance-test-cases.json");
            Files.writeString(cases, Files.readString(cases).replaceFirst("\"value\": 10\\.5", "\"value\": 11.0"));
            OdmTest.Result gen = OdmTest.odm("test", rp.toString(), "Loan Compliance Suite", "--cases", cases.toString(), "--force");
            assertEquals(0, gen.code(), gen.out());
            OdmTest.Result ko = OdmTest.odm("run-tests", props.toString(), "--engine", "decision-runner",
                    "--decision-runner", dr.toString(), "--html", report.toString());
            assertEquals(1, ko.code(), ko.out());
            assertTrue(ko.out().contains("1 failed"), ko.out());
            assertTrue(ko.out().contains("(actual: 10.5"), ko.out());
            try (Stream<Path> s = Files.list(dir)) {
                assertTrue(s.noneMatch(p -> p.getFileName().toString().equals("target")), "the XU repository stays in the scratch directory");
            }
        }

        @Test
        void runTestsAsksToInstallAMissingDecisionRunner() throws IOException {
            Path props = built();
            OdmTest.Result r = OdmTest.odm("run-tests", props.toString(), "--engine", "decision-runner",
                    "--decision-runner", dir.resolve("none").toString());
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("decision-runner --dir"), r.out());
        }

        @Test
        void runTestsRefusesAStaleBuild() throws IOException {
            Path props = built(), jar = compiler();
            Path rule = dir.resolve("LoanComplianceService/rules/validation/check-age.brl");
            Files.writeString(rule, Files.readString(rule)); // newer than the RuleApp
            rule.toFile().setLastModified(System.currentTimeMillis() + 5000);
            OdmTest.Result r = OdmTest.odm("run-tests", props.toString(), "--jar", jar.toString());
            assertEquals(1, r.code(), r.out());
            assertTrue(r.out().contains("is older than the rule project"), r.out());
        }

        @Test
        void runTestsNeedsABuildAndASuite() throws IOException {
            Path jar = compiler();
            copyLoan();
            Path props = dir.resolve("LoanCompliance.properties");
            OdmTest.Result noBuild = OdmTest.odm("run-tests", props.toString(), "--jar", jar.toString());
            assertEquals(1, noBuild.code());
            assertTrue(noBuild.out().contains("run `odm build"), noBuild.out());
            OdmTest.Result noSuite = OdmTest.odm("run-tests", props.toString(), "--suite", "Nope", "--jar", jar.toString());
            assertEquals(1, noSuite.code());
            assertTrue(noSuite.out().contains("suite not found"), noSuite.out());
        }

        @Test
        void exportShipsTheTestReaderAndTheSuite() throws IOException {
            compiler();
            Path rp = copyLoan();
            OdmTest.Result xom = OdmTest.odm("xom", dir.resolve("loan-compliance-xom").toString(), "--jar", compiler().toString());
            assertEquals(0, xom.code(), xom.out());
            Path zip = dir.resolve("out.zip");
            OdmTest.Result r = OdmTest.odm("export", rp.toString(), "--out", zip.toString());
            assertEquals(0, r.code(), r.out());
            assertTrue(r.out().contains("adding the test reader"), r.out());

            List<String> names = new ArrayList<>();
            byte[] xomLib = null;
            try (ZipFile z = new ZipFile(zip.toFile())) {
                for (ZipEntry e : java.util.Collections.list(z.entries())) {
                    names.add(e.getName());
                    if (e.getName().endsWith("resources/xom-libraries/loan-compliance-xom.zip")) xomLib = z.getInputStream(e).readAllBytes();
                }
            }
            // The suite travels in .validation/*.tst (it embeds the .tstx); tests/ itself is not exported
            assertTrue(names.contains("LoanComplianceService/.validation/Loan Compliance Suite.tst"), names.toString());
            assertFalse(names.stream().anyMatch(n -> n.startsWith("LoanComplianceService/tests/")), names.toString());
            assertTrue(xomLib != null, "no XOM library in " + names);
            assertTrue(nestedNames(xomLib).stream().anyMatch(n -> n.contains("JsonScenarioReader")),
                    "test reader not in the XOM library: " + nestedNames(xomLib));
        }

        /** Entry names of a zip, and of the jars inside it. */
        List<String> nestedNames(byte[] zip) throws IOException {
            List<String> out = new ArrayList<>();
            try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    out.add(e.getName());
                    if (e.getName().endsWith(".jar")) for (String n : nestedNames(z.readAllBytes())) out.add(e.getName() + "!/" + n);
                }
            }
            return out;
        }
    }

    // ------------------------------------------------------------------ shipped jars

    @Test
    void shippedJarsHoldTheirClasses() throws IOException {
        for (String[] j : new String[][] {
                { "assets/test-runner/odm-test-runner.jar", "odm/toolkit/testing/LocalTestRunner.class" },
                { "assets/test-reader/odm-json-reader.jar", "odm/toolkit/testing/JsonScenarioReader.class" } }) {
            Path jar = SKILL.resolve(j[0]);
            assertTrue(Files.isRegularFile(jar), jar.toString());
            try (ZipFile z = new ZipFile(jar.toFile())) {
                assertTrue(z.getEntry(j[1]) != null, j[0] + " has no " + j[1]);
            }
        }
        assertTrue(new String(Files.readAllBytes(SKILL.resolve("SKILL.md")), StandardCharsets.UTF_8).length() > 0);
    }
}

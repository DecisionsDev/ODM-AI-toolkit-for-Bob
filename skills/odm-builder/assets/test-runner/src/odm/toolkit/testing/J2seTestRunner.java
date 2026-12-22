package odm.toolkit.testing;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ibm.rules.cdi.core.RuntimeError;
import com.ibm.rules.cdi.core.Test;
import com.ibm.rules.cdi.runtime.res.RESService;

import ilog.rules.res.model.IlrEngineType;
import ilog.rules.res.model.IlrRESRulesetArchive;
import ilog.rules.res.model.IlrRESRulesetArchiveFactory;
import ilog.rules.res.session.IlrSessionResponse;
import ilog.rules.res.session.impl.IlrStatefulSessionBase;

/**
 * Runs `odm test` suites (.tstx) on the runtime Decision Center tests run on: the Decision Runner jars of the ODM
 * image (installed by `odm decision-runner`), not the engine of rules-compiler.jar. Started by `odm run-tests`.
 *
 *  - The scenarios are built by JsonScenarioReader, the reader Decision Center runs for these suites.
 *  - The ruleset archive is deployed with Decision Runner's own RESService in J2SE mode (embedded XU, no server),
 *    and each scenario runs in an IlrStatefulSessionBase, as in DecisionRunnerController.
 *  - The checks are evaluated by LocalTestRunner: Decision Center compiles them into its test ruleset instead, so
 *    operator edge cases can still differ from a Decision Center run.
 *
 * The XU keeps its repository under ./target: start it in a scratch directory.
 *
 * Usage: J2seTestRunner [--html=<report.html>] [--title=<text>] <ruleapp.jar> <ruleset path in the RuleApp, e.g. App/1.0/Ruleset/1.0> <suite.tstx>...
 * Exit code: 0 all checks passed, 1 a check failed or a scenario errored, 2 bad arguments.
 */
public class J2seTestRunner extends LocalTestRunner {

    public static void main(String[] args) throws Exception {
        String html = null, title = "ODM test report";
        boolean verbose = false;
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            if (a.startsWith("--html=")) html = a.substring(7);
            else if (a.startsWith("--title=")) title = a.substring(8);
            else if (a.equals("--verbose")) verbose = true;
            else rest.add(a);
        }
        if (rest.size() < 3) {
            System.err.println("usage: J2seTestRunner [--html=<file>] [--title=<text>] [--verbose] <ruleapp.jar> <ruleset path> <suite.tstx>...");
            System.exit(2);
        }
        if (!verbose) quietConsole();

        J2seTestRunner r = new J2seTestRunner();
        long start = System.currentTimeMillis();
        String path = "/" + rest.get(1).replaceAll("^/+|/+$", "");
        IlrStatefulSessionBase session = r.deploy(new File(rest.get(0)), path);
        try {
            for (int i = 2; i < rest.size(); i++) r.runSuite(session, new File(rest.get(i)));
        } finally {
            session.close();
        }
        System.exit(r.finish(html, title, start));
    }

    J2seTestRunner() {
        String v = IlrSessionResponse.class.getPackage() == null ? null : IlrSessionResponse.class.getPackage().getImplementationVersion();
        engineLabel = "Decision Runner J2SE runtime" + (v == null ? "" : ", ODM " + v);
    }

    /** The XU logs its start-up at INFO on the console: keep warnings and errors only. */
    static void quietConsole() {
        for (Handler h : Logger.getLogger("").getHandlers()) h.setLevel(Level.WARNING);
    }

    /** Deploys the ruleset.dsar at path from the RuleApp, as DecisionRunnerController does, and opens a session on it. */
    IlrStatefulSessionBase deploy(File ruleapp, String path) throws Exception {
        String entry = path.substring(1) + "/ruleset.dsar";
        byte[] dsar;
        try (JarFile jf = new JarFile(ruleapp)) {
            JarEntry e = jf.getJarEntry(entry);
            if (e == null) throw new IllegalArgumentException("no " + entry + " in " + ruleapp);
            dsar = jf.getInputStream(e).readAllBytes();
        }
        IlrRESRulesetArchive archive = IlrRESRulesetArchiveFactory.createRESRulesetArchive(IlrEngineType.DE, dsar);
        Properties p = new Properties();
        p.setProperty("ExecutionProvider", "J2SE");
        RESService res = new RESService(p);
        // No ruleset properties: the XOM is on the class path, where Decision Runner's managed XOM class loader puts it.
        res.deployRuleAppArchive(path, archive, IlrEngineType.DE, true, new HashMap<>());
        return res.createStatefulSession(path, null);
    }

    void runSuite(IlrStatefulSessionBase session, File tstx) throws Exception {
        SuiteFile sf = readSuite(tstx);
        Suite suite = startSuite(sf, tstx);

        // JsonScenarioReader as the JSR 352 runtime drives it: the batch property is injected, then open/readItem.
        JsonScenarioReader reader = new JsonScenarioReader();
        Field f = JsonScenarioReader.class.getDeclaredField("testCases");
        f.setAccessible(true);
        f.set(reader, sf.json);
        reader.open(null);
        for (Object item; (item = reader.readItem()) != null; ) {
            com.ibm.rules.cdi.core.Scenario in = (com.ibm.rules.cdi.core.Scenario) item;
            Scenario sc = startScenario(suite, in.getName(), in.getDescription());
            long t0 = System.nanoTime();
            if (!in.getErrors().isEmpty()) {
                scenarioError(sc, new IllegalArgumentException(messages(in.getErrors())), t0);
                continue;
            }
            Map<String, Object> values;
            try {
                session.reset();
                IlrSessionResponse r = session.execute(new HashMap<>(in.getInputParameters()), null);
                values = new HashMap<>(in.getInputParameters());
                values.putAll(r.getOutputParameters());
            } catch (Throwable t) {
                scenarioError(sc, t, t0);
                continue;
            }
            sc.millis = (System.nanoTime() - t0) / 1_000_000;
            Map<String, Object> expected = new LinkedHashMap<>();
            for (Test t : in.getTests()) {
                if (!t.getErrors().isEmpty()) {
                    String[] pred = sf.predicates.get(t.getId());
                    checkError(sc, pred == null ? t.getId() : pred[0], pred == null ? "" : pred[1], "", messages(t.getErrors()));
                    continue;
                }
                Object[] v = t.getExpectedValues();
                expected.put(t.getId(), v == null || v.length == 0 ? null : v[0]);
            }
            evaluate(sc, values, expected, sf.predicates);
        }
    }

    static String messages(List<RuntimeError> errors) {
        List<String> l = new ArrayList<>();
        for (RuntimeError e : errors) l.add(String.valueOf(e.getMessage()));
        return String.join("; ", l);
    }
}

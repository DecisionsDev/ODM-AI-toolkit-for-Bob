package odm.toolkit.testing;

import java.io.File;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ibm.rules.engine.load.NativeEngineLoader;
import com.ibm.rules.engine.runtime.Engine;
import com.ibm.rules.engine.runtime.EngineDefinition;
import com.ibm.rules.engine.runtime.EngineOutput;

/**
 * Runs `odm test` suites (.tstx) locally on the Decision Engine shipped in rules-compiler.jar: no Decision Center,
 * no Rule Execution Server. Started by `odm run-tests` when the Decision Runner runtime is not installed.
 * {@link J2seTestRunner} runs the same suites on Decision Runner's J2SE runtime and shares the checks and the report
 * defined here.
 *
 * Usage: LocalTestRunner [--html=<report.html>] [--title=<text>] <engine jar (RULES_ENGINE/default/jar/ruleset.jar of a ruleset.dsar)> <suite.tstx>...
 * Exit code: 0 all checks passed, 1 a check failed or a scenario errored, 2 bad arguments or unreadable suite.
 */
public class LocalTestRunner {

    static final String NS = "http://schemas.ibm.com/rules/cdi/format";
    /** Same comparison precision as the Decision Center suites (number.of.digits.right.to.the.decimal.point = 2). */
    static final int SCALE = 2;

    final ObjectMapper mapper = new ObjectMapper();
    int passed, failed, errors;
    final List<Suite> suites = new ArrayList<>();
    /** Where the rules ran, shown in the report header. */
    String engineLabel = "local Decision Engine (rules-compiler.jar)";

    static final class Check {
        String status, operand, operator, expected, actual, message;
    }

    static final class Scenario {
        String name, description, status, error;
        long millis;
        final List<Check> checks = new ArrayList<>();
    }

    static final class Suite {
        String name, file;
        final List<Scenario> scenarios = new ArrayList<>();
    }

    /** A parsed .tstx: its name, the JSON test cases and the predicates (id -> {operand, operator}). */
    static final class SuiteFile {
        String name, json;
        final Map<String, String[]> predicates = new LinkedHashMap<>();
    }

    /** Usage: [--html=<report.html>] [--title=<text>] <engine-jar> <suite.tstx>... */
    public static void main(String[] args) throws Exception {
        String html = null, title = "ODM test report";
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            if (a.startsWith("--html=")) html = a.substring(7);
            else if (a.startsWith("--title=")) title = a.substring(8);
            else rest.add(a);
        }
        if (rest.size() < 2) {
            System.err.println("usage: LocalTestRunner [--html=<file>] [--title=<text>] <engine-jar> <suite.tstx>...");
            System.exit(2);
        }
        LocalTestRunner r = new LocalTestRunner();
        long start = System.currentTimeMillis();
        EngineDefinition def = new NativeEngineLoader(LocalTestRunner.class.getClassLoader()).loadEngineFromJar(new File(rest.get(0)));
        for (int i = 1; i < rest.size(); i++) r.runSuite(def, new File(rest.get(i)));
        System.exit(r.finish(html, title, start));
    }

    void runSuite(EngineDefinition def, File tstx) throws Exception {
        SuiteFile sf = readSuite(tstx);
        JsonNode root = mapper.readTree(sf.json);
        JsonNode variables = root.path("variables");
        ClassLoader xom = LocalTestRunner.class.getClassLoader();
        Suite suite = startSuite(sf, tstx);
        Engine engine = def.createEngine();
        for (JsonNode s : root.path("scenarios")) {
            Scenario sc = startScenario(suite, s.path("name").asText(), s.hasNonNull("description") ? s.get("description").asText() : null);
            Map<String, Object> in = new HashMap<>();
            Map<String, Object> values;
            long t0 = System.nanoTime();
            try {
                for (Iterator<Map.Entry<String, JsonNode>> it = s.path("inputs").fields(); it.hasNext(); ) {
                    Map.Entry<String, JsonNode> e = it.next();
                    String type = variables.path(e.getKey()).asText(null);
                    if (type == null) throw new IllegalArgumentException("no type declared for ruleset parameter '" + e.getKey() + "'");
                    in.put(e.getKey(), mapper.convertValue(e.getValue(), Class.forName(type, true, xom)));
                }
                engine.reset();
                EngineOutput out = engine.execute(in);
                values = new HashMap<>(in);
                values.putAll(out.getParameters());
            } catch (Throwable t) {
                scenarioError(sc, t, t0);
                continue;
            }
            sc.millis = (System.nanoTime() - t0) / 1_000_000;
            Map<String, Object> expected = new LinkedHashMap<>();
            for (Iterator<Map.Entry<String, JsonNode>> it = s.path("expected").fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                expected.put(e.getKey(), mapper.convertValue(e.getValue(), Object.class));
            }
            evaluate(sc, values, expected, sf.predicates);
        }
    }

    // ---------------------------------------------------------------- shared by both runners

    static SuiteFile readSuite(File tstx) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document d = f.newDocumentBuilder().parse(tstx);
        SuiteFile sf = new SuiteFile();
        sf.name = d.getDocumentElement().getAttribute("name");
        NodeList props = d.getElementsByTagNameNS(NS, "property");
        for (int i = 0; i < props.getLength(); i++) {
            Element p = (Element) props.item(i);
            if ("testCases".equals(p.getAttribute("name"))) sf.json = p.getElementsByTagNameNS(NS, "value").item(0).getTextContent();
        }
        if (sf.json == null) throw new IllegalArgumentException(tstx + ": no testCases property (not generated by `odm test`)");
        NodeList preds = d.getElementsByTagNameNS(NS, "predicate");
        for (int i = 0; i < preds.getLength(); i++) {
            Element p = (Element) preds.item(i);
            sf.predicates.put(p.getAttribute("id"), new String[] { p.getAttribute("operand"), p.getAttribute("operator") });
        }
        return sf;
    }

    Suite startSuite(SuiteFile sf, File tstx) {
        Suite suite = new Suite();
        suite.name = sf.name;
        suite.file = tstx.getName();
        suites.add(suite);
        System.out.println("== " + suite.name + " (" + suite.file + ")");
        return suite;
    }

    static Scenario startScenario(Suite suite, String name, String description) {
        Scenario sc = new Scenario();
        sc.name = name;
        sc.description = description;
        suite.scenarios.add(sc);
        return sc;
    }

    /** The scenario could not run (bad input, rule engine exception): one error, no checks. */
    void scenarioError(Scenario sc, Throwable t, long t0) {
        errors++;
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        sc.status = "ERROR";
        sc.error = String.valueOf(c);
        sc.millis = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("ERROR " + sc.name + ": " + c);
    }

    /** A check that could not be evaluated (unknown predicate, unreadable expected value). */
    void checkError(Scenario sc, String operand, String operator, String expected, String message) {
        errors++;
        Check ck = new Check();
        ck.status = "ERROR";
        ck.operand = operand;
        ck.operator = operator;
        ck.expected = expected;
        ck.message = message;
        sc.checks.add(ck);
    }

    /** Evaluates the expected values (predicate id -> value) on the values after execution, then prints the scenario. */
    void evaluate(Scenario sc, Map<String, Object> values, Map<String, Object> expected, Map<String, String[]> predicates) {
        for (Map.Entry<String, Object> e : expected.entrySet()) {
            String[] pred = predicates.get(e.getKey());
            if (pred == null) {
                checkError(sc, e.getKey(), "", show(e.getValue()), "no such <predicate> in the suite");
                continue;
            }
            Check ck = new Check();
            sc.checks.add(ck);
            ck.expected = show(e.getValue());
            ck.operand = pred[0];
            ck.operator = pred[1];
            try {
                Object actual = navigate(values, pred[0]);
                ck.actual = show(actual);
                boolean pass = check(pred[1], actual, e.getValue());
                ck.status = pass ? "PASS" : "FAIL";
                if (pass) passed++; else failed++;
            } catch (Exception ex) {
                errors++;
                ck.status = "ERROR";
                ck.message = ex.getMessage();
            }
        }
        boolean ok = sc.checks.stream().allMatch(c -> "PASS".equals(c.status));
        sc.status = ok ? "PASS" : (sc.checks.stream().anyMatch(c -> "FAIL".equals(c.status)) ? "FAIL" : "ERROR");
        System.out.println((ok ? "PASS  " : sc.status + "  ") + sc.name);
        for (Check c : sc.checks) {
            if (ok && !"ERROR".equals(c.status)) continue;
            if ("ERROR".equals(c.status)) System.out.println("  ERROR " + c.operand + " " + c.operator + ": " + c.message);
            else System.out.println("  " + c.status + " " + c.operand + " " + c.operator + " " + c.expected
                    + ("PASS".equals(c.status) ? "" : "   (actual: " + c.actual + ")"));
        }
    }

    /** Prints the totals, writes the HTML report when asked, and returns the exit code. */
    int finish(String html, String title, long start) throws java.io.IOException {
        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed, " + errors + " error(s)");
        if (html != null) {
            File out = new File(html);
            if (out.getParentFile() != null) out.getParentFile().mkdirs();
            java.nio.file.Files.writeString(out.toPath(), html(title, System.currentTimeMillis() - start), java.nio.charset.StandardCharsets.UTF_8);
            System.out.println("report: " + out.getAbsolutePath());
        }
        return failed + errors == 0 ? 0 : 1;
    }

    // ---------------------------------------------------------------- HTML report

    String html(String title, long millis) {
        int total = passed + failed + errors;
        int scen = 0, scenOk = 0;
        for (Suite s : suites) for (Scenario sc : s.scenarios) { scen++; if ("PASS".equals(sc.status)) scenOk++; }
        String verdict = failed + errors == 0 ? "PASS" : "FAIL";
        StringBuilder b = new StringBuilder();
        b.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">\n")
         .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
         .append("<title>").append(esc(title)).append("</title>\n<style>\n").append(CSS).append("</style></head><body>\n<main>\n");
        b.append("<header><h1>").append(esc(title)).append("</h1>")
         .append("<p class=\"meta\">Run ").append(esc(java.time.LocalDateTime.now().withNano(0).toString().replace('T', ' ')))
         .append(" · ").append(esc(engineLabel)).append(" · ").append(millis).append(" ms</p></header>\n");
        b.append("<section class=\"summary\">")
         .append("<div class=\"verdict ").append(verdict.toLowerCase()).append("\">").append(verdict).append("</div>")
         .append(stat(scenOk + " / " + scen, "scenarios passed"))
         .append(stat(String.valueOf(passed), "checks passed"))
         .append(stat(String.valueOf(failed), "checks failed", failed > 0 ? "fail" : null))
         .append(stat(String.valueOf(errors), "errors", errors > 0 ? "error" : null));
        if (total > 0) {
            b.append("<div class=\"bar\" role=\"img\" aria-label=\"").append(passed).append(" passed, ").append(failed)
             .append(" failed, ").append(errors).append(" errors\">");
            bar(b, passed, total, "pass");
            bar(b, failed, total, "fail");
            bar(b, errors, total, "error");
            b.append("</div>");
        }
        b.append("</section>\n");
        b.append("<div class=\"filters\"><label><input type=\"checkbox\" id=\"only-failed\"> Show only failing scenarios</label></div>\n");
        for (Suite s : suites) {
            b.append("<section class=\"suite\"><h2>").append(esc(s.name)).append(" <span class=\"file\">").append(esc(s.file)).append("</span></h2>\n");
            for (Scenario sc : s.scenarios) {
                String st = sc.status.toLowerCase();
                b.append("<details class=\"scenario ").append(st).append("\"").append("PASS".equals(sc.status) ? "" : " open").append(">")
                 .append("<summary><span class=\"badge ").append(st).append("\">").append(sc.status).append("</span>")
                 .append("<span class=\"name\">").append(esc(sc.name)).append("</span>")
                 .append("<span class=\"time\">").append(sc.millis).append(" ms</span></summary>\n");
                if (sc.description != null) b.append("<p class=\"desc\">").append(esc(sc.description)).append("</p>");
                if (sc.error != null) b.append("<pre class=\"err\">").append(esc(sc.error)).append("</pre>");
                if (!sc.checks.isEmpty()) {
                    b.append("<table><thead><tr><th>Result</th><th>Check</th><th>Operator</th><th>Expected</th><th>Actual</th></tr></thead><tbody>\n");
                    for (Check c : sc.checks) {
                        String cs = c.status.toLowerCase();
                        b.append("<tr class=\"").append(cs).append("\"><td><span class=\"badge ").append(cs).append("\">").append(c.status).append("</span></td>")
                         .append("<td><code>").append(esc(c.operand)).append("</code></td>")
                         .append("<td>").append(esc(c.operator)).append("</td>")
                         .append("<td><code>").append(esc(c.expected)).append("</code></td>")
                         .append("<td>").append(c.message != null ? "<span class=\"msg\">" + esc(c.message) + "</span>" : "<code>" + esc(c.actual) + "</code>")
                         .append("</td></tr>\n");
                    }
                    b.append("</tbody></table>\n");
                } else if (sc.error == null) {
                    b.append("<p class=\"desc\">No checks: the scenario ran but tests nothing.</p>");
                }
                b.append("</details>\n");
            }
            b.append("</section>\n");
        }
        b.append("<footer>Comparisons: numbers to ").append(SCALE).append(" decimals, objects by their text. ")
         .append("Decision Center remains the reference run.</footer>\n");
        b.append("</main>\n<script>document.getElementById('only-failed').addEventListener('change',function(e){")
         .append("document.querySelectorAll('.scenario.pass').forEach(function(d){d.hidden=e.target.checked;});});</script>\n");
        b.append("</body></html>\n");
        return b.toString();
    }

    static String stat(String value, String label) {
        return stat(value, label, null);
    }

    static String stat(String value, String label, String cls) {
        return "<div class=\"stat" + (cls == null ? "" : " " + cls) + "\"><div class=\"v\">" + esc(value) + "</div><div class=\"l\">" + esc(label) + "</div></div>";
    }

    static void bar(StringBuilder b, int n, int total, String cls) {
        if (n > 0) b.append("<span class=\"").append(cls).append("\" style=\"flex:").append(n).append("\"></span>");
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static final String CSS = String.join("\n",
        ":root{--bg:#fafaf9;--fg:#1c1917;--muted:#78716c;--card:#fff;--line:#e7e5e4;--pass:#15803d;--pass-bg:#dcfce7;",
        "--fail:#b91c1c;--fail-bg:#fee2e2;--error:#a16207;--error-bg:#fef3c7;color-scheme:light dark}",
        "@media (prefers-color-scheme:dark){:root{--bg:#1c1917;--fg:#f5f5f4;--muted:#a8a29e;--card:#292524;--line:#44403c;",
        "--pass:#4ade80;--pass-bg:#14532d;--fail:#f87171;--fail-bg:#7f1d1d;--error:#fbbf24;--error-bg:#713f12}}",
        "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:15px/1.5 system-ui,-apple-system,'Segoe UI',sans-serif}",
        "main{max-width:1080px;margin:0 auto;padding:32px 20px 48px}h1{font-size:24px;margin:0}.meta{color:var(--muted);margin:4px 0 24px}",
        ".summary{display:flex;flex-wrap:wrap;gap:12px;align-items:stretch;margin-bottom:16px}",
        ".verdict{font-weight:700;font-size:20px;padding:14px 22px;border-radius:10px;display:flex;align-items:center}",
        ".verdict.pass{background:var(--pass-bg);color:var(--pass)}.verdict.fail{background:var(--fail-bg);color:var(--fail)}",
        ".stat{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:10px 16px;min-width:120px}",
        ".stat .v{font-size:20px;font-weight:650;font-variant-numeric:tabular-nums}.stat .l{color:var(--muted);font-size:13px}",
        ".stat.fail .v{color:var(--fail)}.stat.error .v{color:var(--error)}",
        ".bar{flex-basis:100%;display:flex;height:8px;border-radius:4px;overflow:hidden;gap:2px}",
        ".bar .pass{background:var(--pass)}.bar .fail{background:var(--fail)}.bar .error{background:var(--error)}",
        ".filters{margin:8px 0 20px;color:var(--muted)}h2{font-size:18px;margin:24px 0 10px}h2 .file{color:var(--muted);font-weight:400;font-size:13px}",
        ".scenario{background:var(--card);border:1px solid var(--line);border-radius:10px;margin:8px 0;overflow:hidden}",
        ".scenario.fail{border-left:4px solid var(--fail)}.scenario.error{border-left:4px solid var(--error)}.scenario.pass{border-left:4px solid var(--pass)}",
        "summary{display:flex;gap:12px;align-items:center;padding:10px 14px;cursor:pointer}summary .name{flex:1}",
        "summary .time{color:var(--muted);font-size:13px;font-variant-numeric:tabular-nums}",
        ".badge{font-size:12px;font-weight:700;padding:2px 8px;border-radius:999px;letter-spacing:.02em}",
        ".badge.pass{background:var(--pass-bg);color:var(--pass)}.badge.fail{background:var(--fail-bg);color:var(--fail)}.badge.error{background:var(--error-bg);color:var(--error)}",
        ".desc{margin:0 14px 10px;color:var(--muted)}pre.err{margin:0 14px 12px;padding:10px;background:var(--error-bg);border-radius:6px;white-space:pre-wrap}",
        "table{width:100%;border-collapse:collapse;font-size:14px}th,td{text-align:left;padding:7px 14px;border-top:1px solid var(--line);vertical-align:top}",
        "th{color:var(--muted);font-weight:600;font-size:13px}tr.fail td{background:color-mix(in srgb,var(--fail-bg) 45%,transparent)}",
        "code{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:13px;overflow-wrap:anywhere}.msg{color:var(--error)}",
        "td:nth-child(2){min-width:16em}td:nth-child(1),td:nth-child(3){white-space:nowrap}",
        "footer{margin-top:32px;color:var(--muted);font-size:13px}");

    /** Value of a path such as "transaction.riskScore.totalScore", through the XOM getters. */
    static Object navigate(Map<String, Object> values, String path) throws Exception {
        String[] parts = path.split("\\.");
        if (!values.containsKey(parts[0])) throw new IllegalArgumentException("no ruleset parameter '" + parts[0] + "'");
        Object v = values.get(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            if (v == null) return null;
            String cap = Character.toUpperCase(parts[i].charAt(0)) + parts[i].substring(1);
            Method g = null;
            for (String m : new String[] { "get" + cap, "is" + cap, parts[i] }) {
                try {
                    g = v.getClass().getMethod(m);
                    break;
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (g == null) throw new IllegalArgumentException("no getter for '" + parts[i] + "' on " + v.getClass().getName());
            v = g.invoke(v);
        }
        return v;
    }

    static boolean check(String op, Object actual, Object expected) {
        switch (op) {
            case "Equals":
            case "EqualsOrdered": return same(actual, expected);
            case "DoesNotEqual":
            case "NotEquals": return !same(actual, expected); // NotEquals: suites generated before the Decision Center name was used
            case "EqualsUnordered": return unordered(actual, expected);
            case "IsGreaterThan": return compare(actual, expected) > 0;
            case "IsGreaterThanOrEquals": return compare(actual, expected) >= 0;
            case "IsLessThan": return compare(actual, expected) < 0;
            case "IsLessThanOrEquals": return compare(actual, expected) <= 0;
            case "Contains": return contains(actual, expected);
            case "DoesNotContain": return !contains(actual, expected);
            default: throw new IllegalArgumentException("unsupported operator " + op);
        }
    }

    /** Equality after normalising: numbers to 2 decimals, enums and other objects to their text, collections in order. */
    static boolean same(Object a, Object e) {
        Object na = norm(a), ne = norm(e);
        return Objects.equals(na, ne);
    }

    static boolean unordered(Object a, Object e) {
        if (!(a instanceof Collection) || !(e instanceof Collection)) return same(a, e);
        List<Object> left = new ArrayList<>();
        for (Object o : (Collection<?>) a) left.add(norm(o));
        if (left.size() != ((Collection<?>) e).size()) return false;
        for (Object o : (Collection<?>) e) if (!left.remove(norm(o))) return false;
        return true;
    }

    static boolean contains(Object a, Object e) {
        if (a instanceof Collection) {
            List<Object> items = new ArrayList<>();
            for (Object o : (Collection<?>) a) items.add(norm(o));
            if (e instanceof Collection) {
                for (Object o : (Collection<?>) e) if (!items.contains(norm(o))) return false;
                return true;
            }
            return items.contains(norm(e));
        }
        return a != null && String.valueOf(a).contains(String.valueOf(e));
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    static int compare(Object a, Object e) {
        if (a == null || e == null) throw new IllegalArgumentException("cannot compare null");
        Object na = norm(a), ne = norm(e);
        if (na instanceof BigDecimal && ne instanceof BigDecimal) return ((BigDecimal) na).compareTo((BigDecimal) ne);
        if (a instanceof Comparable && a.getClass().isInstance(e)) return ((Comparable) a).compareTo(e);
        return String.valueOf(na).compareTo(String.valueOf(ne));
    }

    static Object norm(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return new BigDecimal(v.toString()).setScale(SCALE, RoundingMode.HALF_UP);
        if (v instanceof Boolean) return v;
        if (v instanceof Collection) {
            List<Object> l = new ArrayList<>();
            for (Object o : (Collection<?>) v) l.add(norm(o));
            return l;
        }
        if (v instanceof String) {
            String s = (String) v;
            if (s.matches("-?\\d+(\\.\\d+)?")) return new BigDecimal(s).setScale(SCALE, RoundingMode.HALF_UP);
            if (s.equals("true") || s.equals("false")) return Boolean.valueOf(s);
            return s;
        }
        return String.valueOf(v); // enums, dates, other objects: compare their text
    }

    static String show(Object v) {
        return v instanceof String ? "\"" + v + "\"" : String.valueOf(v);
    }
}

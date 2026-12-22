/*
 * ODM Decision Service helper: scaffold boilerplate, add rules, check consistency, build.
 *
 * JDK only, no dependencies. Subcommands:
 *   init   Generate the XOM + rule project skeleton (all XML boilerplate, fresh UUIDs, build .properties).
 *   rule   Wrap a BAL body into a .brl file (new UUID, creates the .rulepackage if missing).
 *   check  Verify UUID uniqueness, cross-file UUID links, file naming, ruleflow packages, and common BAL mistakes.
 *   deps   Find which rules read what other rules write, check the ruleflow order, suggest one.
 *   ruleflow  Rewrite the ruleflow as a sequence of rule tasks (keeps its name and UUID).
 *   xom    Compile the XOM with --release 17 and package <xom>-1.0.0.jar (in-process javac).
 *   jdk    Show the ODM release of rules-compiler.jar and the JDK it must run on.
 *   compiler  Install rules-compiler.jar in the project (from $ODM_HOME, else the ODM Docker image).
 *   build  Run the ODM rules compiler on the JDK its ODM release requires (XOM always embedded in the RuleApp).
 *   fix    Repair an existing project for Decision Center: missing .project/.classpath, <targets>, name with spaces.
 *   export Zip the rule project + its compiled XOM for import into Decision Center (decisionServicesImport).
 *   test   Generate a Decision Center test suite (.validation/*.tst + tests/*.tstx) from JSON test cases.
 *   run-tests  Run the tests/*.tstx suites locally on the built ruleset (Decision Engine in rules-compiler.jar).
 *   uuid   Print a fresh UUID (for hand-made .dta files).
 *
 * Run:    java -jar odm.jar <subcommand> -h        (any JDK 17+; or, without the jar: java Odm.java <subcommand> ...)
 * Build:  mvn -q package   (in scripts/; writes odm.jar next to this file. Without Maven:
 *         javac --release 17 -d out Odm.java && jar --create --file odm.jar --main-class Odm -C out .)
 */

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

public class Odm {

    static final String VERSION = "1.1.0";
    static final String JACKSON_VERSION = "2.15.2";
    static final String[][] JACKSON = {{"core", "jackson-core"}, {"core", "jackson-databind"}, {"core", "jackson-annotations"}};

    static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";
    static final String NS_XMI = "xmi:version=\"2.0\" xmlns:xmi=\"http://www.omg.org/XMI\"";
    static final String NS_BASE = "xmlns:ilog.rules.studio.model.base=\"http://ilog.rules.studio/model/base.ecore\"";
    static final String NS_DS = "xmlns:com.ibm.rules.studio.model.decisionservice=\"http://com.ibm.rules.studio/model/decisionservice.ecore\"";

    /** Exit with a message on stderr, like Python's sys.exit("..."). */
    static final class Fail extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int code;
        Fail(String msg) { this(msg, 1); }
        Fail(String msg, int code) { super(msg); this.code = code; }
    }

    public static void main(String[] argv) {
        int rc;
        try {
            rc = run(argv);
        } catch (Fail f) {
            if (f.getMessage() != null && !f.getMessage().isEmpty()) System.err.println(f.getMessage());
            rc = f.code;
        } catch (IOException e) {
            System.err.println("error: " + e);
            rc = 1;
        }
        System.out.flush();
        System.exit(rc);
    }

    static int run(String[] argv) throws IOException {
        if (argv.length == 0 || argv[0].equals("-h") || argv[0].equals("--help")) {
            System.out.println(USAGE);
            return argv.length == 0 ? 2 : 0;
        }
        if (argv[0].equals("--version")) {
            System.out.println("odm " + VERSION);
            return 0;
        }
        String cmd = argv[0];
        String[] rest = Arrays.copyOfRange(argv, 1, argv.length);
        switch (cmd) {
            case "init": return cmdInit(Args.parse(INIT, rest));
            case "rule": return cmdRule(Args.parse(RULE, rest));
            case "check": return cmdCheck(Args.parse(CHECK, rest));
            case "deps": return cmdDeps(Args.parse(DEPS, rest));
            case "ruleflow": return cmdRuleflow(Args.parse(RULEFLOW, rest));
            case "xom": return cmdXom(Args.parse(XOM, rest));
            case "jdk": return cmdJdk(Args.parse(JDK, rest));
            case "compiler": return cmdCompiler(Args.parse(COMPILER, rest));
            case "decision-runner": return cmdDecisionRunner(Args.parse(DECISION_RUNNER, rest));
            case "build": return cmdBuild(Args.parse(BUILD, rest));
            case "fix": return cmdFix(Args.parse(FIX, rest));
            case "export": return cmdExport(Args.parse(EXPORT, rest));
            case "test": return cmdTest(Args.parse(TEST, rest));
            case "run-tests": return cmdRunTests(Args.parse(RUN_TESTS, rest));
            case "uuid": System.out.println(newUuid()); return 0;
            default: throw new Fail("unknown subcommand '" + cmd + "'\n\n" + USAGE, 2);
        }
    }

    // ------------------------------------------------------------------------- helpers

    static String newUuid() {
        return UUID.randomUUID().toString();
    }

    static String rel(Path p) {
        return relTo(p, Paths.get("").toAbsolutePath());
    }

    static String relTo(Path p, Path base) {
        try {
            return base.relativize(p.toAbsolutePath().normalize()).toString();
        } catch (IllegalArgumentException e) { // different roots (Windows drives)
            return p.toString();
        }
    }

    /** Path of p inside project root rp, always with '/' so it compares with href values. */
    static String relSlash(Path p, Path rp) {
        return rp.relativize(p).toString().replace(File.separatorChar, '/');
    }

    static void write(Path path, String content, boolean force) throws IOException {
        if (Files.exists(path) && !force) {
            System.out.println("skip (exists): " + rel(path));
            return;
        }
        if (path.getParent() != null) Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
        System.out.println("wrote: " + rel(path));
    }

    static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    static String group(Pattern p, String s, int g) {
        Matcher m = p.matcher(s);
        return m.find() ? m.group(g) : null;
    }

    static List<String> findAll(Pattern p, String s) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** Percent-encoding equivalent to Python's urllib.parse.quote (safe chars: letters, digits, _.-~/). */
    static String quote(String s) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 0xff;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || "_.-~/".indexOf(c) >= 0) {
                b.append((char) c);
            } else {
                b.append('%').append(String.format("%02X", c));
            }
        }
        return b.toString();
    }

    /** Percent-decoding equivalent to Python's urllib.parse.unquote ('+' is left alone). */
    static String unquote(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] in = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < in.length; i++) {
            if (in[i] == '%' && i + 2 < in.length) {
                int hi = Character.digit(in[i + 1], 16), lo = Character.digit(in[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out.write(hi * 16 + lo);
                    i += 2;
                    continue;
                }
            }
            out.write(in[i]);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    static String repeat(List<String> items, java.util.function.Function<String, String> f) {
        return items.stream().map(f).collect(Collectors.joining());
    }

    // ------------------------------------------------------------------------- templates

    static String eclipseProject(String name, String builder, List<String> natures, List<String> refs) {
        String projects = repeat(refs, r -> "\n        <project>" + r + "</project>");
        String nat = repeat(natures, n -> "\n        <nature>" + n + "</nature>");
        return XML + "<projectDescription>\n    <name>" + name + "</name>\n    <comment></comment>\n"
                + "    <projects>" + projects + "\n    </projects>\n    <buildSpec>\n        <buildCommand>\n"
                + "            <name>" + builder + "</name>\n            <arguments>\n            </arguments>\n"
                + "        </buildCommand>\n    </buildSpec>\n    <natures>" + nat + "\n    </natures>\n</projectDescription>\n";
    }

    static String xomClasspath() { return xomClasspath(true); }

    static String xomClasspath(boolean jackson) {
        StringBuilder libs = new StringBuilder();
        for (String[] j : jackson ? JACKSON : new String[0][]) {
            libs.append("\n    <classpathentry kind=\"lib\" path=\"lib/").append(j[1]).append('-').append(JACKSON_VERSION).append(".jar\"/>");
        }
        return XML + "<classpath>\n    <classpathentry kind=\"src\" path=\"src\"/>\n"
                + "    <classpathentry kind=\"con\" path=\"org.eclipse.jdt.launching.JRE_CONTAINER\"/>" + libs + "\n"
                + "    <classpathentry kind=\"output\" path=\"bin\"/>\n</classpath>\n";
    }

    static String ruleproject(String name, String xom, String base, Map<String, String> u) {
        String[][] folders = {
                {"ilog.rules.studio.model.base:SourceFolder", "rules"},
                {"ilog.rules.studio.model.bom:BOMFolder", "bom"},
                {"ilog.rules.studio.model.rule:TemplateFolder", "templates"},
                {"ilog.rules.studio.model.query:QueryFolder", "queries"},
                {"com.ibm.rules.studio.model.decisionservice:OperationFolder", "deployment"},
                {"ilog.rules.studio.model.base:ResourceFolder", "resources"},
                {"com.ibm.rules.studio.model.validation:ValidationFolder", ".validation"}};
        StringBuilder mf = new StringBuilder();
        for (String[] f : folders) {
            mf.append("  <modelFolders xsi:type=\"").append(f[0]).append("\">\n    <name>").append(f[1]).append("</name>\n  </modelFolders>\n");
        }
        String ns = Stream.of("base", "bom", "query", "rule", "xom")
                .map(m -> "xmlns:ilog.rules.studio.model." + m + "=\"http://ilog.rules.studio/model/" + m + ".ecore\"")
                .collect(Collectors.joining(" "));
        String nsValidation = "xmlns:com.ibm.rules.studio.model.validation=\"http://com.ibm.rules.studio/model/validation.ecore\"";
        return XML + "<ilog.rules.studio.model.base:RuleProject " + NS_XMI + " "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" " + NS_DS + " " + nsValidation + " " + ns + " "
                + "buildMode=\"DecisionEngine\" isADecisionService=\"true\" migrationFlag=\"3\" MigratedToOperationId=\"" + u.get("dop") + "\">\n"
                + "  <name>" + name + "</name>\n  <uuid>" + u.get("project") + "</uuid>\n  <outputLocation>output</outputLocation>\n"
                + "  <categories>any</categories>\n"
                + "  <paths xsi:type=\"ilog.rules.studio.model.xom:XOMPath\" pathID=\"XOM\">\n"
                + "    <entries xsi:type=\"ilog.rules.studio.model.xom:LibraryXOMPathEntry\" name=\"org.eclipse.jdt.launching.JRE_CONTAINER\" url=\"file:org.eclipse.jdt.launching.JRE_CONTAINER\" kind=\"LIBRARY\"/>\n"
                + "    <entries xsi:type=\"ilog.rules.studio.model.xom:SystemXOMPathEntry\" name=\"" + xom + "\" url=\"platform:/" + xom + "\" kind=\"JAVA_PROJECT\"/>\n"
                + "  </paths>\n"
                + "  <paths xsi:type=\"ilog.rules.studio.model.bom:BOMPath\" pathID=\"BOM\">\n"
                + "    <entries xsi:type=\"ilog.rules.studio.model.bom:BOMEntry\" name=\"" + base + "\" url=\"platform:/" + name + "/bom/" + base + ".bom\" origin=\"xom:/" + name + "/" + xom + "\"/>\n"
                + "  </paths>\n" + mf + "</ilog.rules.studio.model.base:RuleProject>\n";
    }

    static String rulepackage(String name, String u) {
        return XML + "<ilog.rules.studio.model.base:RulePackage " + NS_XMI + " " + NS_BASE + ">\n  <name>" + name + "</name>\n"
                + "  <uuid>" + u + "</uuid>\n  <documentation><![CDATA[Rules for " + name + "]]></documentation>\n"
                + "</ilog.rules.studio.model.base:RulePackage>\n";
    }

    record Var(String name, String type, String direction) {}

    record Pkg(String name, String mode) {}

    /** Every generated rule task uses the Fastpath algorithm. */
    static final String MODE = "Fastpath";

    /** "validation,scoring+pricing" (or "validation:Fastpath,...") -> tasks; the mode is always Fastpath. */
    static List<Pkg> parsePkgs(String specs) {
        List<Pkg> pkgs = new ArrayList<>();
        for (String spec : specs.split(",", -1)) {
            int i = spec.indexOf(':');
            String p = (i < 0 ? spec : spec.substring(0, i)).strip(), mode = i < 0 ? MODE : spec.substring(i + 1).strip();
            if (p.isEmpty()) throw new Fail("empty package name in --packages '" + specs + "'");
            if (!mode.equals(MODE)) throw new Fail("execution mode '" + mode + "' is not allowed: every rule task uses " + MODE
                    + ". If rules chain inside a package, split it into sequential packages (see 'odm deps')");
            pkgs.add(new Pkg(p, mode));
        }
        return pkgs;
    }

    static String varset(String name, List<Var> vars, String u) {
        StringBuilder v = new StringBuilder();
        for (Var x : vars) {
            v.append("  <variables name=\"").append(x.name).append("\" type=\"").append(x.type)
                    // an OUT object must be created by the ruleset, or the compiler reports GBRED0040E
                    .append("\" initialValue=\"").append(x.direction.equals("OUT") ? "new " + x.type + "()" : "")
                    .append("\" verbalization=\"the ").append(x.name).append("\"/>\n");
        }
        return XML + "<ilog.rules.studio.model.base:VariableSet " + NS_XMI + " " + NS_BASE + ">\n  <name>" + name + "</name>\n"
                + "  <uuid>" + u + "</uuid>\n  <documentation><![CDATA[Variables for " + name + "]]></documentation>\n" + v
                + "</ilog.rules.studio.model.base:VariableSet>\n";
    }

    /** Linear ruleflow: one RuleTask per Pkg, in order. A Pkg name "a+b" puts packages a and b in the same task. */
    static String ruleflow(String name, List<Pkg> pkgs, String imports, String locale, String u) {
        List<String> tasks = new ArrayList<>(), nodes = new ArrayList<>(), trans = new ArrayList<>(), labels = new ArrayList<>();
        tasks.add("      <StartTask Identifier=\"task_0\"/>");
        for (int i = 1; i <= pkgs.size(); i++) {
            Pkg p = pkgs.get(i - 1);
            tasks.add("      <RuleTask ExecutionMode=\"" + p.mode + "\" Identifier=\"task_" + i + "\" Ordering=\"Default\">\n"
                    + "        <RuleList>\n" + Stream.of(p.name.split("\\+")).map(n -> "          <Package Name=\"" + n + "\"/>\n")
                            .collect(Collectors.joining()) + "        </RuleList>\n      </RuleTask>");
            labels.add("      <Data Name=\"node_" + i + "#label\">" + p.name + "</Data>");
        }
        int last = pkgs.size() + 1;
        tasks.add("      <StopTask Identifier=\"task_" + last + "\"/>");
        for (int i = 0; i <= last; i++) {
            nodes.add("      <TaskNode Identifier=\"node_" + i + "\" Task=\"task_" + i + "\"/>");
            if (i < last) trans.add("      <Transition Identifier=\"transition_" + i + "\" Source=\"node_" + i + "\" Target=\"node_" + (i + 1) + "\"/>");
        }
        return XML + "<ilog.rules.studio.model.ruleflow:RuleFlow " + NS_XMI + " "
                + "xmlns:ilog.rules.studio.model.ruleflow=\"http://ilog.rules.studio/model/ruleflow.ecore\">\n"
                + "  <name>" + name + "</name>\n  <uuid>" + u + "</uuid>\n  <locale>" + locale + "</locale>\n  <categories>any</categories>\n"
                + "  <rfModel>\n<Ruleflow xmlns=\"http://schemas.ilog.com/Rules/7.0/Ruleflow\">\n  <Body>\n"
                + "    <TaskList>\n" + String.join("\n", tasks) + "\n    </TaskList>\n    <NodeList>\n" + String.join("\n", nodes) + "\n    </NodeList>\n"
                + "    <TransitionList>\n" + String.join("\n", trans) + "\n    </TransitionList>\n  </Body>\n  <Resources>\n"
                + "    <ResourceSet Locale=\"" + locale + "\">\n" + String.join("\n", labels) + "\n    </ResourceSet>\n  </Resources>\n"
                + "  <Properties>\n    <imports><![CDATA[" + imports + "]]></imports>\n  </Properties>\n</Ruleflow>\n"
                + "  </rfModel>\n</ilog.rules.studio.model.ruleflow:RuleFlow>\n";
    }

    static String dop(String name, List<Var> vars, String rfl, Map<String, String> u) {
        String op = name + "Operation", vs = name + "Parameters";
        StringBuilder refs = new StringBuilder();
        for (Var x : vars) {
            refs.append("  <referencedVariables variableName=\"").append(x.name).append("\" variableSetName=\"").append(vs)
                    .append("\" direction=\"").append(x.direction).append("\">\n")
                    .append("    <variableSet href=\"../rules/").append(vs).append(".var#").append(u.get("var")).append("\"/>\n  </referencedVariables>\n");
        }
        return XML + "<com.ibm.rules.studio.model.decisionservice:Operation " + NS_XMI + " "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" " + NS_DS + " "
                + "xmlns:ilog.rules.studio.model.query.extractor=\"http://ilog.rules.studio/model/query/extractor.ecore\" "
                + "rulesetName=\"" + name + "Ruleset\" usingRuleflow=\"true\" ruleflowName=\"" + rfl + "\" targetRuleProjectName=\"" + name + "\">\n"
                + "  <name>" + op + "</name>\n  <uuid>" + u.get("dop") + "</uuid>\n" + refs
                + "  <ruleflow href=\"../rules/" + rfl + ".rfl#" + u.get("rfl") + "\"/>\n"
                + "  <extractor xsi:type=\"ilog.rules.studio.model.query.extractor:QueryExtractor\" name=\"" + op + "_extractor\" validator=\"Default Validator\"/>\n"
                + "  <targetRuleProject href=\"../../" + quote(name) + "#" + u.get("project") + "\"/>\n"
                + "</com.ibm.rules.studio.model.decisionservice:Operation>\n";
    }

    static String dep(String name, String version, Map<String, String> u) {
        String op = name + "Operation";
        String[][] policies = {
                {"Increment minor version numbers", " ruleset=\"INCREMENT_MINOR\" default=\"true\"",
                        "Updates the minor version for each ruleset. Makes the new version available but retains previous versions."},
                {"Use the base version numbers", "",
                        "Uses the numbers provided in the deployment configuration. Replaces the latest version of each ruleset with this release. Used for hot fixes or development."},
                {"The user can define the version numbers", " ruleset=\"MANUAL\"",
                        "Allows you to enter your own version numbers. Used for hot fixes or updates to an earlier release."}};
        StringBuilder pol = new StringBuilder();
        for (String[] p : policies) {
            pol.append("  <versionPolicies label=\"").append(p[0]).append('"').append(p[1]).append(" recurrent=\"true\">\n")
                    .append("    <description><![CDATA[").append(p[2]).append("]]></description>\n  </versionPolicies>\n");
        }
        return XML + "<com.ibm.rules.studio.model.decisionservice:Deployment " + NS_XMI + " " + NS_DS + " "
                + "ruleAppName=\"" + name + "\" managingXom=\"true\">\n  <name>" + name + "</name>\n  <uuid>" + u.get("dep") + "</uuid>\n"
                + "  <operations operationName=\"" + op + "\">\n    <operation href=\"" + op + ".dop#" + u.get("dop") + "\"/>\n"
                + "    <properties key=\"ruleset.version\">\n      <value><![CDATA[" + version + "]]></value>\n    </properties>\n"
                + "  </operations>\n" + pol + "</com.ibm.rules.studio.model.decisionservice:Deployment>\n";
    }

    static String b2xa(String u) {
        return XML + "<b2x:translation xmlns:b2x=\"http://schemas.ilog.com/JRules/1.3/Translation\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" "
                + "xsi:schemaLocation=\"http://schemas.ilog.com/JRules/1.3/Translation ilog/rules/schemas/1_3/b2x.xsd\">\n"
                + "    <id>" + u + "</id>\n    <lang>ARL</lang>\n</b2x:translation>\n";
    }

    /** Maven build of the XOM, same layout and jar as `odm xom`: src/ -> bin/, <xom>-1.0.0.jar next to the pom. */
    static String xomPom(String xom, String pkg) {
        StringBuilder deps = new StringBuilder();
        for (String[] j : JACKSON) {
            deps.append("        <dependency>\n            <groupId>com.fasterxml.jackson.").append(j[0]).append("</groupId>\n")
                    .append("            <artifactId>").append(j[1]).append("</artifactId>\n")
                    .append("            <version>${jackson.version}</version>\n        </dependency>\n");
        }
        return XML + "<!--\n  Optional Maven build of the XOM jar " + xom + "-1.0.0.jar, for users who prefer Maven.\n"
                + "  `odm xom` builds the same jar with only a JDK; nothing requires this file.\n"
                + "  Usage: mvn -q package      (Java 17 bytecode: loads on the JDK of every ODM 9.x release)\n-->\n"
                + "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"\n"
                + "         xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n"
                + "         xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd\">\n"
                + "    <modelVersion>4.0.0</modelVersion>\n\n"
                + "    <groupId>" + pkg + "</groupId>\n    <artifactId>" + xom + "</artifactId>\n    <version>1.0.0</version>\n"
                + "    <packaging>jar</packaging>\n\n"
                + "    <properties>\n        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>\n"
                + "        <maven.compiler.release>17</maven.compiler.release>\n"
                + "        <jackson.version>" + JACKSON_VERSION + "</jackson.version>\n"
                + "        <project.build.outputTimestamp>2026-01-01T00:00:00Z</project.build.outputTimestamp>\n    </properties>\n\n"
                + "    <dependencies>\n" + deps + "    </dependencies>\n\n"
                + "    <build>\n        <sourceDirectory>src</sourceDirectory>\n        <outputDirectory>bin</outputDirectory>\n"
                + "        <plugins>\n            <plugin>\n                <groupId>org.apache.maven.plugins</groupId>\n"
                + "                <artifactId>maven-compiler-plugin</artifactId>\n                <version>3.13.0</version>\n"
                + "            </plugin>\n            <plugin>\n                <groupId>org.apache.maven.plugins</groupId>\n"
                + "                <artifactId>maven-jar-plugin</artifactId>\n                <version>3.4.2</version>\n"
                + "                <configuration>\n                    <outputDirectory>${project.basedir}</outputDirectory>\n"
                + "                    <archive>\n                        <addMavenDescriptor>false</addMavenDescriptor>\n"
                + "                    </archive>\n                </configuration>\n            </plugin>\n"
                + "        </plugins>\n    </build>\n</project>\n";
    }

    static String brl(String name, String body, String locale, String u) {
        return XML + "<ilog.rules.studio.model.brl:ActionRule " + NS_XMI + " "
                + "xmlns:ilog.rules.studio.model.brl=\"http://ilog.rules.studio/model/brl.ecore\">\n"
                + "  <name>" + name + "</name>\n  <uuid>" + u + "</uuid>\n  <locale>" + locale + "</locale>\n"
                + "  <definition><![CDATA[" + body.strip() + "]]></definition>\n</ilog.rules.studio.model.brl:ActionRule>\n";
    }

    // ------------------------------------------------------------------------- init

    static int cmdInit(Args a) throws IOException {
        String name = a.get("name");
        if (!name.matches("[A-Za-z][A-Za-z0-9]*")) {
            throw new Fail("--name must be camelCase with no spaces/underscores, got '" + name + "'");
        }
        String xom = a.get("xom"), base = a.get("base"), pkg = a.get("package"), locale = a.get("locale");
        boolean f = a.flag("force");
        Path root = Paths.get(a.get("dir")).toAbsolutePath().normalize();
        Path xomDir = root.resolve(xom), rp = root.resolve(name);

        List<Var> vars = new ArrayList<>();
        for (String spec : a.all("var")) {
            String[] parts = spec.split(":");
            if (parts.length < 2) throw new Fail("--var must be name:Type[:IN|OUT|IN_OUT], got '" + spec + "'");
            String vtype = parts[1].contains(".") ? parts[1] : pkg + "." + parts[1];
            vars.add(new Var(parts[0], vtype, parts.length > 2 ? parts[2] : "IN_OUT"));
        }
        List<Pkg> pkgs = parsePkgs(a.get("packages"));
        Map<String, String> u = new HashMap<>();
        for (String k : List.of("project", "dop", "dep", "var", "rfl", "bom", "b2xa", "voc")) u.put(k, newUuid());

        // XOM project
        write(xomDir.resolve(".project"),
                eclipseProject(xom, "org.eclipse.jdt.core.javabuilder", List.of("org.eclipse.jdt.core.javanature"), List.of()), f);
        write(xomDir.resolve(".classpath"), xomClasspath(), f);
        write(xomDir.resolve("pom.xml"), xomPom(xom, pkg), f);
        Files.createDirectories(xomDir.resolve("src").resolve(pkg.replace('.', File.separatorChar)));
        Path lib = xomDir.resolve("lib");
        Files.createDirectories(lib);
        if (a.flag("fetch-jackson")) fetchJackson(lib);

        // Rule project
        write(rp.resolve(".project"),
                eclipseProject(name, "ilog.rules.studio.model.ruleBuilder",
                        List.of("ilog.rules.studio.model.decisionProject", "ilog.rules.studio.model.operationProject",
                                "ilog.rules.studio.model.ruleNature"), List.of(xom)), f);
        write(rp.resolve(".ruleproject"), ruleproject(name, xom, base, u), f);
        write(rp.resolve(".gitignore"), "output/\nreports/\n.syncEntries\n", f);
        for (String d : List.of("templates", "queries", "resources")) Files.createDirectories(rp.resolve(d));
        write(rp.resolve("bom").resolve(base + ".bom"),
                "property loadGetterSetterAsProperties \"true\"\nproperty origin \"xom:/" + name + "/" + xom + "\"\n"
                        + "property uuid \"" + u.get("bom") + "\"\npackage " + pkg + ";\n\n// TODO: class declarations\n", f);
        write(rp.resolve("bom").resolve(base + ".b2xa"), b2xa(u.get("b2xa")), f);
        write(rp.resolve("bom").resolve(base + "_" + locale + ".voc"),
                "# Vocabulary Properties\nuuid = " + u.get("voc") + "\n\n# TODO: concept labels and phrases\n", f);
        write(rp.resolve("rules").resolve(name + "Parameters.var"), varset(name + "Parameters", vars, u.get("var")), f);
        for (Pkg p : pkgs) write(rp.resolve("rules").resolve(p.name).resolve(".rulepackage"), rulepackage(p.name, newUuid()), f);
        String rfl = a.get("ruleflow");
        write(rp.resolve("rules").resolve(rfl + ".rfl"), ruleflow(rfl, pkgs, "use " + pkg + ";\n", locale, u.get("rfl")), f);
        write(rp.resolve("deployment").resolve(name + "Operation.dop"), dop(name, vars, rfl, u), f);
        write(rp.resolve("deployment").resolve(name + ".dep"), dep(name, a.get("version"), u), f);

        // Build properties (paths relative to the properties file's directory; the compiler resolves them from there)
        Path props = (a.get("props") != null ? Paths.get(a.get("props")) : root.resolve(name + ".properties")).toAbsolutePath().normalize();
        Path pdir = props.getParent();
        write(props, "project = " + relTo(rp, pdir) + "\noutput = " + relTo(rp.resolve("output"), pdir) + "\ndep = " + name + "\n"
                + "xom-classpath = " + relTo(xomDir.resolve(xom + "-1.0.0.jar"), pdir) + "\nembedded-xom = true\n", f);
        System.out.println("\nNext: write XOM classes in " + xomDir.resolve("src") + ", fill the .bom/.voc, add rules with "
                + "`odm rule`, then `odm xom " + rel(xomDir) + "`, `odm check " + rp + "` and `odm build " + props + "`.");

        // Tell now, not at the end, when the build would not be able to run.
        List<String> tried = new ArrayList<>();
        Path jar = findCompilerJar(a, root, tried);
        if (jar != null) {
            System.out.println("rules compiler: " + jar);
        } else {
            System.out.println("\nACTION REQUIRED (`odm build` cannot validate this project yet): " + installHelp(root, tried));
        }
        return 0;
    }

    /** Downloads the Jackson jars the XOM annotations need into lib/ (skips those already there). */
    static void fetchJackson(Path lib) throws IOException {
        Files.createDirectories(lib);
        for (String[] j : JACKSON) {
            Path dest = lib.resolve(j[1] + "-" + JACKSON_VERSION + ".jar");
            if (!Files.exists(dest)) {
                String url = "https://repo1.maven.org/maven2/com/fasterxml/jackson/" + j[0] + "/" + j[1] + "/"
                        + JACKSON_VERSION + "/" + j[1] + "-" + JACKSON_VERSION + ".jar";
                download(url, dest);
                System.out.println("fetched: " + dest);
            }
        }
    }

    static void download(String url, Path dest) throws IOException {
        Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
        try (InputStream in = URI.create(url).toURL().openStream()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
    }

    // ------------------------------------------------------------------------- rule

    static int cmdRule(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        String pkg = a.pos(1), name = a.pos(2);
        String body = a.get("file") != null ? read(Paths.get(a.get("file"))) : new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        if (body.isBlank()) throw new Fail("empty BAL body (pass --file or pipe it on stdin)");
        Path pdir = rp.resolve("rules").resolve(pkg);
        if (!Files.exists(pdir.resolve(".rulepackage"))) {
            write(pdir.resolve(".rulepackage"), rulepackage(pkg, newUuid()), false);
            System.out.println("note: new package '" + pkg + "' — add it to the ruleflow if it isn't there");
        }
        String fname = name.strip().replaceAll("[^A-Za-z0-9_-]+", "-").replaceAll("^-+|-+$", "").toLowerCase(Locale.ROOT);
        write(pdir.resolve(fname + ".brl"), brl(name, body, a.get("locale"), newUuid()), a.flag("force"));
        for (String msg : lintBal(body)) System.out.println("lint: " + msg);
        return 0;
    }

    // ------------------------------------------------------------------------- check

    static final Set<String> RESERVED_LABEL_TOKENS = Set.of("elapsed", "km", "distance", "travel", "speed", "minutes", "velocity",
            "span", "geolocation", "increase", "decrease", "by", "points", "notifications", "location");
    static final Object[][] BAL_PATTERNS = {
            {Pattern.compile("(>=|<=|==|!=|\\s>\\s|\\s<\\s)", Pattern.CASE_INSENSITIVE),
                    "use 'is at least/at most/more than/less than' or 'is'/'is not', not symbols"},
            {Pattern.compile("\\bis\\s+(not\\s+)?equal\\s+to\\b", Pattern.CASE_INSENSITIVE),
                    "'is equal to' fails ('January' expected) — use plain 'is' / 'is not'"},
            {Pattern.compile("\\bis\\s+in\\s*\\{", Pattern.CASE_INSENSITIVE), "use 'is one of { ... }', not 'is in { ... }'"},
            {Pattern.compile("\\bis\\s+not\\s+defined\\b", Pattern.CASE_INSENSITIVE), "'is not defined' is not BAL — use 'is not null'"},
            {Pattern.compile("\\bnot\\s*\\(", Pattern.CASE_INSENSITIVE), "negate with 'it is not true that ...', not 'not (...)'"},
    };
    static final Pattern STRING_LITERAL = Pattern.compile("\"[^\"\\n]*\"");
    static final Pattern THEN_BLOCK = Pattern.compile("\\bthen\\b(.*?)(\\belse\\b|$)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    static List<String> lintBal(String body) {
        List<String> out = new ArrayList<>();
        body = STRING_LITERAL.matcher(body).replaceAll("\"\""); // ignore operators inside string literals
        for (Object[] p : BAL_PATTERNS) {
            if (((Pattern) p[0]).matcher(body).find()) out.add((String) p[1]);
        }
        Matcher m = THEN_BLOCK.matcher(body);
        if (m.find()) {
            List<String> stmts = m.group(1).strip().lines().map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toList());
            if (!stmts.isEmpty() && !stmts.get(stmts.size() - 1).endsWith(";")) out.add("last 'then' statement must end with ';'");
            long actions = m.group(1).chars().filter(c -> c == ';').count();
            if (actions > 1) out.add("best practice: " + actions + " actions in 'then' — keep one action phrase per rule; "
                    + "wrap actions that always go together in a virtual BOM method");
            if (BAL_PRINT.matcher(m.group(1)).find()) out.add("best practice: remove 'print' (debugging only)");
            if (m.group(2) != null && !m.group(2).isEmpty()) out.add("best practice: no 'else' — write a positive rule and a negative rule");
        }
        String cond = BAL_IF_PART.matcher(body).find() ? group(BAL_IF_PART, body, 1) : "";
        if (BAL_OR.matcher(cond).find()) out.add("best practice: 'or' in conditions — split into one rule per alternative (conjunctions only)");
        return out;
    }

    static final Pattern BAL_PRINT = Pattern.compile("\\bprint\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern BAL_OR = Pattern.compile("\\bor\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern BAL_IF_PART = Pattern.compile("\\bif\\b(.*?)\\bthen\\b", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    static final int MAX_DT_ROWS = 500, MAX_B2X_STATEMENTS = 5, MAX_FLOW_TASKS = 10, MAX_FLOW_COMPLEXITY = 5;
    static final Pattern CDATA = Pattern.compile("<!\\[CDATA\\[(.*?)\\]\\]>", Pattern.DOTALL);
    static final Pattern PRIORITY = Pattern.compile("<priority>\\s*([^<\\s][^<]*)</priority>");
    static final Pattern RULE_TASK = Pattern.compile("<RuleTask\\b([^>]*)>(.*?)</RuleTask>", Pattern.DOTALL);

    static boolean isRuleArtifact(Path p) {
        String n = p.getFileName().toString();
        return Files.isRegularFile(p) && (n.endsWith(".brl") || n.endsWith(".dta"));
    }

    /** Design best practices (WARN only): package layout, rule style, decision tables, B2X, parameters, ruleflow. */
    static void bestPractices(Path rp, List<String> warns) throws IOException {
        Path rules = rp.resolve("rules");
        if (!Files.isDirectory(rules)) return;
        String bp = "best practice: ";

        List<Path> dirs;
        try (Stream<Path> s = Files.walk(rules)) {
            dirs = s.filter(Files::isDirectory).filter(d -> !d.getFileName().toString().startsWith(".")).sorted().collect(Collectors.toList());
        }
        Map<String, List<String>> byName = new TreeMap<>();
        for (Path d : dirs) {
            List<Path> direct;
            try (Stream<Path> s = Files.list(d)) {
                direct = s.filter(Odm::isRuleArtifact).sorted().collect(Collectors.toList());
            }
            String rd = relSlash(d, rp);
            if (d.equals(rules)) {
                for (Path p : direct) warns.add(relSlash(p, rp) + ": " + bp + "rule artifact at the rules/ root — move it into a rule package");
            } else if (Files.exists(d.resolve(".rulepackage"))) {
                boolean hasChildPkg, hasAny;
                try (Stream<Path> s = Files.list(d)) {
                    hasChildPkg = s.anyMatch(c -> Files.isDirectory(c) && Files.exists(c.resolve(".rulepackage")));
                }
                try (Stream<Path> s = Files.walk(d)) {
                    hasAny = s.anyMatch(Odm::isRuleArtifact);
                }
                if (!hasAny) warns.add(rd + ": " + bp + "empty rule package — add rules or delete it");
                if (hasChildPkg && !direct.isEmpty()) warns.add(rd + ": " + bp + "package has sub-packages and rules — put rules in leaf packages only");
            }
            for (Path p : direct) {
                String t = read(p), r = relSlash(p, rp);
                String n = group(NAME, t, 1);
                if (n != null) byName.computeIfAbsent(n.strip(), k -> new ArrayList<>()).add(r);
                String prio = group(PRIORITY, t, 1);
                if (prio != null && !prio.strip().equals("0")) warns.add(r + ": " + bp + "rule priority '" + prio.strip()
                        + "' — order rules with the ruleflow (or a task's rule list) instead");
                if (r.endsWith(".dta")) {
                    int rows = findAllWords(Pattern.compile("<ActionSet\\b"), t).size();
                    if (rows > MAX_DT_ROWS) warns.add(r + ": " + bp + rows + " rows (> " + MAX_DT_ROWS + ") — split the decision table");
                }
            }
        }
        byName.forEach((n, fs) -> {
            if (fs.size() > 1) warns.add(bp + "rule name '" + n + "' is used " + fs.size() + " times: " + String.join(", ", fs));
        });

        for (Path p : glob(rp.resolve("bom"), ".b2xa")) {
            Matcher m = CDATA.matcher(read(p));
            while (m.find()) {
                String code = STRING_LITERAL.matcher(m.group(1)).replaceAll("\"\"");
                long stmts = code.chars().filter(c -> c == ';').count();
                if (stmts > MAX_B2X_STATEMENTS) {
                    String first = code.strip().lines().findFirst().orElse("").strip();
                    warns.add(relSlash(p, rp) + ": " + bp + "B2X body with " + stmts + " statements (> " + MAX_B2X_STATEMENTS
                            + ") — move the logic into the XOM: " + first.substring(0, Math.min(60, first.length())));
                }
            }
        }

        int vars = 0;
        for (Path p : glob(rules, ".var")) vars += findAllWords(Pattern.compile("<variables\\b"), read(p)).size();
        if (vars > 2) warns.add(bp + vars + " variables in the project — keep ruleset parameters to one input and one output object");
        for (Path p : glob(rp.resolve("deployment"), ".dop")) {
            String t = read(p);
            long in = findAllWords(Pattern.compile("direction=\"(IN|IN_OUT)\""), t).size();
            long out = findAllWords(Pattern.compile("direction=\"(OUT|IN_OUT)\""), t).size();
            if (in > 1 || out > 1) warns.add(relSlash(p, rp) + ": " + bp + in + " input / " + out
                    + " output parameters — prefer one input and one output object");
        }

        for (Path p : glob(rules, ".rfl")) {
            String t = read(p), r = relSlash(p, rp);
            Set<String> modes = new TreeSet<>();
            Matcher m = RULE_TASK.matcher(t);
            int tasks = 0;
            while (m.find()) {
                tasks++;
                String attrs = m.group(1), body = m.group(2);
                String id = group(Pattern.compile("Identifier=\"([^\"]*)\""), attrs, 1);
                String mode = group(Pattern.compile("ExecutionMode=\"([^\"]*)\""), attrs, 1);
                modes.add(mode == null ? "RetePlus" : mode);
                String exit = group(Pattern.compile("ExitCriteria=\"([^\"]*)\""), attrs, 1);
                if (exit != null && !exit.equals("None")) warns.add(r + ": " + bp + id + " uses ExitCriteria=" + exit + " — hidden from business users");
                String ord = group(Pattern.compile("Ordering=\"([^\"]*)\""), attrs, 1);
                if (ord != null && !ord.equals("Default")) warns.add(r + ": " + bp + id + " uses Ordering=" + ord + " — hidden from business users");
                if (body.contains("<Select")) warns.add(r + ": " + bp + id + " has a dynamic filter (<Select>) — use packages instead");
                if (body.contains("<InitialActions") || body.contains("<FinalActions")) {
                    warns.add(r + ": " + bp + id + " has initial/final actions — hidden from business users");
                }
                if (body.contains("<Rule ")) warns.add(r + ": " + bp + id + " lists individual rules — reference packages unless the order is intentional");
            }
            modes.remove(MODE);
            if (!modes.isEmpty()) warns.add(r + ": " + bp + "rule tasks use " + modes + " — every task must use " + MODE
                    + " (rewrite with 'odm ruleflow')");
            int nodes = findAllWords(Pattern.compile("<(TaskNode|ForkNode|JoinNode|BranchNode)\\b"), t).size();
            int edges = findAllWords(Pattern.compile("<Transition\\b"), t).size();
            int complexity = edges - nodes + 2;
            if (tasks > MAX_FLOW_TASKS || complexity > MAX_FLOW_COMPLEXITY) warns.add(r + ": " + bp + tasks + " rule tasks, cyclomatic complexity "
                    + complexity + " — split into subflows (max " + MAX_FLOW_TASKS + " tasks, complexity " + MAX_FLOW_COMPLEXITY + ")");
        }
    }

    static final Set<String> UUID_EXTS = Set.of(".brl", ".var", ".rfl", ".dop", ".dep", ".ruleproject", ".rulepackage", ".dta",
            ".bom", ".b2xa", ".voc");
    static final Pattern[] UUID_PATTERNS = {
            Pattern.compile("<uuid>([^<]+)</uuid>"), Pattern.compile("property uuid \"([^\"]+)\""),
            Pattern.compile("<id>([^<]+)</id>"), Pattern.compile("^uuid\\s*=\\s*(\\S+)", Pattern.MULTILINE)};
    static final Pattern NAME = Pattern.compile("<name>([^<]+)</name>");
    static final Pattern UUID_TAG = Pattern.compile("<uuid>([^<]+)</uuid>");
    static final Pattern DEFINITION = Pattern.compile("<definition><!\\[CDATA\\[(.*?)\\]\\]></definition>", Pattern.DOTALL);
    static final Pattern DTA_PARAM = Pattern.compile("<Param><!\\[CDATA\\[([A-Za-z_][A-Za-z0-9_ ]*)\\]\\]></Param>");

    static String ext(Path p) {
        String n = p.getFileName().toString();
        int i = n.lastIndexOf('.');
        return i <= 0 ? n : n.substring(i); // ".rulepackage" -> ".rulepackage", like os.path.splitext fallback
    }

    static List<Path> glob(Path dir, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(suffix)
                    && !p.getFileName().toString().startsWith(".")).sorted().collect(Collectors.toList());
        }
    }

    static String stem(Path p) {
        String n = p.getFileName().toString();
        int i = n.lastIndexOf('.');
        return i <= 0 ? n : n.substring(0, i);
    }

    static int cmdCheck(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        boolean lint = !a.flag("no-lint");
        List<String> errs = new ArrayList<>(), warns = new ArrayList<>();

        Path rpf = rp.resolve(".ruleproject");
        if (!Files.exists(rpf)) throw new Fail("no .ruleproject in " + rp);

        // Project files, skipping hidden files/dirs (except .rulepackage/.ruleproject) and the output/ folder
        List<Path> files;
        try (Stream<Path> s = Files.walk(rp)) {
            files = s.filter(Files::isRegularFile).filter(p -> {
                Path r = rp.relativize(p);
                for (int i = 0; i < r.getNameCount(); i++) {
                    String seg = r.getName(i).toString();
                    boolean isFile = i == r.getNameCount() - 1;
                    if (seg.equals("output") && !isFile) return false;
                    if (seg.startsWith(".") && !(isFile && (seg.equals(".rulepackage") || seg.equals(".ruleproject")))) return false;
                }
                return true;
            }).sorted(Comparator.comparing(Path::toString)).collect(Collectors.toList());
        }

        List<String[]> ids = new ArrayList<>(); // {uuid, relative file}
        for (Path p : files) {
            String e = ext(p);
            if (!UUID_EXTS.contains(e)) continue;
            String t = read(p), r = relSlash(p, rp);
            for (Pattern up : UUID_PATTERNS) {
                String found = group(up, t, 1);
                if (found != null) {
                    ids.add(new String[]{found.strip(), r});
                    break;
                }
            }
            if (lint && e.equals(".brl")) {
                String d = group(DEFINITION, t, 1);
                if (d != null) for (String m : lintBal(d)) warns.add(r + ": " + m);
            }
            if (lint && e.equals(".dta")) {
                for (String v : findAll(DTA_PARAM, t)) {
                    if (!v.equals("true") && !v.equals("false")) warns.add(r + ": string Param '" + v + "' must be quoted: \"" + v + "\"");
                }
            }
        }
        Map<String, List<String>> byUuid = new LinkedHashMap<>();
        for (String[] i : ids) byUuid.computeIfAbsent(i[0], k -> new ArrayList<>()).add(i[1]);
        byUuid.forEach((i, fs) -> {
            if (fs.size() > 1) errs.add("duplicate UUID " + i + " in: " + String.join(", ", fs));
        });
        Map<String, String> byId = new HashMap<>();
        for (String[] i : ids) byId.put(i[0], i[1]);

        String rpt = read(rpf);
        String pname = group(NAME, rpt, 1), puuid = group(UUID_TAG, rpt, 1);
        if (pname == null || puuid == null) throw new Fail(".ruleproject has no <name> or <uuid>");
        if (pname.contains(" ")) warns.add("project name '" + pname + "' contains spaces — use camelCase");
        if (!rpt.contains("buildMode=\"DecisionEngine\"")) errs.add(".ruleproject: buildMode must be \"DecisionEngine\"");
        String mig = group(Pattern.compile("MigratedToOperationId=\"([^\"]*)\""), rpt, 1);

        Map<String, String[]> dopIds = new HashMap<>(); // file name -> {uuid, name}
        for (Path p : glob(rp.resolve("deployment"), ".dop")) {
            String t = read(p), r = relSlash(p, rp);
            dopIds.put(p.getFileName().toString(), new String[]{group(UUID_TAG, t, 1), group(NAME, t, 1)});
            String tr = group(Pattern.compile("<targetRuleProject href=\"[^#]*#([^\"]+)\""), t, 1);
            if (tr == null || !tr.equals(puuid)) errs.add(r + ": targetRuleProject UUID != .ruleproject uuid " + puuid);
            String trn = group(Pattern.compile("targetRuleProjectName=\"([^\"]*)\""), t, 1);
            if (trn == null || !trn.equals(pname)) errs.add(r + ": targetRuleProjectName != '" + pname + "'");
            Matcher hm = Pattern.compile("href=\"\\.\\./rules/([^\"#]+)#([^\"]+)\"").matcher(t);
            while (hm.find()) {
                String f = unquote(hm.group(1)), hu = hm.group(2);
                if (!("rules/" + f).equals(byId.get(hu))) errs.add(r + ": href rules/" + f + "#" + hu + " does not match that file's UUID");
            }
            String rfn = group(Pattern.compile("ruleflowName=\"([^\"]*)\""), t, 1);
            if (rfn != null && !Files.exists(rp.resolve("rules").resolve(rfn + ".rfl"))) {
                errs.add(r + ": ruleflowName '" + rfn + "' has no rules/" + rfn + ".rfl");
            }
        }
        if (mig != null && dopIds.values().stream().noneMatch(d -> mig.equals(d[0]))) {
            errs.add(".ruleproject: MigratedToOperationId does not match any .dop uuid");
        }

        Pattern opBlock = Pattern.compile("<operations\\b.*?</operations>", Pattern.DOTALL);
        for (Path p : glob(rp.resolve("deployment"), ".dep")) {
            String t = read(p), r = relSlash(p, rp);
            if (!Pattern.compile("ruleAppName=\"[^\"]+\"").matcher(t).find()) {
                errs.add(r + ": missing/empty ruleAppName (-> 'A RuleApp name cannot be empty')");
            }
            if (t.contains("<targets")) warns.add(r + ": remove <targets> (no target server in generated .dep)");
            Matcher bm = opBlock.matcher(t);
            while (bm.find()) {
                String block = bm.group();
                String on = group(Pattern.compile("operationName=\"([^\"]*)\""), block, 1);
                Matcher h = Pattern.compile("href=\"([^\"#]+)#([^\"]+)\"").matcher(block);
                if (!block.contains("key=\"ruleset.version\"")) errs.add(r + ": operation " + on + " lacks ruleset.version property");
                if (h.find()) {
                    String hf = unquote(h.group(1)), hu = h.group(2);
                    String[] d = dopIds.get(hf);
                    if (d == null || !hu.equals(d[0])) errs.add(r + ": operation href " + hf + "#" + hu + " != .dop uuid");
                    else if (!d[1].equals(on)) errs.add(r + ": operationName '" + on + "' != .dop name '" + d[1] + "'");
                }
            }
        }

        // Every ruleset variable must be declared by each operation, or Decision Center test runs fail with GBRED0040E
        Set<String> varNames = new TreeSet<>();
        for (Path p : glob(rp.resolve("rules"), ".var")) {
            Matcher vm = Pattern.compile("<variables\\b[^>]*\\bname=\"([^\"]+)\"").matcher(read(p));
            while (vm.find()) varNames.add(vm.group(1));
        }
        for (Path p : glob(rp.resolve("deployment"), ".dop")) {
            String t = read(p);
            for (String vn : varNames) {
                if (!Pattern.compile("<referencedVariables\\b[^>]*\\bvariableName=\"" + Pattern.quote(vn) + "\"").matcher(t).find()) {
                    errs.add(relSlash(p, rp) + ": variable '" + vn + "' is not declared in <referencedVariables> "
                            + "(GBRED0040E 'read but never written' when Decision Center builds the test archive)");
                }
            }
        }

        // OUT variables must be created by the ruleset, or the compiler reports GBRED0040E
        Map<String, String> outVars = new HashMap<>(); // variable name -> .dop file
        for (Path p : glob(rp.resolve("deployment"), ".dop")) {
            Matcher vm = Pattern.compile("<referencedVariables\\b[^>]*\\bvariableName=\"([^\"]+)\"[^>]*\\bdirection=\"OUT\"").matcher(read(p));
            while (vm.find()) outVars.put(vm.group(1), p.getFileName().toString());
        }
        for (Path p : glob(rp.resolve("rules"), ".var")) {
            Matcher vm = Pattern.compile("<variables\\b[^>]*>").matcher(read(p));
            while (vm.find()) {
                String tag = vm.group(), vn = group(Pattern.compile("\\bname=\"([^\"]+)\""), tag, 1);
                String type = group(Pattern.compile("\\btype=\"([^\"]+)\""), tag, 1), init = group(Pattern.compile("\\binitialValue=\"([^\"]*)\""), tag, 1);
                if (vn == null || !outVars.containsKey(vn) || (init != null && !init.isBlank()) || type == null || !type.contains(".")) continue;
                errs.add(relSlash(p, rp) + ": OUT variable '" + vn + "' has an empty initialValue (GBRED0040E at build) — set initialValue=\"new "
                        + type + "()\"");
            }
        }

        // Decision Center imports the archive as Eclipse projects: both need a .project, the XOM also a .classpath.
        String xomProj = xomName(rp);
        projectFileCheck(rp.resolve(".project"), pname, "rule project", errs);
        if (xomProj != null && Files.isDirectory(rp.resolveSibling(xomProj))) {
            Path xdir = rp.resolveSibling(xomProj);
            projectFileCheck(xdir.resolve(".project"), xomProj, "XOM project", errs);
            if (!Files.isRegularFile(xdir.resolve(".classpath"))) {
                errs.add(xomProj + "/.classpath missing: Decision Center cannot read the XOM project (run `odm fix " + rel(rp) + "`)");
            }
        }

        Map<String, JClass> xom = loadXom(xomSrc(rp, null));
        Path bomDir = rp.resolve("bom");
        List<String> b2x = glob(bomDir, ".b2xa").stream().map(Odm::stem).collect(Collectors.toList());
        List<String> vocs = glob(bomDir, ".voc").stream().map(p -> p.getFileName().toString()).collect(Collectors.toList());
        Pattern boolIs = Pattern.compile("public\\s+(?:readonly\\s+)?boolean\\s+(is[A-Z]\\w*)\\s*[;\\s]");
        Pattern reservedProp = Pattern.compile("\\s(operator|function|rule|package|import)\\s*;");
        for (Path bp : glob(bomDir, ".bom")) {
            String b = stem(bp);
            if (!b2x.contains(b)) errs.add("bom/" + b + ".b2xa missing (must share the .bom base name)");
            Pattern vocName = Pattern.compile(Pattern.quote(b) + "_[a-z]{2}_[A-Z]{2}\\.voc");
            if (vocs.stream().noneMatch(v -> vocName.matcher(v).matches())) {
                errs.add("bom/" + b + "_<locale>.voc missing (must share the .bom base name + locale suffix)");
            }
            String bt = read(bp);
            if (bt.stripLeading().startsWith("<")) errs.add("bom/" + b + ".bom is XML — must be text BRL format");
            Path b2xaFile = bomDir.resolve(b + ".b2xa");
            String b2xaText = Files.exists(b2xaFile) ? read(b2xaFile) : "";
            Set<String> checked = new TreeSet<>();
            for (String[] at : bomAttributes(bt)) {
                JClass c = xom.get(at[0]);
                if (c == null || c.inherits || b2xaText.contains("<name>" + at[1] + "</name>")) continue; // virtual or unknown
                checked.add(at[1]);
                String cap = Character.toUpperCase(at[1].charAt(0)) + at[1].substring(1);
                if (c.hasMethod("get" + cap, 0) || c.hasMethod("is" + cap, 0)) continue;
                String fix;
                if (at[1].matches("is[A-Z]\\w*") && c.hasMethod(at[1], 0)) {
                    fix = "B2X binds " + at[1] + "() to '" + Character.toLowerCase(at[1].charAt(2)) + at[1].substring(3) + "': rename the BOM property and its .voc keys";
                } else if (c.hasMethod(at[1], 0)) {
                    fix = at[1] + "() is not a JavaBean getter: rename it is" + cap + "() in the XOM";
                } else {
                    fix = "add get" + cap + "()/is" + cap + "() to the XOM, or give it a B2X body in the .b2xa";
                }
                errs.add("bom/" + b + ".bom: " + at[0] + "." + at[1] + " has no XOM getter (build fails at B2X mapping) — " + fix);
            }
            for (String m : findAll(boolIs, bt)) {
                if (checked.contains(m)) continue;
                warns.add("bom/" + b + ".bom: boolean '" + m + "' — B2X binds isX()/setX() to 'x', so the BOM name drops 'is'");
            }
            for (String m : findAll(reservedProp, bt)) errs.add("bom/" + b + ".bom: reserved keyword '" + m + "' used as a property name");
        }
        Pattern methodPhrase = Pattern.compile("[^#=]*\\(.*\\)#phrase\\.");
        Pattern placeholder = Pattern.compile("\\{[^}]*\\}"), word = Pattern.compile("[a-z/]+");
        for (String v : vocs) {
            for (String line : read(bomDir.resolve(v)).split("\\R")) {
                if (!methodPhrase.matcher(line).lookingAt()) continue; // method phrases only; property labels tolerate these
                String label = line.substring(line.indexOf('=') + 1);
                label = placeholder.matcher(label).replaceAll(" ");
                Set<String> bad = new TreeSet<>(findAllWords(word, label.toLowerCase(Locale.ROOT)));
                bad.retainAll(RESERVED_LABEL_TOKENS);
                if (!bad.isEmpty()) {
                    String s = line.strip();
                    warns.add("bom/" + v + ": reserved token(s) " + pyList(bad) + " in method phrase: " + s.substring(0, Math.min(100, s.length())));
                }
            }
        }

        for (Path p : glob(rp.resolve("rules"), ".rfl")) {
            for (String pkg : findAll(Pattern.compile("<Package Name=\"([^\"]+)\""), read(p))) {
                if (!Files.isDirectory(rp.resolve("rules").resolve(pkg))) {
                    errs.add(relSlash(p, rp) + ": package '" + pkg + "' has no rules/" + pkg + "/ directory");
                }
            }
        }

        Set<String> fake = placeholderUuids(rp);
        if (!fake.isEmpty()) {
            warns.add(fake.size() + " UUID(s) are not random (e.g. " + fake.iterator().next() + "): the same placeholder in another project"
                    + " breaks the Decision Center import; run `odm fix " + rel(rp) + " --new-uuids`");
        }

        if (lint) bestPractices(rp, warns);

        for (String w : warns) System.out.println("WARN  " + w);
        for (String e : errs) System.out.println("ERROR " + e);
        System.out.println("check: " + errs.size() + " error(s), " + warns.size() + " warning(s), " + ids.size() + " UUIDs");
        return errs.isEmpty() ? 0 : 1;
    }

    /** Name of the XOM Java project the .ruleproject points to (SystemXOMPathEntry), or null. */
    static String xomName(Path rp) throws IOException {
        if (!Files.exists(rp.resolve(".ruleproject"))) return null;
        return group(Pattern.compile("<entries[^>]*SystemXOMPathEntry\"[^>]*\\bname=\"([^\"]+)\""), read(rp.resolve(".ruleproject")), 1);
    }

    /** An Eclipse .project must exist and carry the expected project name. */
    static void projectFileCheck(Path f, String expected, String what, List<String> errs) throws IOException {
        String label = f.getParent().getFileName() + "/.project";
        if (!Files.isRegularFile(f)) {
            errs.add(label + " missing: Decision Center cannot import the " + what + " (run `odm fix <project>`)");
            return;
        }
        String n = group(NAME, read(f), 1);
        if (n == null || !n.strip().equals(expected)) {
            errs.add(label + ": <name> is '" + (n == null ? "" : n.strip()) + "', must be '" + expected + "' (run `odm fix <project>`)");
        }
    }

    static final Pattern BOM_CLASS = Pattern.compile("^\\s*(?:public\\s+)?(?:(?:final|abstract)\\s+)*(?:class|interface)\\s+(\\w+)");
    static final Pattern BOM_ATTR = Pattern.compile("^\\s*public\\s+(?!static\\b)(?:final\\s+)?(?:readonly\\s+)?([\\w.$]+)\\s+(\\w+)\\b(?!\\s*\\()");

    /** Instance attributes of a text BOM, as {simple class name, attribute name}. */
    static List<String[]> bomAttributes(String bom) {
        List<String[]> out = new ArrayList<>();
        String cls = null;
        for (String line : bom.split("\\R")) {
            Matcher c = BOM_CLASS.matcher(line);
            if (c.find()) { cls = c.group(1); continue; }
            Matcher m = BOM_ATTR.matcher(line);
            if (cls != null && m.find()) out.add(new String[] {cls, m.group(2)});
        }
        return out;
    }

    static List<String> findAllWords(Pattern p, String s) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(s);
        while (m.find()) out.add(m.group());
        return out;
    }

    static String pyList(Set<String> items) {
        return items.stream().map(s -> "'" + s + "'").collect(Collectors.joining(", ", "[", "]"));
    }

    // ------------------------------------------------------------------------- deps

    /** A vocabulary phrase of a BOM member, as the literal chunks that must appear in order in BAL text. */
    record Phrase(String cls, String member, boolean method, int arity, boolean action, List<Pattern> chunks, int weight) {}

    /** Data items ("Class.field") a rule reads in its conditions, reads in its actions, and writes. */
    static final class RuleInfo {
        final String id, pkg;
        final Set<String> condReads = new TreeSet<>(), actReads = new TreeSet<>(), writes = new TreeSet<>(), sets = new TreeSet<>();
        RuleInfo(String id, String pkg) { this.id = id; this.pkg = pkg; }
        Set<String> reads() {
            Set<String> r = new TreeSet<>(condReads);
            r.addAll(actReads);
            return r;
        }
    }

    record Effects(Set<String> reads, Set<String> writes) {}

    /** A XOM class, parsed just enough to know which of its fields each method reads and writes. */
    static final class JClass {
        final String name;
        final Set<String> fields = new TreeSet<>();
        final List<String[]> methods = new ArrayList<>(); // {name, arity, body}
        boolean inherits; // extends another class: getters may live in the superclass
        JClass(String name) { this.name = name; }

        boolean hasMethod(String n, int arity) {
            return methods.stream().anyMatch(md -> md[0].equals(n) && Integer.parseInt(md[1]) == arity);
        }
    }

    record Task(List<String> pkgs, String mode) {}

    static final Pattern VOC_PHRASE = Pattern.compile("^([\\w.$]+?)\\.(\\w+)(\\(([^)]*)\\))?#phrase\\.(navigation|action)\\s*=\\s*(.+)$");
    static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]*)\\}");
    static final Pattern J_FIELD = Pattern.compile(
            "(?m)^\\s*(?:(?:private|protected|public)\\s+)(?:(?:final|transient|volatile)\\s+)*([\\w<>\\[\\],.? ]+?)\\s+(\\w+)\\s*(?:=[^;]*)?;");
    static final Pattern J_METHOD = Pattern.compile(
            "(?:(?:public|protected|private|static|final|synchronized)\\s+)+([\\w<>\\[\\],.? ]+?)\\s+(\\w+)\\s*\\(([^)]*)\\)\\s*(?:throws\\s+[\\w.,\\s]+)?\\{");
    static final Pattern J_ASSIGN = Pattern.compile("(?:\\bthis\\.)?\\b(\\w+)\\s*=(?!=)");
    static final Pattern J_UPDATE = Pattern.compile("(?:\\bthis\\.)?\\b(\\w+)\\s*(?:[-+*/%&|^]=|\\+\\+|--)|(?:\\+\\+|--)\\s*(?:this\\.)?(\\w+)");
    static final Pattern J_MUTATE = Pattern.compile(
            "(?:\\bthis\\.)?\\b(\\w+)\\.(?:add|addAll|remove|removeAll|removeIf|clear|put|putAll|set|offer|push)\\s*\\(");
    static final Pattern J_CALL = Pattern.compile("(?<![.\\w])(?:this\\.)?(\\w+)\\s*\\(");
    static final Pattern J_IDENT = Pattern.compile("\\b(\\w+)\\b");

    static Pattern chunk(String text) {
        return Pattern.compile("(?<![\\w'])" + Arrays.stream(text.strip().split("\\s+")).map(Pattern::quote).collect(Collectors.joining("\\s+"))
                + "(?![\\w'])", Pattern.CASE_INSENSITIVE);
    }

    static List<Phrase> vocPhrases(Path rp) throws IOException {
        List<Phrase> out = new ArrayList<>();
        for (Path voc : glob(rp.resolve("bom"), ".voc")) {
            for (String line : read(voc).split("\\R")) {
                Matcher m = VOC_PHRASE.matcher(line.strip());
                if (!m.matches()) continue;
                String cls = m.group(1).substring(m.group(1).lastIndexOf('.') + 1);
                boolean method = m.group(3) != null, action = m.group(5).equals("action");
                int arity = !method || m.group(4).isBlank() ? 0 : m.group(4).split(",").length;
                String tpl = m.group(6).strip();
                // In a navigation phrase, {label} is the member's own words ({this} and {0} are arguments); in an action it is the value.
                if (!action) tpl = PLACEHOLDER.matcher(tpl).replaceAll(r -> r.group(1).equals("this") || r.group(1).matches("\\d+")
                        ? "{" + r.group(1) + "}" : Matcher.quoteReplacement(r.group(1)));
                List<Pattern> chunks = new ArrayList<>();
                int weight = 0;
                for (String c : PLACEHOLDER.split(tpl)) {
                    if (c.isBlank()) continue;
                    chunks.add(chunk(c));
                    weight += c.strip().length();
                }
                if (!chunks.isEmpty()) out.add(new Phrase(cls, m.group(2), method, arity, action, chunks, weight));
            }
        }
        out.sort(Comparator.comparingInt((Phrase p) -> -p.weight));
        return out;
    }

    /** Spans of the phrase's chunks, in order, from position 0; null if it does not occur. */
    static List<int[]> matchPhrase(Phrase p, CharSequence s) {
        List<int[]> spans = new ArrayList<>();
        int pos = 0;
        for (Pattern c : p.chunks) {
            Matcher m = c.matcher(s);
            if (!m.find(pos)) return null;
            spans.add(new int[] {m.start(), m.end()});
            pos = m.end();
        }
        return spans;
    }

    static void mask(StringBuilder s, List<int[]> spans) {
        for (int[] sp : spans) for (int i = sp[0]; i < sp[1]; i++) s.setCharAt(i, ' ');
    }

    /** XOM source directory of a rule project: --xom, else the XOM project named in .ruleproject, next to the rule project. */
    static Path xomSrc(Path rp, String override) throws IOException {
        List<Path> cands = new ArrayList<>();
        if (override != null) cands.add(Paths.get(override).toAbsolutePath().normalize());
        if (Files.exists(rp.resolve(".ruleproject"))) {
            String t = read(rp.resolve(".ruleproject"));
            for (String n : findAll(Pattern.compile("<entries[^>]*XOMPathEntry\"[^>]*\\bname=\"([^\"]+)\""), t)) cands.add(rp.resolveSibling(n));
            for (String n : findAll(Pattern.compile("origin=\"xom:/[^/\"]+/([^\"]+)\""), t)) cands.add(rp.resolveSibling(n));
        }
        for (Path c : cands) {
            if (Files.isDirectory(c.resolve("src"))) return c.resolve("src");
            if (override != null && Files.isDirectory(c)) return c;
        }
        return null;
    }

    static Map<String, JClass> loadXom(Path src) throws IOException {
        Map<String, JClass> out = new HashMap<>();
        if (src == null) return out;
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList());
        }
        for (Path f : files) {
            String t = read(f).replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ")
                    .replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"").replaceAll("'(?:\\\\.|[^'\\\\])'", "' '");
            JClass c = new JClass(stem(f));
            c.inherits = Pattern.compile("\\bclass\\s+" + Pattern.quote(c.name) + "\\b[^{]*\\bextends\\b").matcher(t).find()
                    || t.contains("lombok");
            Matcher m = J_FIELD.matcher(t);
            while (m.find()) if (!m.group(1).matches(".*\\b(static|return|new)\\b.*")) c.fields.add(m.group(2));
            m = J_METHOD.matcher(t);
            while (m.find()) {
                if (m.group(1).matches(".*\\b(new|return|else)\\b.*")) continue;
                int open = m.end() - 1, depth = 0, i = open;
                for (; i < t.length(); i++) {
                    if (t.charAt(i) == '{') depth++;
                    else if (t.charAt(i) == '}' && --depth == 0) break;
                }
                String params = m.group(3);
                while (params.matches("(?s).*<[^<>]*>.*")) params = params.replaceAll("<[^<>]*>", "");
                c.methods.add(new String[] {m.group(2), String.valueOf(params.isBlank() ? 0 : params.split(",").length),
                        t.substring(open + 1, Math.min(i, t.length()))});
            }
            out.put(c.name, c);
        }
        return out;
    }

    /** Fields of c a method reads and writes, following calls to c's own methods. arity < 0 matches any overload. */
    static Effects effects(JClass c, String name, int arity, Set<String> stack) {
        Set<String> reads = new TreeSet<>(), writes = new TreeSet<>();
        boolean found = false;
        for (String[] md : c.methods) {
            if (!md[0].equals(name) || (arity >= 0 && Integer.parseInt(md[1]) != arity)) continue;
            found = true;
            String body = md[2];
            Matcher m = J_UPDATE.matcher(body);
            while (m.find()) {
                String f = m.group(1) != null ? m.group(1) : m.group(2);
                if (c.fields.contains(f)) { writes.add(f); reads.add(f); }
            }
            m = J_MUTATE.matcher(body);
            while (m.find()) if (c.fields.contains(m.group(1))) writes.add(m.group(1));
            StringBuilder rest = new StringBuilder(body);
            m = J_ASSIGN.matcher(body);
            while (m.find()) {
                if (!c.fields.contains(m.group(1))) continue;
                writes.add(m.group(1));
                for (int i = m.start(); i < m.end(); i++) rest.setCharAt(i, ' ');
            }
            m = J_IDENT.matcher(rest);
            while (m.find()) if (c.fields.contains(m.group(1)) && !J_MUTATE.matcher(rest.substring(m.start())).lookingAt()) reads.add(m.group(1));
            m = J_CALL.matcher(body);
            while (m.find()) {
                String callee = m.group(1);
                if (callee.equals(name) || stack.contains(callee)) continue;
                stack.add(callee);
                Effects e = effects(c, callee, -1, stack);
                if (e != null) { reads.addAll(e.reads); writes.addAll(e.writes); }
            }
        }
        return found ? new Effects(reads, writes) : null;
    }

    static Set<String> qualify(String cls, Set<String> fields) {
        return fields.stream().map(f -> cls + "." + f).collect(Collectors.toCollection(TreeSet::new));
    }

    /** Items a navigation phrase reads: the field, or what a computed getter / method reads in the XOM. */
    static Set<String> readItems(Phrase p, Map<String, JClass> xom) {
        JClass c = xom.get(p.cls);
        String fallback = p.cls + "." + p.member + (p.method ? "()" : "");
        if (c == null || (!p.method && c.fields.contains(p.member))) return Set.of(fallback);
        String cap = Character.toUpperCase(p.member.charAt(0)) + p.member.substring(1);
        Effects e = p.method ? effects(c, p.member, p.arity, new TreeSet<>()) : effects(c, "get" + cap, 0, new TreeSet<>());
        if (e == null && !p.method) e = effects(c, "is" + cap, 0, new TreeSet<>());
        return e == null || e.reads.isEmpty() ? Set.of(fallback) : qualify(p.cls, e.reads);
    }

    /** Items an action phrase writes: the attribute, or the fields the XOM method changes. */
    static Set<String> writeItems(Phrase p, Map<String, JClass> xom) {
        if (!p.method) return Set.of(p.cls + "." + p.member);
        JClass c = xom.get(p.cls);
        Effects e = c == null ? null : effects(c, p.member, p.arity, new TreeSet<>());
        return e == null || e.writes.isEmpty() ? Set.of(p.cls + "." + p.member + "()") : qualify(p.cls, e.writes);
    }

    /** Navigation reads in s (longest phrases first, each match masked so shorter phrases can't reuse its words). */
    static List<Map.Entry<Integer, Set<String>>> scanReads(StringBuilder s, List<Phrase> phrases, Map<String, JClass> xom) {
        List<Map.Entry<Integer, Set<String>>> out = new ArrayList<>();
        for (Phrase p : phrases) {
            if (p.action) continue;
            List<int[]> sp;
            while ((sp = matchPhrase(p, s)) != null) {
                out.add(Map.entry(sp.get(0)[0], readItems(p, xom)));
                mask(s, sp);
            }
        }
        return out;
    }

    static String clean(String bal) {
        return bal.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"").replaceAll("'[^'\\n]*'", "'v'");
    }

    static void analyze(RuleInfo r, String cond, String act, List<Phrase> phrases, Map<String, JClass> xom) {
        for (Map.Entry<Integer, Set<String>> e : scanReads(new StringBuilder(clean(cond)), phrases, xom)) r.condReads.addAll(e.getValue());
        for (String stmt : clean(act).split(";")) {
            StringBuilder s = new StringBuilder(stmt);
            boolean acted = false;
            for (Phrase p : phrases) {
                if (!p.action) continue;
                List<int[]> sp = matchPhrase(p, s);
                if (sp == null) continue;
                Set<String> w = writeItems(p, xom);
                r.writes.addAll(w);
                if (!p.method) r.sets.addAll(w);
                mask(s, sp);
                acted = true;
                break;
            }
            List<Map.Entry<Integer, Set<String>>> reads = scanReads(s, phrases, xom);
            // Built-in BAL actions on a member with no action phrase: `set <target> to ...`, `add/remove ... to/from <target>`.
            Matcher verb = Pattern.compile("^\\s*(set|add|remove)\\b", Pattern.CASE_INSENSITIVE).matcher(stmt);
            Map.Entry<Integer, Set<String>> target = null;
            if (!acted && verb.find() && !reads.isEmpty()) {
                int after = 0;
                if (!verb.group(1).equalsIgnoreCase("set")) {
                    Matcher to = Pattern.compile("\\b(to|from)\\b", Pattern.CASE_INSENSITIVE).matcher(stmt);
                    while (to.find()) after = to.end();
                }
                for (Map.Entry<Integer, Set<String>> e : reads) {
                    if (e.getKey() >= after && (target == null || e.getKey() < target.getKey())) target = e;
                }
                if (target != null) {
                    r.writes.addAll(target.getValue());
                    if (verb.group(1).equalsIgnoreCase("set")) r.sets.addAll(target.getValue());
                }
            }
            for (Map.Entry<Integer, Set<String>> e : reads) if (e != target) r.actReads.addAll(e.getValue());
        }
    }

    static String cdataText(String xml, String section) {
        String sec = group(Pattern.compile("(?s)<" + section + ">(.*?)</" + section + ">"), xml, 1);
        if (sec == null) return "";
        return String.join(" ;\n", findAll(Pattern.compile("(?s)<!\\[CDATA\\[(.*?)\\]\\]>"), sec)).replaceAll("<[^>]*>", " x ");
    }

    static List<RuleInfo> loadRules(Path rp, List<Phrase> phrases, Map<String, JClass> xom) throws IOException {
        Path rules = rp.resolve("rules");
        List<Path> files;
        try (Stream<Path> s = Files.walk(rules)) {
            files = s.filter(p -> p.toString().endsWith(".brl") || p.toString().endsWith(".dta")).sorted().collect(Collectors.toList());
        }
        List<RuleInfo> out = new ArrayList<>();
        for (Path f : files) {
            String pkg = relSlash(f.getParent(), rules).replace('/', '.');
            RuleInfo r = new RuleInfo(pkg + "/" + stem(f), pkg);
            String t = read(f);
            if (f.toString().endsWith(".brl")) {
                String body = group(Pattern.compile("(?s)<definition><!\\[CDATA\\[(.*?)\\]\\]></definition>"), t, 1);
                if (body == null) continue;
                Matcher then = Pattern.compile("\\bthen\\b", Pattern.CASE_INSENSITIVE).matcher(body);
                boolean has = then.find();
                analyze(r, has ? body.substring(0, then.start()) : body, has ? body.substring(then.end()) : "", phrases, xom);
            } else {
                analyze(r, cdataText(t, "Preconditions") + " ;\n" + cdataText(t, "ConditionDefinitions"), cdataText(t, "ActionDefinitions"), phrases, xom);
            }
            out.add(r);
        }
        return out;
    }

    static Path findRuleflow(Path rp, String name) throws IOException {
        Path rules = rp.resolve("rules");
        if (name != null) return rules.resolve(name.endsWith(".rfl") ? name : name + ".rfl");
        for (Path dop : glob(rp.resolve("deployment"), ".dop")) {
            String n = group(Pattern.compile("ruleflowName=\"([^\"]*)\""), read(dop), 1);
            if (n != null && Files.exists(rules.resolve(n + ".rfl"))) return rules.resolve(n + ".rfl");
        }
        List<Path> all = glob(rules, ".rfl");
        return all.size() == 1 ? all.get(0) : null;
    }

    static List<Task> flowTasks(String rfl) {
        List<Task> out = new ArrayList<>();
        Matcher m = Pattern.compile("(?s)<RuleTask([^>]*)>(.*?)</RuleTask>").matcher(rfl);
        while (m.find()) {
            String mode = group(Pattern.compile("ExecutionMode=\"(\\w+)\""), m.group(1), 1);
            out.add(new Task(findAll(Pattern.compile("<Package Name=\"([^\"]+)\""), m.group(2)), mode == null ? "RetePlus" : mode));
        }
        return out;
    }

    static String items(Set<String> s) {
        List<String> l = new ArrayList<>(s);
        return l.size() <= 3 ? String.join(", ", l) : String.join(", ", l.subList(0, 3)) + " (+" + (l.size() - 3) + ")";
    }

    /** Strongly connected components (Tarjan), each sorted by name. */
    static List<List<String>> sccs(List<String> nodes, Map<String, Set<String>> g) {
        Map<String, Integer> idx = new HashMap<>(), low = new HashMap<>();
        List<String> stack = new ArrayList<>();
        Set<String> on = new java.util.HashSet<>();
        List<List<String>> out = new ArrayList<>();
        int[] counter = {0};
        var visit = new Object() {
            void accept(String v) {
                idx.put(v, counter[0]);
                low.put(v, counter[0]++);
                stack.add(v);
                on.add(v);
                for (String w : g.getOrDefault(v, Set.of())) {
                    if (!idx.containsKey(w)) { accept(w); low.put(v, Math.min(low.get(v), low.get(w))); }
                    else if (on.contains(w)) low.put(v, Math.min(low.get(v), idx.get(w)));
                }
                if (low.get(v).equals(idx.get(v))) {
                    List<String> comp = new ArrayList<>();
                    String w;
                    do { w = stack.remove(stack.size() - 1); on.remove(w); comp.add(w); } while (!w.equals(v));
                    java.util.Collections.sort(comp);
                    out.add(comp);
                }
            }
        };
        for (String v : nodes) if (!idx.containsKey(v)) visit.accept(v);
        return out;
    }

    static int cmdDeps(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.isDirectory(rp.resolve("rules"))) throw new Fail(rp + " is not a rule project (no rules/ directory)");
        List<Phrase> phrases = vocPhrases(rp);
        Path src = xomSrc(rp, a.get("xom"));
        Map<String, JClass> xom = loadXom(src);
        List<RuleInfo> rules = loadRules(rp, phrases, xom);
        if (rules.isEmpty()) throw new Fail("no .brl or .dta rules under " + rp.resolve("rules"));
        Path rflPath = findRuleflow(rp, a.get("ruleflow"));
        List<Task> flow = rflPath != null && Files.exists(rflPath) ? flowTasks(read(rflPath)) : List.of();
        Map<String, Integer> taskOf = new HashMap<>();
        for (int i = 0; i < flow.size(); i++) for (String p : flow.get(i).pkgs) taskOf.putIfAbsent(p, i);

        System.out.println("rules: " + rules.size() + ", vocabulary phrases: " + phrases.size() + ", XOM: "
                + (src != null ? rel(src) + " (" + xom.size() + " classes)" : "not found (method effects unknown; pass --xom)"));
        System.out.println("ruleflow: " + (flow.isEmpty() ? "none" : stem(rflPath) + ": " + flow.stream()
                .map(t -> String.join("+", t.pkgs) + ":" + t.mode).collect(Collectors.joining(" -> "))));

        List<String> warns = new ArrayList<>(), errs = new ArrayList<>();
        for (RuleInfo r : rules) {
            if (r.reads().isEmpty() && r.writes.isEmpty()) warns.add(r.id + ": no vocabulary phrase recognized; its dependencies are unknown");
        }
        if (a.flag("verbose")) {
            System.out.println("\nreads / writes per rule:");
            for (RuleInfo r : rules) {
                System.out.println("  " + r.id);
                if (!r.condReads.isEmpty()) System.out.println("      if:     " + String.join(", ", r.condReads));
                if (!r.actReads.isEmpty()) System.out.println("      uses:   " + String.join(", ", r.actReads));
                if (!r.writes.isEmpty()) System.out.println("      writes: " + String.join(", ", r.writes));
            }
        }

        // Rule graph: A -> B when B reads something A writes (B must run after A). A value B's own package also writes is
        // shared state (a status moving PENDING -> APPROVE -> REVIEW, a guard like "if X is null, set X"): the ruleflow
        // order decides it, so it is reported as an overwrite, not as a dependency.
        Map<String, RuleInfo> byId = new LinkedHashMap<>();
        for (RuleInfo r : rules) byId.put(r.id, r);
        Map<String, Set<String>> pkgWrites = new HashMap<>(), settersOf = new java.util.TreeMap<>();
        for (RuleInfo r : rules) {
            pkgWrites.computeIfAbsent(r.pkg, k -> new TreeSet<>()).addAll(r.writes);
            for (String w : r.sets) settersOf.computeIfAbsent(w, k -> new TreeSet<>()).add(r.pkg);
        }
        Map<String, Map<String, Set<String>>> edges = new LinkedHashMap<>();
        for (RuleInfo x : rules) {
            for (RuleInfo y : rules) {
                if (x == y) continue;
                Set<String> on = new TreeSet<>(x.writes);
                on.retainAll(y.reads());
                on.removeAll(x.pkg.equals(y.pkg) ? y.writes : pkgWrites.get(y.pkg));
                if (!on.isEmpty()) edges.computeIfAbsent(x.id, k -> new LinkedHashMap<>()).put(y.id, on);
            }
        }

        List<String> pkgs = rules.stream().map(r -> r.pkg).distinct()
                .sorted(Comparator.comparingInt((String p) -> taskOf.getOrDefault(p, Integer.MAX_VALUE)).thenComparing(p -> p))
                .collect(Collectors.toList());
        Map<String, Set<String>> pg = new HashMap<>(), pOn = new LinkedHashMap<>();
        Map<String, List<String>> intra = new LinkedHashMap<>();
        edges.forEach((x, ys) -> ys.forEach((y, on) -> {
            String px = byId.get(x).pkg, py = byId.get(y).pkg;
            if (px.equals(py)) {
                intra.computeIfAbsent(px, k -> new ArrayList<>()).add(short_(x) + " -> " + short_(y) + "  [" + items(on) + "]");
            } else {
                pg.computeIfAbsent(px, k -> new TreeSet<>()).add(py);
                pOn.computeIfAbsent(px + " -> " + py, k -> new TreeSet<>()).addAll(on);
            }
        }));

        System.out.println("\npackage dependencies (writer -> reader):");
        if (pOn.isEmpty()) System.out.println("  none");
        pOn.forEach((k, on) -> System.out.println("  " + k + "  [" + items(on) + "]"));
        if (!intra.isEmpty()) {
            System.out.println("\ndependencies inside a package:");
            intra.forEach((p, l) -> { System.out.println("  " + p + ":"); l.forEach(e -> System.out.println("    " + e)); });
        }
        List<String> shared = new ArrayList<>();
        settersOf.forEach((w, ps) -> { if (ps.size() > 1) shared.add(w + " (" + String.join(", ", ps) + ")"); });
        if (!shared.isEmpty()) {
            System.out.println("\nset by several packages (the last task to set it wins):");
            shared.forEach(x -> System.out.println("  " + x));
        }

        // Check the current ruleflow against the graph.
        if (!flow.isEmpty()) {
            for (String p : pkgs) if (!taskOf.containsKey(p)) errs.add("package '" + p + "' has rules but is not in the ruleflow: they never run");
            Map<String, Set<String>> late = new LinkedHashMap<>(), lateBy = new LinkedHashMap<>();
            edges.forEach((x, ys) -> ys.forEach((y, on) -> {
                Integer tx = taskOf.get(byId.get(x).pkg), ty = taskOf.get(byId.get(y).pkg);
                if (tx == null || ty == null || tx <= ty) return;
                String k = y + " (task " + (ty + 1) + ")";
                late.computeIfAbsent(k, z -> new TreeSet<>()).addAll(on);
                lateBy.computeIfAbsent(k, z -> new TreeSet<>()).add(x + " (task " + (tx + 1) + ")");
            }));
            late.forEach((k, on) -> errs.add(k + " reads " + items(on) + " before it is written by " + String.join(", ", lateBy.get(k))));
            for (int i = 0; i < flow.size(); i++) {
                Task t = flow.get(i);
                List<String> own = t.pkgs.stream().filter(intra::containsKey).collect(Collectors.toList());
                if (!own.isEmpty()) {
                    warns.add("task " + (i + 1) + " (" + String.join("+", t.pkgs) + ", " + t.mode + "): rules read what other rules of the same "
                            + "task write (see 'dependencies inside a package'); split the package so the order is explicit");
                }
                Map<String, Set<String>> setters = new java.util.TreeMap<>();
                for (RuleInfo r : rules) {
                    if (!t.pkgs.contains(r.pkg)) continue;
                    for (String x : r.sets) setters.computeIfAbsent(x, k -> new TreeSet<>()).add(short_(r.id));
                }
                final int n = i + 1;
                setters.forEach((x, rs) -> {
                    if (rs.size() > 1) warns.add("task " + n + ": " + x + " is set by " + rs.size() + " rules (" + items(rs)
                            + "); if several fire, the result depends on rule order unless their conditions exclude each other");
                });
            }
        }
        System.out.println();
        for (String w : warns) System.out.println("WARN  " + w);
        for (String e : errs) System.out.println("ERROR " + e);

        // Suggested ruleflow: packages in dependency order; mutually dependent packages share one task.
        List<List<String>> comps = sccs(pkgs, pg);
        Map<String, Integer> compOf = new HashMap<>();
        for (int i = 0; i < comps.size(); i++) for (String p : comps.get(i)) compOf.put(p, i);
        Map<Integer, Set<Integer>> cg = new HashMap<>();
        int[] indeg = new int[comps.size()];
        pg.forEach((p, qs) -> qs.forEach(q -> {
            int cp = compOf.get(p), cq = compOf.get(q);
            if (cp != cq && cg.computeIfAbsent(cp, k -> new java.util.HashSet<>()).add(cq)) indeg[cq]++;
        }));
        Comparator<Integer> prio = Comparator.comparingInt((Integer c) -> comps.get(c).stream()
                .mapToInt(p -> taskOf.getOrDefault(p, Integer.MAX_VALUE)).min().orElse(Integer.MAX_VALUE)).thenComparing(c -> comps.get(c).get(0));
        java.util.PriorityQueue<Integer> ready = new java.util.PriorityQueue<>(prio);
        for (int i = 0; i < comps.size(); i++) if (indeg[i] == 0) ready.add(i);
        List<String> spec = new ArrayList<>(), notes = new ArrayList<>();
        while (!ready.isEmpty()) {
            int c = ready.poll();
            List<String> comp = new ArrayList<>(comps.get(c));
            comp.sort(Comparator.comparingInt((String p) -> taskOf.getOrDefault(p, Integer.MAX_VALUE)).thenComparing(p -> p));
            boolean inner = comp.size() > 1 || comp.stream().anyMatch(intra::containsKey);
            spec.add(String.join("+", comp) + ":" + MODE);
            if (comp.size() > 1) {
                notes.add(String.join(" and ", comp) + " depend on each other; they share one task for now. Move the rules behind the "
                        + "backward edges above so the dependency runs one way, then give each package its own task.");
            } else if (inner) {
                notes.add(comp.get(0) + " has rules depending on each other; Fastpath does not re-evaluate them, so split it: "
                        + layers(comp.get(0), rules, edges));
            }
            for (int d : cg.getOrDefault(c, Set.of())) if (--indeg[d] == 0) ready.add(d);
        }
        String current = flow.stream().map(t -> String.join("+", t.pkgs) + ":" + t.mode).collect(Collectors.joining(","));
        String suggested = String.join(",", spec);
        System.out.println("\nsuggested ruleflow: " + String.join(" -> ", spec));
        for (String n : notes) System.out.println("  note: " + n);
        if (suggested.equals(current)) System.out.println("the current ruleflow already follows the dependencies.");
        else System.out.println("apply with:\n  odm ruleflow " + rel(rp) + " --packages " + suggested);
        return errs.isEmpty() ? 0 : 1;
    }

    static String short_(String id) {
        return id.substring(id.indexOf('/') + 1);
    }

    /** Rules of one package grouped by depth in its internal dependency graph. */
    static String layers(String pkg, List<RuleInfo> rules, Map<String, Map<String, Set<String>>> edges) {
        List<String> ids = rules.stream().filter(r -> r.pkg.equals(pkg)).map(r -> r.id).collect(Collectors.toList());
        Map<String, Integer> indeg = new HashMap<>(), depth = new HashMap<>();
        for (String id : ids) indeg.put(id, 0);
        for (String x : ids) for (String y : edges.getOrDefault(x, Map.of()).keySet()) if (indeg.containsKey(y)) indeg.merge(y, 1, Integer::sum);
        List<String> queue = ids.stream().filter(id -> indeg.get(id) == 0).collect(Collectors.toList());
        for (String id : queue) depth.put(id, 0);
        for (int i = 0; i < queue.size(); i++) {
            String x = queue.get(i);
            for (String y : edges.getOrDefault(x, Map.of()).keySet()) {
                if (!indeg.containsKey(y)) continue;
                depth.merge(y, depth.get(x) + 1, Math::max);
                if (indeg.merge(y, -1, Integer::sum) == 0) queue.add(y);
            }
        }
        if (queue.size() < ids.size()) return "not possible, its rules form a cycle (a rule chain rewrites what it reads)";
        Map<Integer, List<String>> byDepth = new java.util.TreeMap<>();
        depth.forEach((id, d) -> byDepth.computeIfAbsent(d, k -> new ArrayList<>()).add(id.substring(id.indexOf('/') + 1)));
        List<String> parts = new ArrayList<>();
        byDepth.forEach((d, l) -> { java.util.Collections.sort(l); parts.add("[" + String.join(", ", l) + "]"); });
        return String.join(" -> ", parts);
    }

    // ------------------------------------------------------------------------- ruleflow

    /** Why a ruleflow is more than start -> rule tasks -> stop in a line (branches, guards, subflows); null if it is linear. */
    static String nonLinear(String rfl) {
        for (String task : findAll(Pattern.compile("<(\\w+Task)\\b"), rfl)) {
            if (!Set.of("StartTask", "RuleTask", "StopTask").contains(task)) return "has a " + task;
        }
        for (String node : findAll(Pattern.compile("<(\\w+Node)\\b"), rfl)) if (!node.equals("TaskNode")) return "has a " + node;
        if (Pattern.compile("<Transition\\b[^>]*[^/]>").matcher(rfl).find()) return "has conditional transitions";
        List<String> sources = findAll(Pattern.compile("<Transition\\b[^>]*\\bSource=\"([^\"]+)\""), rfl);
        if (sources.size() != new TreeSet<>(sources).size()) return "branches";
        for (String body : findAll(Pattern.compile("(?s)<RuleTask\\b[^>]*>(.*?)</RuleTask>"), rfl)) {
            if (Pattern.compile("<(?!/?RuleList\\b|Package\\b)\\w+").matcher(body).find()) return "has task-level settings (actions, selects or rule lists)";
        }
        return null;
    }

    static int cmdRuleflow(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        Path rfl = findRuleflow(rp, a.get("name"));
        if (rfl == null || !Files.exists(rfl)) {
            throw new Fail("no ruleflow to update in " + rp.resolve("rules") + (a.get("name") == null ? " (pass --name)" : ""));
        }
        String t = read(rfl);
        String name = group(Pattern.compile("<name>([^<]*)</name>"), t, 1), uuid = group(Pattern.compile("<uuid>([^<]*)</uuid>"), t, 1);
        String locale = group(Pattern.compile("<locale>([^<]*)</locale>"), t, 1);
        String imports = group(Pattern.compile("(?s)<imports><!\\[CDATA\\[(.*?)\\]\\]></imports>"), t, 1);
        if (uuid == null) throw new Fail(rel(rfl) + " has no <uuid>");
        String why = nonLinear(t);
        if (why != null && !a.flag("force")) {
            throw new Fail(rel(rfl) + " is not a plain sequence of rule tasks (" + why + "); rewriting it would lose that. "
                    + "Edit it in Rule Designer, or pass --force to replace it anyway.");
        }
        List<Pkg> pkgs = parsePkgs(a.get("packages"));
        Set<String> listed = new TreeSet<>();
        for (Pkg p : pkgs) {
            for (String n : p.name.split("\\+")) {
                if (!listed.add(n)) throw new Fail("package '" + n + "' is listed twice");
                if (!Files.isDirectory(rp.resolve("rules").resolve(n))) throw new Fail("package '" + n + "' has no rules/" + n + "/ directory");
            }
        }
        List<String> dropped;
        try (Stream<Path> s = Files.list(rp.resolve("rules"))) {
            dropped = s.filter(Files::isDirectory).filter(d -> !listed.contains(d.getFileName().toString())).filter(d -> {
                try (Stream<Path> w = Files.walk(d)) {
                    return w.anyMatch(f -> f.toString().endsWith(".brl") || f.toString().endsWith(".dta"));
                } catch (IOException e) {
                    return true;
                }
            }).map(d -> d.getFileName().toString()).sorted().collect(Collectors.toList());
        }
        if (!dropped.isEmpty()) {
            String msg = "package(s) with rules not in --packages, so they would never run: " + String.join(", ", dropped);
            if (!a.flag("force")) throw new Fail(msg + " (pass --force if that is intended)");
            System.out.println("WARN  " + msg);
        }
        write(rfl, ruleflow(name != null ? name : stem(rfl), pkgs, imports != null ? imports : "", locale != null ? locale : "en_US", uuid), true);
        System.out.println("ruleflow " + stem(rfl) + ": " + pkgs.stream().map(p -> p.name + ":" + p.mode).collect(Collectors.joining(" -> ")));
        return 0;
    }

    // ------------------------------------------------------------------------- xom

    static int cmdXom(Args a) throws IOException {
        Path xd = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        String name = xd.getFileName().toString();
        List<String> srcs;
        try (Stream<Path> s = Files.isDirectory(xd.resolve("src")) ? Files.walk(xd.resolve("src")) : Stream.empty()) {
            srcs = s.filter(p -> p.toString().endsWith(".java")).map(Path::toString).sorted().collect(Collectors.toList());
        }
        if (srcs.isEmpty()) throw new Fail("no .java files under " + xd.resolve("src"));
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) throw new Fail("no Java compiler in this runtime (" + System.getProperty("java.home") + ") — run odm with a JDK, not a JRE");

        // The XOM bytecode must load on the compiler's JDK (and on RES, which may be older): refuse a --release
        // above the JDK of the ODM release when the compiler jar is available.
        int release = Integer.parseInt(a.get("release"));
        Path jar = findCompilerJar(a, xd.getParent(), new ArrayList<>());
        if (jar != null) {
            OdmRelease r = odmRelease(jar);
            if (release > r.jdk()) {
                throw new Fail("--release " + release + " is newer than Java " + r.jdk() + " required by ODM " + r.version()
                        + ": the XOM would not load (bad major version). Use --release 17.");
            }
        }

        // The XOM classes use Jackson annotations: fetch the jars when init ran without --fetch-jackson.
        boolean usesJackson = false;
        for (String src : srcs) usesJackson |= read(Paths.get(src)).contains("com.fasterxml.jackson");
        if (usesJackson && glob(xd.resolve("lib"), ".jar").stream().noneMatch(p -> p.getFileName().toString().startsWith("jackson-annotations"))) {
            System.out.println("no Jackson jars in " + rel(xd.resolve("lib")) + ": fetching Jackson " + JACKSON_VERSION);
            fetchJackson(xd.resolve("lib"));
        }

        Path bin = xd.resolve("bin");
        deleteTree(bin);
        String cp = glob(xd.resolve("lib"), ".jar").stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("--release", a.get("release"), "-d", bin.toString()));
        if (!cp.isEmpty()) args.addAll(List.of("-cp", cp));
        args.addAll(srcs);
        // --release 17 by default: the lowest JDK of any ODM 9.x release, so the jar also loads on an older RES
        ByteArrayOutputStream diag = new ByteArrayOutputStream();
        int rc = javac.run(null, diag, diag, args.toArray(new String[0]));
        if (rc != 0) throw new Fail(diag.toString(StandardCharsets.UTF_8));

        Path out = xd.resolve(name + "-1.0.0.jar");
        writeJar(bin, out);
        System.out.println("compiled " + srcs.size() + " source file(s) -> " + rel(out));
        return 0;
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).collect(Collectors.toList())) Files.delete(p);
        }
    }

    static void writeJar(Path bin, Path out) throws IOException {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(new Attributes.Name("Created-By"), "odm " + VERSION);
        List<Path> entries;
        try (Stream<Path> s = Files.walk(bin)) {
            entries = s.filter(p -> !p.equals(bin)).sorted().collect(Collectors.toList());
        }
        try (OutputStream fo = Files.newOutputStream(out); JarOutputStream jar = new JarOutputStream(fo, mf)) {
            for (Path p : entries) {
                String n = bin.relativize(p).toString().replace(File.separatorChar, '/');
                if (Files.isDirectory(p)) {
                    jar.putNextEntry(new JarEntry(n + "/"));
                } else {
                    jar.putNextEntry(new JarEntry(n));
                    Files.copy(p, jar);
                }
                jar.closeEntry();
            }
        }
    }

    // ------------------------------------------------------------------------- build

    static Path skillDir() {
        try {
            URL loc = Odm.class.getProtectionDomain().getCodeSource().getLocation();
            // scripts/odm.jar, scripts/Odm.java in source-launch mode, or scripts/target/classes under Maven: the skill is
            // the nearest folder above that holds SKILL.md (else, as before, the parent of scripts/).
            Path p = Paths.get(loc.toURI()).toAbsolutePath();
            for (Path d = p.getParent(); d != null; d = d.getParent()) if (Files.isRegularFile(d.resolve("SKILL.md"))) return d;
            return p.getParent().getParent();
        } catch (Exception | Error e) {
            return null;
        }
    }

    static final Path PROJECT_COMPILER = Paths.get("buildcommand", "rules-compiler", "rules-compiler.jar");

    /**
     * The rules-compiler.jar to use, or null. Search order: buildcommand/rules-compiler/ in the working directory and in
     * the project root (never in parent directories), --jar, $ODM_RULES_COMPILER, <skill>/tools. Every path looked at
     * is added to tried.
     */
    static Path findCompilerJar(Args a, Path projectRoot, List<String> tried) {
        Set<Path> dirs = new LinkedHashSet<>();
        dirs.add(Paths.get("").toAbsolutePath().normalize());
        if (projectRoot != null) dirs.add(projectRoot.toAbsolutePath().normalize());
        List<Path> candidates = new ArrayList<>();
        for (Path d : dirs) candidates.add(d.resolve(PROJECT_COMPILER));
        if (a.get("jar") != null) candidates.add(Paths.get(a.get("jar")).toAbsolutePath());
        String env = System.getenv("ODM_RULES_COMPILER");
        if (env != null && !env.isEmpty()) candidates.add(Paths.get(env).toAbsolutePath());
        Path sd = skillDir();
        if (sd != null) candidates.add(sd.resolve("tools").resolve("rules-compiler.jar"));
        for (Path c : candidates) {
            if (Files.isRegularFile(c)) return c;
            tried.add(c.toString());
        }
        return null;
    }

    /** What to do when no compiler is found: one command, so agents don't search the disk or improvise. */
    static String installHelp(Path projectRoot, List<String> tried) {
        Path root = (projectRoot != null ? projectRoot : Paths.get("")).toAbsolutePath().normalize();
        Path sd = skillDir();
        String odm = sd == null ? "odm" : "java -jar " + sd.resolve("scripts").resolve("odm.jar");
        return "no rules compiler found. Tried:\n  - " + String.join("\n  - ", tried)
                + "\nDo NOT search the file system for rules-compiler.jar. Install it now with:\n  " + odm + " compiler --dir " + root
                + "\nIt copies it from $ODM_HOME when set, otherwise extracts it from the ODM Docker image, into "
                + root.resolve(PROJECT_COMPILER).getParent() + ".";
    }

    static final Pattern RELEVANT = Pattern.compile("ERROR|Error|BUILD|RuleApp|Exception|aborted|WARN");

    /** ODM release (major.minor) -> the JDK its rules compiler must run on. Only 9.x is supported. */
    static final Map<String, Integer> ODM_JDK = Map.of("9.0", 17, "9.5", 21, "9.6", 21, "9.7", 25);

    /** ODM version of a rules-compiler.jar and the JDK it requires, read from its manifest (no ODM class is loaded). */
    record OdmRelease(String version, int jdk) {}

    static OdmRelease odmRelease(Path jar) throws IOException {
        Attributes at;
        try (JarFile jf = new JarFile(jar.toFile())) {
            Manifest mf = jf.getManifest();
            if (mf == null) throw new Fail("no MANIFEST.MF in " + jar + ": cannot tell which ODM release it is");
            at = mf.getMainAttributes();
        }
        String ver = at.getValue("Implementation-Version");
        if (ver == null) ver = at.getValue("Specification-Version");
        if (ver == null) throw new Fail("no Implementation-Version/Specification-Version in the manifest of " + jar);
        Matcher m = Pattern.compile("^(\\d+)\\.(\\d+)").matcher(ver);
        if (!m.find()) throw new Fail("cannot parse ODM version '" + ver + "' from " + jar);
        String mm = m.group(1) + "." + m.group(2);
        Integer jdk = ODM_JDK.get(mm);
        if (jdk != null) return new OdmRelease(ver, jdk);
        if (!m.group(1).equals("9")) {
            throw new Fail("ODM " + ver + " (" + jar + ") is not supported: odm only handles ODM 9.x ("
                    + String.join(", ", new TreeSet<>(ODM_JDK.keySet())) + ")");
        }
        // A 9.x release newer than the table: trust the JDK it was built with.
        Integer built = javaFeature(at.getValue("Build-Jdk"));
        if (built == null) throw new Fail("ODM " + ver + " is not in the ODM/JDK table and its manifest has no Build-Jdk");
        System.err.println("WARN  ODM " + ver + " is not in the ODM/JDK table; using its Build-Jdk (" + built + ")");
        return new OdmRelease(ver, built);
    }

    /** Feature release of a Java version string: "21.0.10" -> 21, "1.8.0_402" -> 8. */
    static Integer javaFeature(String v) {
        if (v == null) return null;
        Matcher m = Pattern.compile("^\\s*(?:1\\.)?(\\d+)").matcher(v);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    /** Feature release of a JDK home, from its release file; null if it is not a JDK with bin/java. */
    static Integer jdkFeature(Path home) {
        if (home == null || !Files.isRegularFile(javaBin(home))) return null;
        try {
            for (String l : Files.readAllLines(home.resolve("release"), StandardCharsets.UTF_8)) {
                if (l.startsWith("JAVA_VERSION=")) return javaFeature(l.substring(13).replace("\"", ""));
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    static Path javaBin(Path home) {
        return home.resolve("bin").resolve(System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
    }

    static Path envPath(String name) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? null : Paths.get(v);
    }

    /**
     * Find a JDK whose feature release is exactly {@code want}. Order: $ODM_JAVA_HOME, /usr/libexec/java_home (macOS),
     * SDKMAN, $JAVA_HOME. A mismatched $ODM_JAVA_HOME is an error, not skipped: it is an explicit choice.
     */
    static Path findJdk(int want, String odmVersion) throws IOException {
        List<String> tried = new ArrayList<>();
        Path odmHome = envPath("ODM_JAVA_HOME");
        if (odmHome != null) {
            Integer f = jdkFeature(odmHome);
            if (f != null && f == want) return odmHome;
            throw new Fail("ODM_JAVA_HOME=" + odmHome + " is " + (f == null ? "not a JDK" : "Java " + f)
                    + ", but ODM " + odmVersion + " requires Java " + want + ". Point ODM_JAVA_HOME to a JDK " + want + " or unset it.");
        }
        tried.add("$ODM_JAVA_HOME (unset)");

        Path javaHome = Paths.get("/usr/libexec/java_home");
        if (Files.isExecutable(javaHome)) {
            try {
                Process p = new ProcessBuilder(javaHome.toString(), "-v", String.valueOf(want)).redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (p.waitFor() == 0 && !out.isEmpty()) {
                    Path h = Paths.get(out.lines().reduce((x, y) -> y).orElse(out));
                    Integer f = jdkFeature(h);
                    if (f != null && f == want) return h;
                    tried.add("/usr/libexec/java_home -v " + want + " -> " + h + " (Java " + f + ")");
                } else {
                    tried.add("/usr/libexec/java_home -v " + want + " (none)");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Fail("interrupted while running /usr/libexec/java_home");
            }
        }

        Path sdk = envPath("SDKMAN_DIR");
        if (sdk == null) sdk = Paths.get(System.getProperty("user.home"), ".sdkman");
        Path cands = sdk.resolve("candidates").resolve("java");
        if (Files.isDirectory(cands)) {
            try (Stream<Path> s = Files.list(cands)) {
                List<Path> hits = s.filter(p -> !p.getFileName().toString().equals("current"))
                        .filter(p -> { Integer f = jdkFeature(p); return f != null && f == want; })
                        .sorted(Comparator.reverseOrder()).collect(Collectors.toList());
                if (!hits.isEmpty()) return hits.get(0);
            }
            tried.add("SDKMAN " + cands + " (no Java " + want + ")");
        } else {
            tried.add("SDKMAN (not installed)");
        }

        Path jh = envPath("JAVA_HOME");
        if (jh != null) {
            Integer f = jdkFeature(jh);
            if (f != null && f == want) return jh;
            tried.add("$JAVA_HOME=" + jh + " (" + (f == null ? "not a JDK" : "Java " + f) + ")");
        } else {
            tried.add("$JAVA_HOME (unset)");
        }
        throw new Fail("ODM " + odmVersion + " requires Java " + want + " (exact), but none was found. Tried:\n  - "
                + String.join("\n  - ", tried)
                + "\nInstall a JDK " + want + " or set ODM_JAVA_HOME to one.");
    }

    static Path compilerJar(Args a, Path start) {
        List<String> tried = new ArrayList<>();
        Path jar = findCompilerJar(a, start, tried);
        if (jar == null) throw new Fail(installHelp(start, tried));
        return jar;
    }

    static int cmdJdk(Args a) throws IOException {
        Path jar = compilerJar(a, null);
        OdmRelease r = odmRelease(jar);
        System.out.println("rules compiler: " + jar);
        System.out.println("ODM version:    " + r.version());
        System.out.println("required Java:  " + r.jdk());
        Path home = findJdk(r.jdk(), r.version());
        System.out.println("JDK:            " + home);
        return 0;
    }

    static final String ODM_IMAGE = "icr.io/cpopen/odm-k8s/odm";
    static final String ODM_IMAGE_BUILDCOMMAND = "/opt/ibm/wlp/usr/servers/defaultServer/apps/decisioncenter.war/assets/buildcommand.zip";

    // ------------------------------------------------------------------------- IBM license

    static final String ODM_IMAGE_LICENSES = "/opt/ibm/wlp/usr/servers/defaultServer/apps/licenses";
    static final Path PROJECT_LICENSES = Paths.get("buildcommand", "licenses");

    /** The user accepted the ODM license: --accept-license, or LICENSE=accept as for the ODM image itself. */
    static boolean licenseAccepted(Args a) {
        return a.flag("accept-license") || "accept".equalsIgnoreCase(System.getenv("LICENSE"));
    }

    /**
     * Copies the ODM license terms of the image (container id) into <root>/buildcommand/licenses, in the user's language
     * when the image has it, else in English, and returns the file.
     */
    static Path copyImageLicense(String docker, String id, String tag, Path root) throws IOException {
        Path dir = Files.createDirectories(root.resolve(PROJECT_LICENSES));
        String lang = Locale.getDefault().getLanguage();
        for (String l : lang.isEmpty() || lang.equals("en") ? List.of("en") : List.of(lang, "en")) {
            Path out = dir.resolve("ODM-" + tag + "-license-" + l + ".txt");
            try {
                exec(docker, "cp", id + ":" + ODM_IMAGE_LICENSES + "/Lic_" + l + ".txt", out.toString());
                return out;
            } catch (Fail missing) {
                // no license in that language: try English
            }
        }
        throw new Fail("no license terms found in " + ODM_IMAGE_LICENSES + " of the ODM image: nothing was installed");
    }

    /** "IBM Operational Decision Manager for Developers V9.6 (5725-B69)", read from a license file; null if absent. */
    static String licensedProgram(Path license) {
        try {
            List<String> lines = Files.readAllLines(license, StandardCharsets.UTF_8);
            for (int i = 0; i + 1 < lines.size(); i++) {
                if (lines.get(i).startsWith("Program Name")) return lines.get(i + 1).strip();
            }
        } catch (IOException e) {
            // unreadable or not UTF-8: no program name
        }
        return null;
    }

    /** Stops an install until the user has accepted the license. */
    static Fail licenseRequired(String what, Path license, String command) {
        String program = license == null ? null : licensedProgram(license);
        return new Fail(what + " is IBM-licensed" + (program == null ? "" : ": " + program) + ". Nothing was installed.\n"
                + (license != null ? "Read the license terms: " + license + "\n" : "Read the license terms of your ODM distribution.\n")
                + "The user must accept them. Once they have, run again with --accept-license (or with LICENSE=accept, as for the ODM image):\n  "
                + command + " --accept-license");
    }

    /** Records who accepted what, next to the installed jars. */
    static void recordLicenseAcceptance(Path dir, String source, Path license) throws IOException {
        Files.writeString(dir.resolve("LICENSE-ACCEPTED.txt"),
                "IBM license terms accepted on " + java.time.OffsetDateTime.now().withNano(0) + " by " + System.getProperty("user.name")
                        + " (" + (System.getenv("LICENSE") != null && "accept".equalsIgnoreCase(System.getenv("LICENSE")) ? "LICENSE=accept" : "--accept-license") + ")\n"
                        + "Source: " + source + "\n"
                        + (license != null ? "Terms: " + license + "\n" : ""),
                StandardCharsets.UTF_8);
    }

    static String odmCommand(String sub, Path root) {
        Path sd = skillDir();
        return (sd == null ? "odm" : "java -jar " + sd.resolve("scripts").resolve("odm.jar")) + " " + sub + " --dir " + root;
    }

    /** Installs rules-compiler.jar into <dir>/buildcommand/rules-compiler: from $ODM_HOME if it has one, else from the ODM Docker image. */
    static int cmdCompiler(Args a) throws IOException {
        Path root = Paths.get(a.get("dir")).toAbsolutePath().normalize();
        Path dest = root.resolve(PROJECT_COMPILER);
        if (Files.isRegularFile(dest) && !a.flag("force")) {
            System.out.println("already installed: " + dest + " (ODM " + odmRelease(dest).version() + "; --force to replace)");
            return 0;
        }
        Files.createDirectories(dest.getParent());
        Path part = dest.resolveSibling(dest.getFileName() + ".part");

        String home = a.get("odm-home") != null ? a.get("odm-home") : System.getenv("ODM_HOME");
        Path fromHome = home == null || home.isEmpty() ? null : Paths.get(home).toAbsolutePath().resolve(PROJECT_COMPILER);
        String source = null; // set when the jar comes from the image: the license was accepted here
        Path acceptedLicense = null;
        if (fromHome != null && Files.isRegularFile(fromHome)) {
            Files.copy(fromHome, part, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("copied from ODM install: " + fromHome);
        } else {
            System.out.println(fromHome == null ? "ODM_HOME not set" : "no rules-compiler.jar under ODM_HOME (" + fromHome + ")");
            String tag = imageTag(a.get("tag"));
            String image = ODM_IMAGE + ":" + tag;
            String docker = containerTool();
            System.out.println("extracting it from the ODM Docker image " + image + " (" + docker + "; pulls it when the registry has a newer one, starts no server)");
            // create (not run) a container: the zip is a plain file of the image, so no server, ports or startup wait
            // tags move (latest, and each 9.x tag with its fix packs): always check the registry so a stale local copy is not used
            String id = exec(docker, "create", "--pull", "always", image).strip();
            Path zip = Files.createTempFile("buildcommand", ".zip");
            try {
                Path license = copyImageLicense(docker, id, tag, root);
                if (!licenseAccepted(a)) throw licenseRequired("rules-compiler.jar", license, odmCommand("compiler", root) + (tag.equals("latest") ? "" : " --tag " + tag));
                source = image;
                acceptedLicense = license;
                exec(docker, "cp", id + ":" + ODM_IMAGE_BUILDCOMMAND, zip.toString());
                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip.toFile())) {
                    ZipEntry e = zf.getEntry("rules-compiler/rules-compiler.jar");
                    if (e == null) throw new Fail("no rules-compiler/rules-compiler.jar in buildcommand.zip of " + image);
                    try (InputStream in = zf.getInputStream(e)) {
                        Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            } finally {
                Files.deleteIfExists(zip);
                try {
                    exec(docker, "rm", id);
                } catch (Fail ignored) {
                    System.out.println("WARN  could not remove container " + id);
                }
            }
        }
        OdmRelease r = odmRelease(part);
        Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
        if (source != null) recordLicenseAcceptance(dest.getParent(), source, acceptedLicense);
        System.out.println("rules compiler: " + dest);
        System.out.println("ODM version:    " + r.version());
        System.out.println("required Java:  " + r.jdk());
        try {
            System.out.println("JDK:            " + findJdk(r.jdk(), r.version()));
        } catch (Fail f) {
            System.out.println("WARN  " + f.getMessage());
        }
        System.out.println("Do not commit buildcommand/rules-compiler/: it is IBM-licensed.");
        return 0;
    }

    // ------------------------------------------------------------------------- decision-runner

    static final Path PROJECT_DECISION_RUNNER = Paths.get("buildcommand", "decision-runner");
    static final String ODM_IMAGE_DECISION_RUNNER = "/opt/ibm/wlp/usr/servers/defaultServer/apps/DecisionRunner.war";

    /**
     * The Decision Runner jars run-tests needs (J2SE session, RESService, Scenario/Test, Jackson, batch and JCA APIs),
     * as file-name patterns so that other fix packs match, with the number of jars each pattern must find.
     */
    static final Map<String, Integer> DECISION_RUNNER_JARS = new LinkedHashMap<>();
    static {
        DECISION_RUNNER_JARS.put("jrules-engine-.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("jrules-res-.*execution.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("continuous-decision-improvement-core-.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("continuous-decision-improvement-runtime-.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("jackson-(core|databind|annotations)-.*\\.jar", 3);
        DECISION_RUNNER_JARS.put("javax\\.batch-api.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("javax\\.inject.*\\.jar", 1);
        DECISION_RUNNER_JARS.put("(jakarta|javax)\\.resource-api.*\\.jar", 1);
    }

    /** The jars of DecisionRunner.war/WEB-INF/lib that run-tests needs; fails, naming what is missing, when one is absent. */
    static List<String> selectDecisionRunnerJars(Collection<String> names) {
        List<String> picked = new ArrayList<>(), missing = new ArrayList<>();
        for (Map.Entry<String, Integer> e : DECISION_RUNNER_JARS.entrySet()) {
            List<String> hit = names.stream().filter(n -> n.matches(e.getKey())).sorted().collect(Collectors.toList());
            if (hit.size() < e.getValue()) missing.add(e.getKey() + (e.getValue() > 1 ? " (" + e.getValue() + " jars)" : ""));
            picked.addAll(hit);
        }
        if (!missing.isEmpty()) {
            throw new Fail("DecisionRunner.war has no jar matching: " + String.join(", ", missing)
                    + ". This ODM release is not supported by run-tests' Decision Runner mode: use --engine rules-compiler");
        }
        return picked;
    }

    /** The jrules-engine jar of a Decision Runner runtime directory, or null when the directory holds none. */
    static Path decisionRunnerEngine(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return null;
        for (Path j : glob(dir, ".jar")) if (j.getFileName().toString().startsWith("jrules-engine-")) return j;
        return null;
    }

    /**
     * The installed Decision Runner runtime, or null. Search order, as for the compiler: buildcommand/decision-runner
     * in the working directory and in the project root, --decision-runner, $ODM_DECISION_RUNNER.
     */
    static Path findDecisionRunner(Args a, Path projectRoot, List<String> tried) throws IOException {
        Set<Path> candidates = new LinkedHashSet<>();
        candidates.add(Paths.get("").toAbsolutePath().normalize().resolve(PROJECT_DECISION_RUNNER));
        if (projectRoot != null) candidates.add(projectRoot.toAbsolutePath().normalize().resolve(PROJECT_DECISION_RUNNER));
        if (a.get("decision-runner") != null) candidates.add(Paths.get(a.get("decision-runner")).toAbsolutePath().normalize());
        String env = System.getenv("ODM_DECISION_RUNNER");
        if (env != null && !env.isEmpty()) candidates.add(Paths.get(env).toAbsolutePath().normalize());
        for (Path c : candidates) {
            if (decisionRunnerEngine(c) != null) return c;
            tried.add(c.toString());
        }
        return null;
    }

    static String decisionRunnerHelp(Path projectRoot, List<String> tried) {
        Path root = (projectRoot != null ? projectRoot : Paths.get("")).toAbsolutePath().normalize();
        Path sd = skillDir();
        String odm = sd == null ? "odm" : "java -jar " + sd.resolve("scripts").resolve("odm.jar");
        return "no Decision Runner runtime found. Tried:\n  - " + String.join("\n  - ", tried)
                + "\nInstall it with:\n  " + odm + " decision-runner --dir " + root
                + "\nor run on the rules compiler's engine with --engine rules-compiler.";
    }

    /** Installs the Decision Runner jars run-tests needs into <dir>/buildcommand/decision-runner, from the ODM image or a DecisionRunner.war. */
    static int cmdDecisionRunner(Args a) throws IOException {
        Path root = Paths.get(a.get("dir")).toAbsolutePath().normalize();
        Path dest = root.resolve(PROJECT_DECISION_RUNNER);
        Path installed = decisionRunnerEngine(dest);
        if (installed != null && !a.flag("force")) {
            System.out.println("already installed: " + dest + " (ODM " + odmRelease(installed).version() + "; --force to replace)");
            return 0;
        }
        Path tmp = Files.createTempDirectory("odm-decision-runner");
        String source;
        Path license = null;
        try {
            Path lib = tmp.resolve("lib");
            if (a.get("war") != null) {
                Path war = Paths.get(a.get("war")).toAbsolutePath().normalize();
                if (!licenseAccepted(a)) throw licenseRequired("The Decision Runner runtime", null, odmCommand("decision-runner", root) + " --war " + war);
                source = war.toString();
                if (Files.isDirectory(war)) lib = war.resolve("WEB-INF").resolve("lib");
                else if (Files.isRegularFile(war)) unzipWarLib(war, lib);
                else throw new Fail("--war: not found: " + war);
                if (!Files.isDirectory(lib)) throw new Fail("no WEB-INF/lib in " + war);
                System.out.println("taking the jars from " + war);
            } else {
                String tag = imageTag(a.get("tag"));
                String image = ODM_IMAGE + ":" + tag;
                String docker = containerTool();
                System.out.println("extracting it from the ODM Docker image " + image + " (" + docker + "; pulls it when the registry has a newer one, starts no server)");
                String id = exec(docker, "create", "--pull", "always", image).strip();
                source = image;
                try {
                    license = copyImageLicense(docker, id, tag, root);
                    if (!licenseAccepted(a)) throw licenseRequired("The Decision Runner runtime", license, odmCommand("decision-runner", root) + (tag.equals("latest") ? "" : " --tag " + tag));
                    try {
                        exec(docker, "cp", id + ":" + ODM_IMAGE_DECISION_RUNNER + "/WEB-INF/lib", tmp.toString());
                    } catch (Fail exploded) {
                        // the war is not exploded in this image: copy the archive and read its WEB-INF/lib
                        Path war = tmp.resolve("DecisionRunner.war");
                        exec(docker, "cp", id + ":" + ODM_IMAGE_DECISION_RUNNER, war.toString());
                        unzipWarLib(war, lib);
                    }
                } finally {
                    try {
                        exec(docker, "rm", id);
                    } catch (Fail ignored) {
                        System.out.println("WARN  could not remove container " + id);
                    }
                }
            }
            List<String> names = new ArrayList<>();
            for (Path j : glob(lib, ".jar")) names.add(j.getFileName().toString());
            List<String> picked = selectDecisionRunnerJars(names);
            Files.createDirectories(dest);
            for (Path old : glob(dest, ".jar")) Files.delete(old);
            long bytes = 0;
            for (String n : picked) {
                Files.copy(lib.resolve(n), dest.resolve(n), StandardCopyOption.REPLACE_EXISTING);
                bytes += Files.size(dest.resolve(n));
            }
            recordLicenseAcceptance(dest, source, license);
            OdmRelease r = odmRelease(decisionRunnerEngine(dest));
            System.out.println("Decision Runner runtime: " + dest + " (" + picked.size() + " jars, " + (bytes >> 20) + " MB)");
            System.out.println("ODM version:    " + r.version());
            System.out.println("required Java:  " + r.jdk());
            List<String> tried = new ArrayList<>();
            Path compiler = findCompilerJar(a, root, tried);
            if (compiler != null && !odmRelease(compiler).version().equals(r.version())) {
                System.out.println("WARN  the rules compiler is ODM " + odmRelease(compiler).version() + ": run `odm compiler --force` so builds match the tested release");
            }
            System.out.println("Do not commit buildcommand/decision-runner/: it is IBM-licensed.");
        } finally {
            deleteTree(tmp);
        }
        return 0;
    }

    /** Extracts the WEB-INF/lib/*.jar entries of a war into dir. */
    static void unzipWarLib(Path war, Path dir) throws IOException {
        Files.createDirectories(dir);
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(war.toFile())) {
            for (ZipEntry e : java.util.Collections.list(zf.entries())) {
                String n = e.getName();
                if (!n.startsWith("WEB-INF/lib/") || !n.endsWith(".jar") || n.indexOf('/', "WEB-INF/lib/".length()) >= 0) continue;
                try (InputStream in = zf.getInputStream(e)) {
                    Files.copy(in, dir.resolve(n.substring("WEB-INF/lib/".length())), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** "latest" (no version asked), or the release tag major.minor of a 9.x version: 9.5.0.1 -> 9.5. */
    static String imageTag(String v) {
        if (v == null || v.isBlank() || v.equalsIgnoreCase("latest")) return "latest";
        Matcher m = Pattern.compile("^(\\d+)\\.(\\d+)").matcher(v.strip());
        if (!m.find() || !m.group(1).equals("9")) {
            throw new Fail("--tag '" + v + "': use latest or an ODM 9.x release (9.0, 9.5, 9.6, ...); only ODM 9.x is supported");
        }
        return m.group(1) + "." + m.group(2);
    }

    /** docker, else podman: the first one that answers. */
    static String containerTool() {
        for (String t : List.of("docker", "podman")) {
            try {
                Process p = new ProcessBuilder(t, "version").redirectErrorStream(true).start();
                p.getInputStream().readAllBytes();
                if (p.waitFor() == 0) return t;
            } catch (IOException | InterruptedException e) {
                // not installed or not running: try the next one
            }
        }
        throw new Fail("no ODM_HOME and no working docker or podman: set ODM_HOME to an ODM install, "
                + "or start Docker (or Podman), then run `odm compiler` again");
    }

    /** Runs a command; stderr goes to the console (pull progress), stdout is returned. */
    static String exec(String... cmd) throws IOException {
        Process p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (p.waitFor() != 0) throw new Fail(String.join(" ", cmd) + " failed (exit " + p.exitValue() + ")");
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new Fail("interrupted: " + String.join(" ", cmd));
        }
        return out;
    }

    static final Pattern RULEAPP_NAME = Pattern.compile("ruleAppName=\"([^\"]*)\"");
    static final Pattern RULESET_XML = Pattern.compile("<ruleset>.*?<ruleset-name>([^<]+)</ruleset-name>.*?<ruleset-version>([^<]+)</ruleset-version>(.*?)</ruleset>", Pattern.DOTALL);
    static final Pattern MANAGED_XOM = Pattern.compile("ruleset\\.managedxom\\.uris</ruleset-property-name>\\s*<ruleset-property-value>([^<]*)<");

    static int cmdBuild(Args a) throws IOException {
        Path props = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.isRegularFile(props)) throw new Fail("config not found: " + props);
        Path pdir = props.getParent();
        java.util.Properties cfg = new java.util.Properties();
        try (InputStream in = Files.newInputStream(props)) {
            cfg.load(in);
        }

        // The XOM is embedded in the RuleApp, so a stale XOM jar would be validated and deployed with stale classes.
        for (String cp : cfg.getProperty("xom-classpath", "").split(",")) {
            if (cp.isBlank()) continue;
            Path xomJar = pdir.resolve(cp.trim()).normalize();
            if (!Files.isRegularFile(xomJar)) throw new Fail("XOM jar not found: " + xomJar + ": run `odm xom <xom-dir>` first");
            Path xomSrc = xomJar.getParent().resolve("src");
            if (newest(xomSrc, ".java") > Files.getLastModifiedTime(xomJar).toMillis()) {
                throw new Fail(rel(xomJar) + " is older than the sources in " + rel(xomSrc) + ": run `odm xom " + rel(xomJar.getParent()) + "` first");
            }
        }
        Path ruleapp = ruleappJar(pdir, cfg);
        if (ruleapp != null) Files.deleteIfExists(ruleapp);

        // Always embed the XOM so the RuleApp deploys to RES on its own. A config without it (made before odm init
        // wrote the key) is built from a copy next to the original, so its relative paths still resolve.
        Path config = props;
        if (!"true".equalsIgnoreCase(cfg.getProperty("embedded-xom", "").trim())) {
            config = pdir.resolve("." + props.getFileName().toString().replaceFirst("\\.properties$", "") + ".embedded.properties");
            String body = read(props).lines().filter(l -> !l.strip().startsWith("embedded-xom")).collect(Collectors.joining("\n"));
            Files.writeString(config, body + "\nembedded-xom = true\n", StandardCharsets.UTF_8);
        }
        int rc;
        try {
            rc = runCompiler(config, a);
        } finally {
            if (!config.equals(props)) Files.deleteIfExists(config);
        }
        if (rc == 0 && ruleapp != null) describeRuleapp(ruleapp);
        return rc;
    }

    /** <output>/<ruleAppName>.jar for the config's dep, or null when the config or .dep doesn't say. */
    static Path ruleappJar(Path pdir, java.util.Properties cfg) throws IOException {
        String project = cfg.getProperty("project", "").trim(), output = cfg.getProperty("output", "").trim(), dep = cfg.getProperty("dep", "").trim();
        if (project.isEmpty() || output.isEmpty() || dep.isEmpty()) return null;
        Path d = pdir.resolve(project).resolve("deployment").resolve(dep + ".dep");
        String app = Files.isRegularFile(d) ? group(RULEAPP_NAME, read(d), 1) : null;
        return app == null || app.isBlank() ? null : pdir.resolve(output).resolve(app + ".jar").normalize();
    }

    /** Prints the RuleApp path, its embedded XOM and its ruleset paths, as RES will see them. */
    static void describeRuleapp(Path ruleapp) throws IOException {
        if (!Files.isRegularFile(ruleapp)) {
            System.out.println("WARN  no RuleApp at " + ruleapp);
            return;
        }
        String archive;
        List<String> xoms = new ArrayList<>();
        try (JarFile jf = new JarFile(ruleapp.toFile())) {
            JarEntry e = jf.getJarEntry("META-INF/archive.xml");
            if (e == null) throw new Fail(ruleapp + " has no META-INF/archive.xml: not a RuleApp archive");
            try (InputStream in = jf.getInputStream(e)) {
                archive = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            jf.stream().map(JarEntry::getName).filter(n -> !n.contains("/") && n.endsWith(".jar")).forEach(xoms::add);
        }
        String app = group(Pattern.compile("<ruleapp-name>([^<]+)</ruleapp-name>"), archive, 1);
        String version = group(Pattern.compile("<ruleapp-version>([^<]+)</ruleapp-version>"), archive, 1);
        System.out.println("ruleapp: " + ruleapp);
        System.out.println("RuleApp " + app + "/" + version + ", embedded XOM " + (xoms.isEmpty() ? "(none)" : String.join(", ", xoms)));
        Matcher m = RULESET_XML.matcher(archive);
        boolean missing = xoms.isEmpty();
        while (m.find()) {
            String uris = group(MANAGED_XOM, m.group(3), 1);
            System.out.println("  ruleset /" + app + "/" + version + "/" + m.group(1) + "/" + m.group(2) + "  managed XOM " + (uris == null ? "(none)" : uris));
            missing |= uris == null;
        }
        if (missing) System.out.println("WARN  the XOM is not embedded: RES will not find the XOM classes unless they are deployed separately");
    }

    /** Runs the rules compiler on props (options jar, max-lines, full) and prints the relevant lines; returns its exit code. */
    static int runCompiler(Path props, Args a) throws IOException {
        Path jar = compilerJar(a, props.getParent());
        System.out.println("rules compiler: " + jar);
        // The compiler must run on the exact JDK of its ODM release (e.g. a 9.6 compiler on Java 25 fails in the
        // B2X mapping), so it runs in its own process with that JDK instead of in this JVM.
        OdmRelease r = odmRelease(jar);
        Path home = findJdk(r.jdk(), r.version());
        int maxLines = Integer.parseInt(a.get("max-lines"));

        // The compiler resolves the .properties paths against the file's own directory.
        Process p = new ProcessBuilder(javaBin(home).toString(), "-jar", jar.toString(), "-config", props.toString())
                .directory(props.getParent().toFile()).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String log = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int rc;
        try {
            rc = p.waitFor();
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new Fail("interrupted while waiting for the rules compiler");
        }

        List<String> lines = log.lines().collect(Collectors.toList());
        if (a.flag("full")) {
            lines.forEach(System.out::println);
        } else {
            List<String> keep = lines.stream().filter(l -> RELEVANT.matcher(l).find()).collect(Collectors.toList());
            keep.stream().limit(maxLines).forEach(System.out::println);
            if (keep.size() > maxLines) System.out.println("... " + (keep.size() - maxLines) + " more relevant lines (use --full)");
        }
        System.out.println("exit code: " + rc + " (" + (rc == 0 ? "BUILD SUCCESS" : "BUILD FAILURE") + ") ODM " + r.version()
                + ", java=" + home + " (Java " + r.jdk() + ")");
        return rc;
    }

    // ------------------------------------------------------------------------- export

    /** Rule project files left out of the Decision Center archive (build output, local files, the XOM library we regenerate). */
    static boolean exportSkip(Path r) {
        String first = r.getName(0).toString(), last = r.getFileName().toString();
        if (first.equals("output") || first.equals("reports") || first.equals("tests")) return true;
        if (Paths.get("resources", "xom-libraries").equals(r.getParent())) return true;
        return last.equals(".DS_Store") || last.equals(".gitignore") || last.equals(".syncEntries");
    }

    static void zipFile(ZipOutputStream zip, String name, Path file) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setLastModifiedTime(Files.getLastModifiedTime(file));
        zip.putNextEntry(e);
        Files.copy(file, zip);
        zip.closeEntry();
    }

    /** Adds dir under prefix/ (directory entries included, so empty folders such as queries/ survive), minus skipped paths. */
    static int zipTree(ZipOutputStream zip, Path dir, String prefix, java.util.function.Predicate<Path> skip) throws IOException {
        List<Path> entries;
        try (Stream<Path> s = Files.walk(dir)) {
            entries = s.filter(p -> !p.equals(dir) && !skip.test(dir.relativize(p))).sorted().collect(Collectors.toList());
        }
        int n = 0;
        for (Path p : entries) {
            String name = prefix + "/" + dir.relativize(p).toString().replace(File.separatorChar, '/');
            if (Files.isDirectory(p)) {
                zip.putNextEntry(new ZipEntry(name + "/"));
                zip.closeEntry();
            } else {
                zipFile(zip, name, p);
                n++;
            }
        }
        return n;
    }

    /** The managed XOM as Decision Center stores it: a plain zip of the compiled classes (resources/xom-libraries/<xom>.zip). */
    /** XOM library zip: the compiled XOM classes, plus the classes of extraJar (the test reader) when not null. */
    static byte[] xomLibrary(Path bin, Path extraJar) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(bin)) {
            files = s.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().equals(".DS_Store")).sorted().collect(Collectors.toList());
        }
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buf)) {
            Set<String> names = new HashSet<>();
            for (Path p : files) {
                String n = bin.relativize(p).toString().replace(File.separatorChar, '/');
                names.add(n);
                zipFile(zip, n, p);
            }
            if (extraJar != null) {
                try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(Files.newInputStream(extraJar))) {
                    for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                        if (e.isDirectory() || !e.getName().endsWith(".class") || !names.add(e.getName())) continue;
                        zip.putNextEntry(new ZipEntry(e.getName()));
                        in.transferTo(zip);
                        zip.closeEntry();
                    }
                }
            }
        }
        return buf.toByteArray();
    }

    /** The skill's test reader jar when the project has .tstx test suites, else null (warns if the jar is missing). */
    static Path testReaderFor(Path rp) throws IOException {
        boolean bundled = false;
        for (Path t : glob(rp.resolve(".validation"), ".tst")) bundled |= read(t).contains("<descriptorFormat>TestDataProvider</descriptorFormat>");
        if (glob(rp.resolve("tests"), ".tstx").isEmpty() && !bundled) return null;
        Path jar = skillDir() == null ? null : skillDir().resolve(TEST_READER_JAR);
        if (jar == null || !Files.exists(jar)) {
            System.out.println("WARN  TSTX test suites found but the test reader " + TEST_READER_JAR + " is missing from the skill: the test suites will not run");
            return null;
        }
        System.out.println("TSTX test suites found: adding the test reader " + TEST_READER_CLASS + " to the XOM library");
        return jar;
    }

    /** Newest modification time of the *suffix files under dir, recursively (0 if none). */
    static long newest(Path dir, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) return 0;
        long t = 0;
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(p -> p.toString().endsWith(suffix)).collect(Collectors.toList())) {
                t = Math.max(t, Files.getLastModifiedTime(p).toMillis());
            }
        }
        return t;
    }

    static int cmdExport(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.exists(rp.resolve(".ruleproject"))) throw new Fail("no .ruleproject in " + rp);
        String name = rp.getFileName().toString();
        String rpText = read(rp.resolve(".ruleproject"));
        String declared = group(NAME, rpText, 1);
        if (declared != null && !declared.equals(name)) {
            throw new Fail("folder '" + name + "' and .ruleproject name '" + declared + "' differ: Decision Center needs them equal");
        }

        // Decision Center imports a broken project and only fails when it builds the RuleApp, so gate on check errors here.
        if (!a.flag("no-check") && cmdCheck(Args.parse(CHECK, new String[] {rp.toString(), "--no-lint"})) != 0) {
            throw new Fail("export: fix the check errors first (or pass --no-check)");
        }

        if (!a.flag("force")) {
            List<String> blockers = exportBlockers(rp, declared != null ? declared : name);
            if (!blockers.isEmpty()) {
                for (String b : blockers) System.out.println("ERROR " + b);
                throw new Fail("export: Decision Center would reject or mis-run this project; fix it (`odm fix " + rel(rp) + "`) or pass --force");
            }
        }

        Path src = xomSrc(rp, a.get("xom"));
        if (src == null) throw new Fail("XOM project not found next to " + rp + " (pass --xom <xom-dir>)");
        Path xd = src.getFileName().toString().equals("src") ? src.getParent() : src;
        String xom = xd.getFileName().toString();
        if (!rpText.contains("url=\"platform:/" + xom + "\"")) {
            System.out.println("WARN  .ruleproject has no XOM entry platform:/" + xom + ": Decision Center will not link the XOM library");
        }
        Path bin = xd.resolve("bin");
        long classes = newest(bin, ".class");
        if (classes == 0) throw new Fail("no compiled XOM in " + rel(bin) + ": run `odm xom " + rel(xd) + "` first");
        if (newest(xd.resolve("src"), ".java") > classes) {
            throw new Fail("XOM classes in " + rel(bin) + " are older than the sources: run `odm xom " + rel(xd) + "` first");
        }
        for (Path d : glob(rp.resolve("deployment"), ".dep")) {
            if (!read(d).contains("managingXom=\"true\"")) {
                System.out.println("WARN  " + relSlash(d, rp) + ": managingXom is not true, so deploying from Decision Center will not ship the XOM");
            }
        }

        Path out = (a.get("out") != null ? Paths.get(a.get("out")) : rp.resolveSibling(name + ".zip")).toAbsolutePath().normalize();
        if (out.startsWith(rp) || out.startsWith(xd)) throw new Fail("--out must be outside the projects it zips: " + out);
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        byte[] lib = xomLibrary(bin, testReaderFor(rp));
        int nRules, nXom = 0;
        Path tmp = out.resolveSibling(out.getFileName() + ".part");
        try (OutputStream fo = Files.newOutputStream(tmp); ZipOutputStream zip = new ZipOutputStream(fo)) {
            nRules = zipTree(zip, rp, name, Odm::exportSkip);
            // Same layout as a Rule Designer publish: the managed XOM travels inside the rule project.
            for (String d : List.of("resources/", "resources/xom-libraries/")) {
                if (!Files.isDirectory(rp.resolve(d))) {
                    zip.putNextEntry(new ZipEntry(name + "/" + d));
                    zip.closeEntry();
                }
            }
            zip.putNextEntry(new ZipEntry(name + "/resources/xom-libraries/" + xom + ".zip"));
            zip.write(lib);
            zip.closeEntry();
            // The XOM Java project (sources only) keeps the archive importable in Rule Designer too.
            for (String f : List.of(".project", ".classpath", "pom.xml")) {
                if (Files.isRegularFile(xd.resolve(f))) {
                    zipFile(zip, xom + "/" + f, xd.resolve(f));
                    nXom++;
                }
            }
            if (Files.isDirectory(xd.resolve("src"))) {
                nXom += zipTree(zip, xd.resolve("src"), xom + "/src", r -> r.getFileName().toString().equals(".DS_Store"));
            }
        }
        List<String> missing = missingEntries(tmp, name, xom, rp);
        if (!missing.isEmpty()) {
            Files.deleteIfExists(tmp);
            throw new Fail("export: the archive would lack " + String.join(", ", missing) + ": nothing written (run `odm fix " + rel(rp) + "`)");
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);

        System.out.println("exported " + name + " (" + nRules + " files) + XOM library " + xom + ".zip (" + lib.length + " bytes) + "
                + xom + " sources (" + nXom + " files)");
        System.out.println("archive: " + out);
        System.out.println("Decision Center: decisionServicesImport with file=" + out
                + " (or branchImport to update an existing decision service)");
        return 0;
    }

    static final Pattern ANY_UUID = Pattern.compile("([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})"); // group 1 = whole UUID, for findAll
    /** What UUID.randomUUID() (so `odm init`, `odm rule`, Rule Designer) produces: version 4, variant 8-b. */
    static final Pattern UUID_V4 = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}");

    /** Text files of a rule project that carry model UUIDs or links to them (output/ and binary resources are left out). */
    static List<Path> uuidFiles(Path rp) throws IOException {
        Set<String> exts = new HashSet<>(UUID_EXTS);
        exts.addAll(List.of(".tst", ".tstx"));
        try (Stream<Path> s = Files.walk(rp)) {
            return s.filter(Files::isRegularFile).filter(p -> !rp.relativize(p).getName(0).toString().equals("output"))
                    .filter(p -> exts.contains(ext(p))).sorted().collect(Collectors.toList());
        }
    }

    /** UUIDs in the project that were not generated randomly (hand-typed placeholders such as a1b2c3d4-e5f6-7a8b-...). */
    static Set<String> placeholderUuids(Path rp) throws IOException {
        Set<String> out = new TreeSet<>();
        for (Path p : uuidFiles(rp)) {
            for (String u : findAll(ANY_UUID, read(p))) if (!UUID_V4.matcher(u).matches()) out.add(u.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** Replaces every UUID of the project by a fresh random one, the same way in every file, so all links stay valid. */
    static int renewUuids(Path rp) throws IOException {
        Map<String, String> fresh = new HashMap<>();
        for (Path p : uuidFiles(rp)) {
            String t = read(p);
            Matcher m = ANY_UUID.matcher(t);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String u = m.group();
                String n = fresh.computeIfAbsent(u.toLowerCase(Locale.ROOT), k -> newUuid());
                m.appendReplacement(sb, Matcher.quoteReplacement(u.equals(u.toUpperCase(Locale.ROOT)) ? n.toUpperCase(Locale.ROOT) : n));
            }
            m.appendTail(sb);
            if (!sb.toString().equals(t)) Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
        }
        return fresh.size();
    }

    /** Problems that make Decision Center reject the project or run it differently from the build: all errors for export. */
    static List<String> exportBlockers(Path rp, String projectName) throws IOException {
        List<String> out = new ArrayList<>();
        Set<String> fake = placeholderUuids(rp);
        if (!fake.isEmpty()) {
            out.add(fake.size() + " UUID(s) are not random (e.g. " + fake.iterator().next() + "): another project with the same placeholder"
                    + " makes Decision Center fail with 'There is already an item for which the property brm.ModelElement.uuid is ...'"
                    + " (`odm fix " + rel(rp) + " --new-uuids`)");
        }
        if (projectName.contains(" ")) {
            out.add("project name '" + projectName + "' contains spaces: use camelCase (`odm fix " + rel(rp) + " --rename <Name>`)");
        }
        for (Path d : glob(rp.resolve("deployment"), ".dep")) {
            if (read(d).contains("<targets")) out.add(relSlash(d, rp) + ": remove <targets> (no target server in a generated .dep)");
        }
        for (Path f : glob(rp.resolve("rules"), ".rfl")) {
            Matcher m = Pattern.compile("ExecutionMode=\"(?!Fastpath\")([^\"]*)\"").matcher(read(f));
            Set<String> modes = new TreeSet<>();
            while (m.find()) modes.add(m.group(1));
            if (!modes.isEmpty()) out.add(relSlash(f, rp) + ": tasks use " + modes + ", every task must be Fastpath (`odm deps`, then `odm ruleflow` or `odm fix --fastpath`)");
        }
        return out;
    }

    /** Entries Decision Center needs, absent from the archive just written. */
    static List<String> missingEntries(Path zip, String name, String xom, Path rp) throws IOException {
        List<String> need = new ArrayList<>(List.of(name + "/.project", name + "/.ruleproject", xom + "/.project", xom + "/.classpath",
                name + "/resources/xom-libraries/" + xom + ".zip"));
        for (String ext : List.of(".dep", ".dop")) for (Path p : glob(rp.resolve("deployment"), ext)) need.add(name + "/deployment/" + p.getFileName());
        List<String> missing = new ArrayList<>();
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (String n : need) if (z.getEntry(n) == null) missing.add(n);
        }
        return missing;
    }

    // ------------------------------------------------------------------------- fix

    /**
     * Repairs what `odm check`/`odm export` reject in a project that did not come from `odm init`: missing Eclipse .project and
     * .classpath files, a <targets> element in the .dep, optionally a name with spaces (--rename) and non-Fastpath tasks (--fastpath).
     * It never touches rules, BOM, vocabulary or XOM sources.
     */
    /** Build .properties keys whose value names the rule project (project, output, dep). */
    static final Pattern PROPS_RENAMED_KEYS = Pattern.compile("(?m)^((?:project|output|dep)\\s*=\\s*)(.*)$");

    /**
     * Replaces the project name oldName (plain or percent-encoded) by newName in one pass, where it starts a token
     * ("../../Old", "rules/OldParameters.var", "OldOperation"), not inside a longer name ("MyOld"). One pass matters:
     * replacing twice turns Old -> OldTwo -> OldTwoTwo when the new name contains the old one.
     */
    static String renameIn(String text, String oldName, String newName) {
        String alt = quote(oldName).equals(oldName) ? Pattern.quote(oldName) : Pattern.quote(quote(oldName)) + "|" + Pattern.quote(oldName);
        return Pattern.compile("(?<![A-Za-z0-9_])(?:" + alt + ")").matcher(text).replaceAll(Matcher.quoteReplacement(newName));
    }

    static int cmdFix(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.exists(rp.resolve(".ruleproject"))) throw new Fail("no .ruleproject in " + rp);
        String oldName = group(NAME, read(rp.resolve(".ruleproject")), 1);
        if (oldName == null) throw new Fail(".ruleproject has no <name>");
        String rename = a.get("rename");

        if (rename != null) {
            if (!rename.matches("[A-Za-z][A-Za-z0-9]*")) throw new Fail("--rename must be camelCase with no spaces/underscores, got '" + rename + "'");
            if (!rename.equals(oldName) || !rename.equals(rp.getFileName().toString())) {
                Path target = rp.resolveSibling(rename);
                if (!target.equals(rp) && Files.exists(target)) throw new Fail("cannot rename: " + target + " already exists");
                List<Path> files;
                final Path root = rp;
                try (Stream<Path> s = Files.walk(root)) {
                    files = s.filter(Files::isRegularFile).filter(p -> !root.relativize(p).getName(0).toString().equals("output"))
                            .filter(p -> List.of(".ruleproject", ".dop", ".dep", ".var", ".bom", ".project").contains(ext(p))).collect(Collectors.toList());
                }
                // Names and links inside the files (hrefs carry the name percent-encoded, e.g. "Loan%20Service.dop")
                for (Path f : files) {
                    String t = read(f), n = renameIn(t, oldName, rename);
                    if (!n.equals(t)) { Files.writeString(f, n, StandardCharsets.UTF_8); System.out.println("updated: " + rel(f)); }
                }
                // Files named after the project (e.g. "<old>Operation.dop", "<old>Parameters.var", "<old>.dep"), so the links above resolve
                for (Path f : files) {
                    String fn = f.getFileName().toString();
                    if (!fn.contains(oldName) || ext(f).equals(".project") || ext(f).equals(".ruleproject")) continue;
                    Path to = f.resolveSibling(fn.replace(oldName, rename));
                    if (Files.exists(to)) throw new Fail("cannot rename " + rel(f) + ": " + rel(to) + " already exists");
                    Files.move(f, to);
                    System.out.println("renamed: " + rel(f) + " -> " + to.getFileName());
                }
                if (!target.equals(rp)) { Files.move(rp, target); System.out.println("renamed: " + rel(rp) + " -> " + rel(target)); }
                rp = target;
                // build .properties files next to the project that name it (the dep key follows the .dep <name>, renamed above)
                for (Path pf : glob(rp.getParent(), ".properties")) {
                    String t = read(pf);
                    Matcher pm = PROPS_RENAMED_KEYS.matcher(t);
                    StringBuilder sb = new StringBuilder();
                    while (pm.find()) pm.appendReplacement(sb, Matcher.quoteReplacement(pm.group(1) + renameIn(pm.group(2), oldName, rename)));
                    pm.appendTail(sb);
                    String n = sb.toString();
                    if (!n.equals(t)) { Files.writeString(pf, n, StandardCharsets.UTF_8); System.out.println("updated: " + rel(pf)); }
                }
            }
        }

        String name = group(NAME, read(rp.resolve(".ruleproject")), 1);
        String xom = xomName(rp);
        write(rp.resolve(".project"), eclipseProject(name, "ilog.rules.studio.model.ruleBuilder",
                List.of("ilog.rules.studio.model.decisionProject", "ilog.rules.studio.model.operationProject",
                        "ilog.rules.studio.model.ruleNature"), xom == null ? List.of() : List.of(xom)),
                Files.isRegularFile(rp.resolve(".project")) && !name.equals(group(NAME, read(rp.resolve(".project")), 1)));
        if (xom != null && Files.isDirectory(rp.resolveSibling(xom))) {
            Path xd = rp.resolveSibling(xom);
            write(xd.resolve(".project"), eclipseProject(xom, "org.eclipse.jdt.core.javabuilder", List.of("org.eclipse.jdt.core.javanature"), List.of()),
                    Files.isRegularFile(xd.resolve(".project")) && !xom.equals(group(NAME, read(xd.resolve(".project")), 1)));
            boolean jackson = Files.isDirectory(xd.resolve("lib")) && glob(xd.resolve("lib"), ".jar").stream().anyMatch(j -> j.getFileName().toString().startsWith("jackson-"));
            write(xd.resolve(".classpath"), xomClasspath(jackson), false);
        } else {
            System.out.println("WARN  XOM project " + xom + " not found next to the rule project: its .project/.classpath were not checked");
        }

        for (Path d : glob(rp.resolve("deployment"), ".dep")) {
            String t = read(d), n = t.replaceAll("[ \\t]*<targets\\b[^>]*/>[ \\t]*\\R?", "").replaceAll("(?s)[ \\t]*<targets\\b[^>]*>.*?</targets>[ \\t]*\\R?", "");
            if (!n.equals(t)) { Files.writeString(d, n, StandardCharsets.UTF_8); System.out.println("removed <targets> from " + rel(d)); }
        }
        if (a.flag("new-uuids")) {
            System.out.println("renewed " + renewUuids(rp) + " UUIDs in " + rel(rp) + " (a decision service imported before keeps its old UUIDs: import this one as a new service)");
        }
        if (a.flag("fastpath")) {
            for (Path f : glob(rp.resolve("rules"), ".rfl")) {
                String t = read(f), n = t.replaceAll("ExecutionMode=\"(?!Fastpath\")[^\"]*\"", "ExecutionMode=\"Fastpath\"");
                if (!n.equals(t)) { Files.writeString(f, n, StandardCharsets.UTF_8); System.out.println("set Fastpath in " + rel(f)); }
            }
        }
        System.out.println("fix done: now run `odm xom`, `odm check " + rel(rp) + "` and `odm build`");
        return 0;
    }

    // ------------------------------------------------------------------------- test

    /** Test reader shipped with the skill; `odm export` adds it to the managed XOM library. */
    static final String TEST_READER_CLASS = "odm.toolkit.testing.JsonScenarioReader";
    static final Path TEST_READER_JAR = Paths.get("assets", "test-reader", "odm-json-reader.jar");
    /** Operators the Decision Runner evaluates for a <predicate>. */
    // The names of Decision Center's com.ibm.rules.cdi.testing.OperatorKind: any other name fails the whole suite in Decision Center
    // ("No enum constant ... OperatorKind.X"). The IsBetween* operators take two values and are not supported here.
    static final List<String> TEST_OPERATORS = List.of("Equals", "DoesNotEqual", "IsGreaterThan", "IsGreaterThanOrEquals",
            "IsLessThan", "IsLessThanOrEquals", "EqualsUnordered", "EqualsOrdered", "Contains", "DoesNotContain");
    /** Common misspellings, rewritten to the Decision Center name. */
    static final Map<String, String> TEST_OPERATOR_ALIASES = Map.of("NotEquals", "DoesNotEqual", "NotContains", "DoesNotContain");

    /**
     * Generates a Decision Center test suite (.tstx, a scenarioSuiteFormat descriptor) from a JSON file of test cases.
     *
     * The .tstx holds no scenarios itself (the format has no element for them): it declares
     *   - one stringProperty "testCases" carrying the test cases as JSON,
     *   - a JSR 352 job whose reader is odm.toolkit.testing.JsonScenarioReader (shipped in the XOM by `odm export`),
     *   - one <predicate> per (operand, operator) checked; the reader sends the expected value of each one.
     *
     * JSON input: [ { "name": "...", "input": { "<var>": {...} },
     *                 "checks": [ {"expression": "the X of the Y" | "y.x", "value": ..., "operator": "Equals"} ] } ]
     */
    static int cmdTest(Args a) throws IOException {
        Path rp = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.exists(rp.resolve(".ruleproject"))) throw new Fail("no .ruleproject in " + rp);
        String suiteName = a.pos(1);
        String locale = a.get("locale");

        Map<String, String[]> vars = testVariables(rp);   // name -> {type, verbalization}
        if (vars.isEmpty()) throw new Fail("no ruleset variables in " + rel(rp.resolve("rules")) + "/*.var");
        Map<String, String> attrTypes = bomAttributeTypes(rp);   // Class.attr -> type
        Map<String, String> navLabels = vocNavigationLabels(rp); // Class|label -> attr

        Path casesFile = Paths.get(a.get("cases")).toAbsolutePath().normalize();
        if (!Files.exists(casesFile)) throw new Fail("test cases file not found: " + casesFile);
        List<Map<String, Object>> cases = parseJsonArray(read(casesFile));
        if (cases.isEmpty()) throw new Fail("test cases file contains no test cases: " + casesFile);

        // predicate id -> operand, in first-seen order
        Map<String, String> predicates = new LinkedHashMap<>();
        List<String> scenarios = new ArrayList<>();
        List<String> errs = new ArrayList<>();
        int n = 0;
        for (Map<String, Object> tc : cases) {
            n++;
            String name = strField(tc, "name", "Test case " + n);
            Object inputObj = tc.get("input");
            if (!(inputObj instanceof Map)) { errs.add(name + ": \"input\" must be an object { \"<variable>\": {...} }"); continue; }
            @SuppressWarnings("unchecked") Map<String, Object> input = (Map<String, Object>) inputObj;
            for (String v : input.keySet()) {
                if (!vars.containsKey(v)) errs.add(name + ": input '" + v + "' is not a ruleset variable (known: " + String.join(", ", vars.keySet()) + ")");
            }
            Map<String, Object> expected = new LinkedHashMap<>();
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> checks = (List<Map<String, Object>>) tc.getOrDefault("checks", List.of());
            for (Map<String, Object> chk : checks) {
                String expr = strField(chk, "expression", null);
                if (expr == null || !chk.containsKey("value")) { errs.add(name + ": each check needs \"expression\" and \"value\""); continue; }
                String op = strField(chk, "operator", "Equals");
                if (TEST_OPERATOR_ALIASES.containsKey(op)) {
                    System.out.println("WARN  " + name + ": operator '" + op + "' is not a Decision Center operator, written as '" + TEST_OPERATOR_ALIASES.get(op) + "'");
                    op = TEST_OPERATOR_ALIASES.get(op);
                }
                if (!TEST_OPERATORS.contains(op)) { errs.add(name + ": unknown operator '" + op + "' (use one of " + String.join(", ", TEST_OPERATORS) + ")"); continue; }
                String operand;
                try {
                    operand = testOperand(expr, vars, attrTypes, navLabels);
                } catch (Fail f) {
                    errs.add(name + ": " + f.getMessage());
                    continue;
                }
                String id = operand + " " + op;
                predicates.putIfAbsent(id, operand);
                expected.put(id, chk.get("value"));
            }
            if (checks.isEmpty()) System.out.println("WARN  " + name + ": no checks, the scenario runs but tests nothing");
            Map<String, Object> sc = new LinkedHashMap<>();
            sc.put("name", name);
            if (tc.get("description") instanceof String) sc.put("description", tc.get("description"));
            sc.put("inputs", input);
            sc.put("expected", expected);
            scenarios.add(toJsonValue(sc));
        }
        if (!errs.isEmpty()) {
            for (String e : errs) System.out.println("ERROR " + e);
            throw new Fail(errs.size() + " error(s) in " + rel(casesFile) + ": nothing written");
        }

        Map<String, Object> types = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> v : vars.entrySet()) types.put(v.getKey(), v.getValue()[0]);
        String json = "{\"variables\":" + toJsonValue(types) + ",\"tests\":" + toJsonValue(new LinkedHashMap<String, Object>(predicates))
                + ",\"scenarios\":[\n" + String.join(",\n", scenarios) + "\n]}";

        StringBuilder x = new StringBuilder();
        x.append(XML);
        x.append("<scenarioSuiteFormat xmlns=\"http://schemas.ibm.com/rules/cdi/format\"")
         .append(" xmlns:jsl=\"http://xmlns.jcp.org/xml/ns/javaee\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
         .append(" version=\"1.0\" name=\"").append(escapeAttr(suiteName)).append("\" displayName=\"").append(escapeAttr(suiteName))
         .append("\" locale=\"").append(escapeAttr(locale.replace('_', '-'))).append("\">\n");
        x.append("  <properties>\n");
        x.append("    <property xsi:type=\"stringProperty\" name=\"testCases\" displayName=\"Test cases (JSON)\">\n");
        x.append("      <value>").append(escapeXml(json)).append("</value>\n");
        x.append("    </property>\n");
        x.append("  </properties>\n");
        x.append("  <jobDescriptor>\n");
        x.append("    <jsl:job id=\"simulation1\" version=\"1.0\" xmlns=\"http://xmlns.jcp.org/xml/ns/javaee\">\n");
        x.append("      <jsl:properties>\n");
        for (String p : List.of("execution.ruleset.path", "execution.ruleapp.undeploy", "execution.flow.task", "execution.user.data")) {
            x.append("        <jsl:property name=\"").append(p).append("\" value=\"#{jobParameters['").append(p).append("']}\"/>\n");
        }
        x.append("        <jsl:property name=\"execution.estimated.scenario.count\" value=\"").append(scenarios.size()).append("\"/>\n");
        x.append("        <jsl:property name=\"execution.scenario.persistence.policy\" value=\"All\"/>\n");
        x.append("      </jsl:properties>\n");
        x.append("      <jsl:listeners>\n");
        x.append("        <jsl:listener ref=\"com.ibm.rules.cdi.runtime.batch.listeners.JobListener\"/>\n");
        x.append("      </jsl:listeners>\n");
        x.append("      <jsl:step id=\"execution1\">\n");
        x.append("        <jsl:listeners>\n");
        x.append("          <jsl:listener ref=\"com.ibm.rules.cdi.runtime.batch.listeners.ScenarioReadListener\"/>\n");
        x.append("          <jsl:listener ref=\"com.ibm.rules.cdi.runtime.batch.listeners.ScenarioChunkListener\"/>\n");
        x.append("        </jsl:listeners>\n");
        x.append("        <jsl:chunk item-count=\"100\">\n");
        x.append("          <jsl:reader ref=\"").append(TEST_READER_CLASS).append("\">\n");
        x.append("            <jsl:properties>\n");
        x.append("              <jsl:property name=\"testCases\" value=\"#{jobParameters['testCases']}\"/>\n");
        x.append("            </jsl:properties>\n");
        x.append("          </jsl:reader>\n");
        x.append("          <jsl:processor ref=\"com.ibm.rules.cdi.runtime.batch.artifacts.ScenarioProcessor\"/>\n");
        x.append("          <jsl:writer ref=\"com.ibm.rules.cdi.runtime.batch.artifacts.ScenarioWriter\"/>\n");
        x.append("        </jsl:chunk>\n");
        x.append("      </jsl:step>\n");
        x.append("    </jsl:job>\n");
        x.append("  </jobDescriptor>\n");
        if (!predicates.isEmpty()) {
            x.append("  <predicates>\n");
            for (Map.Entry<String, String> p : predicates.entrySet()) {
                String op = p.getKey().substring(p.getValue().length() + 1);
                x.append("    <predicate id=\"").append(escapeAttr(p.getKey())).append("\" name=\"").append(escapeAttr(p.getKey()))
                 .append("\" operand=\"").append(escapeAttr(p.getValue())).append("\" operator=\"").append(op).append("\"/>\n");
            }
            x.append("  </predicates>\n");
        }
        x.append("</scenarioSuiteFormat>\n");

        Path out = rp.resolve("tests").resolve(suiteName + ".tstx");
        Path tst = rp.resolve(".validation").resolve(suiteName + ".tst");
        boolean force = a.flag("force");
        if (!force && (Files.exists(out) || Files.exists(tst))) throw new Fail(rel(Files.exists(out) ? out : tst) + " exists: pass --force to overwrite");
        // Keep the suite UUID across regenerations so a branch import updates the same test suite.
        String suiteUuid = Files.exists(tst) ? group(UUID_TAG, read(tst), 1) : null;
        String dopUuid = testOperationUuid(rp, a.get("operation"));
        write(out, x.toString(), true);
        write(tst, testSuiteXml(suiteName, suiteUuid != null ? suiteUuid : newUuid(), dopUuid, out.getFileName().toString(), x.toString()), true);
        ensureValidationFolder(rp);
        System.out.println("generated " + scenarios.size() + " scenario(s), " + predicates.size() + " test(s): " + String.join(", ", predicates.keySet()));
        Path reader = skillDir() == null ? null : skillDir().resolve(TEST_READER_JAR);
        if (reader == null || !Files.exists(reader)) System.out.println("WARN  test reader " + TEST_READER_JAR + " not found in the skill: `odm export` cannot ship it");
        System.out.println("next: `odm export " + rel(rp) + "` (bundles the test suite and the test reader), then import the ZIP:"
                + " the suite appears in the Tests tab of the decision service");
        return 0;
    }

    /** UUID of the operation the suite runs against: --operation (a .dop stem), else the only/first .dop in deployment/. */
    static String testOperationUuid(Path rp, String opName) throws IOException {
        Path dop;
        if (opName != null) {
            dop = rp.resolve("deployment").resolve(opName.endsWith(".dop") ? opName : opName + ".dop");
            if (!Files.exists(dop)) throw new Fail("operation file not found: " + rel(dop));
        } else {
            List<Path> dops = glob(rp.resolve("deployment"), ".dop");
            if (dops.isEmpty()) throw new Fail("no .dop in " + rel(rp.resolve("deployment")) + ": pass --operation");
            dop = dops.get(0);
            if (dops.size() > 1) System.out.println("note: several .dop files, using " + dop.getFileName() + " (--operation to choose)");
        }
        String uuid = group(UUID_TAG, read(dop), 1);
        if (uuid == null) throw new Fail(rel(dop) + " has no <uuid>");
        return uuid;
    }

    /**
     * The .validation/*.tst Decision Center stores for a "Test Data Provider" suite (same shape as a Decision Center export):
     * descriptorXml and testCaseValue are GZIP-compressed, hex-encoded; testCaseValue is the .tstx itself.
     */
    static String testSuiteXml(String name, String uuid, String dopUuid, String tstxName, String tstx) throws IOException {
        String descriptor = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<!DOCTYPE properties SYSTEM \"http://java.sun.com/dtd/properties.dtd\">\n"
                + "<properties>\n"
                + "<entry key=\"testable.execution.details\">INFO_NUM_RULES_FIRED</entry>\n"
                + "<entry key=\"format.properties\"></entry>\n"
                + "<entry key=\"format.name\">TestDataProvider</entry>\n"
                + "<entry key=\"number.of.digits.right.to.the.decimal.point.for.comparisons\">2</entry>\n"
                + "<entry key=\"version\">jrules-7.0.0</entry>\n"
                + "</properties>\n";
        return XML
                + "<com.ibm.rules.studio.model.validation:TestSuite xmi:version=\"2.0\" xmlns:xmi=\"http://www.omg.org/XMI\""
                + " xmlns:com.ibm.rules.studio.model.validation=\"http://com.ibm.rules.studio/model/validation.ecore\">\n"
                + "  <name>" + escapeXml(name) + "</name>\n"
                + "  <uuid>" + uuid + "</uuid>\n"
                + "  <operationId>" + dopUuid + "</operationId>\n"
                + "  <reportName>Report</reportName>\n"
                + "  <serverName>Test and Simulation Execution</serverName>\n"
                + "  <descriptorFormat>TestDataProvider</descriptorFormat>\n"
                + "  <testCaseKey>" + escapeXml(tstxName) + "</testCaseKey>\n"
                + "  <descriptorXml>" + gzipHex(descriptor) + "</descriptorXml>\n"
                + "  <testCaseValue>" + gzipHex(tstx) + "</testCaseValue>\n"
                + "</com.ibm.rules.studio.model.validation:TestSuite>\n";
    }

    /** GZIP-compressed UTF-8 bytes of content, as uppercase hex (EMF EByteArray). */
    static String gzipHex(String content) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(buf)) {
            gz.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return java.util.HexFormat.of().withUpperCase().formatHex(buf.toByteArray());
    }

    /** Declares the .validation folder in .ruleproject (Decision Center ignores test suites otherwise). */
    static void ensureValidationFolder(Path rp) throws IOException {
        Path f = rp.resolve(".ruleproject");
        String text = read(f);
        if (text.contains("ValidationFolder")) return;
        String closing = "</ilog.rules.studio.model.base:RuleProject>";
        if (!text.contains(closing)) {
            System.out.println("WARN  .ruleproject: add a ValidationFolder for .validation by hand (unexpected format)");
            return;
        }
        String updated = text.replace(closing, "  <modelFolders xsi:type=\"com.ibm.rules.studio.model.validation:ValidationFolder\">\n"
                + "    <name>.validation</name>\n  </modelFolders>\n" + closing);
        if (!updated.contains("xmlns:com.ibm.rules.studio.model.validation=")) {
            updated = updated.replaceFirst("xmlns:xmi=\"http://www.omg.org/XMI\"",
                    "xmlns:xmi=\"http://www.omg.org/XMI\"\n    xmlns:com.ibm.rules.studio.model.validation=\"http://com.ibm.rules.studio/model/validation.ecore\"");
        }
        Files.writeString(f, updated, StandardCharsets.UTF_8);
        System.out.println("updated .ruleproject: added the .validation folder");
    }

    static final Path TEST_RUNNER_JAR = Paths.get("assets", "test-runner", "odm-test-runner.jar");

    /**
     * Runs the project's tests/*.tstx locally on the Decision Engine inside rules-compiler.jar (no Decision Center, no RES).
     * Uses the RuleApp of the last `odm build`; refuses one older than the rule project or the XOM.
     */
    static int cmdRunTests(Args a) throws IOException {
        Path props = Paths.get(a.pos(0)).toAbsolutePath().normalize();
        if (!Files.isRegularFile(props)) throw new Fail("config not found: " + props);
        Path pdir = props.getParent();
        java.util.Properties cfg = new java.util.Properties();
        try (InputStream in = Files.newInputStream(props)) {
            cfg.load(in);
        }
        Path rp = pdir.resolve(cfg.getProperty("project", "").trim()).normalize();
        if (!Files.exists(rp.resolve(".ruleproject"))) throw new Fail("no .ruleproject in " + rp + " (key 'project' of " + rel(props) + ")");

        List<Path> suites;
        if (a.get("suite") != null) {
            Path one = rp.resolve("tests").resolve(a.get("suite").endsWith(".tstx") ? a.get("suite") : a.get("suite") + ".tstx");
            if (!Files.exists(one)) throw new Fail("suite not found: " + rel(one));
            suites = List.of(one);
        } else {
            suites = glob(rp.resolve("tests"), ".tstx");
            if (suites.isEmpty()) throw new Fail("no " + rel(rp.resolve("tests")) + "/*.tstx: create one with `odm test`");
        }

        Path ruleapp = ruleappJar(pdir, cfg);
        if (ruleapp == null || !Files.isRegularFile(ruleapp)) throw new Fail("no RuleApp: run `odm build " + rel(props) + "` first");
        long built = Files.getLastModifiedTime(ruleapp).toMillis();
        List<Path> xomJars = new ArrayList<>();
        long newestSource = 0;
        for (String d : List.of("rules", "bom", "deployment")) {
            for (String ext : List.of(".brl", ".dta", ".rfl", ".var", ".bom", ".b2xa", ".voc", ".dop", ".dep")) newestSource = Math.max(newestSource, newest(rp.resolve(d), ext));
        }
        for (String cp : cfg.getProperty("xom-classpath", "").split(",")) {
            if (cp.isBlank()) continue;
            Path j = pdir.resolve(cp.trim()).normalize();
            if (!Files.isRegularFile(j)) throw new Fail("XOM jar not found: " + rel(j) + ": run `odm xom` first");
            xomJars.add(j);
            newestSource = Math.max(newestSource, Files.getLastModifiedTime(j).toMillis());
            xomJars.addAll(glob(j.getParent().resolve("lib"), ".jar"));
        }
        if (newestSource > built) throw new Fail(rel(ruleapp) + " is older than the rule project or the XOM: run `odm build " + rel(props) + "` first");

        Path runner = skillDir() == null ? null : skillDir().resolve(TEST_RUNNER_JAR);
        if (runner == null || !Files.exists(runner)) throw new Fail("test runner " + TEST_RUNNER_JAR + " missing from the skill");

        // Engine: the Decision Runner runtime Decision Center tests run on when it is installed, else the rules compiler's.
        String engineOpt = a.get("engine") == null ? "auto" : a.get("engine");
        if (!List.of("auto", "decision-runner", "rules-compiler").contains(engineOpt)) {
            throw new Fail("--engine '" + engineOpt + "': use auto, decision-runner or rules-compiler");
        }
        List<String> triedDr = new ArrayList<>();
        Path drDir = engineOpt.equals("rules-compiler") ? null : findDecisionRunner(a, pdir, triedDr);
        if (drDir == null && engineOpt.equals("decision-runner")) throw new Fail(decisionRunnerHelp(pdir, triedDr));
        Path compiler = drDir == null ? compilerJar(a, pdir) : null;
        OdmRelease r = odmRelease(drDir != null ? decisionRunnerEngine(drDir) : compiler);
        Path home = findJdk(r.jdk(), r.version());

        // The RuleApp holds one ruleset.dsar per ruleset; the executable engine is the jar inside it.
        Path tmp = Files.createTempDirectory("odm-run-tests");
        int rc;
        try {
            Map<String, Path> engines = new LinkedHashMap<>();
            try (JarFile jf = new JarFile(ruleapp.toFile())) {
                for (JarEntry e : java.util.Collections.list(jf.entries())) {
                    if (!e.getName().endsWith("/ruleset.dsar")) continue;
                    String path = e.getName().substring(0, e.getName().length() - "/ruleset.dsar".length());
                    Path engine = tmp.resolve("engine" + engines.size() + ".jar");
                    try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(jf.getInputStream(e))) {
                        for (ZipEntry ze; (ze = z.getNextEntry()) != null; ) {
                            if (ze.getName().equals("RULES_ENGINE/default/jar/ruleset.jar")) Files.copy(z, engine);
                        }
                    }
                    if (Files.exists(engine)) engines.put(path, engine);
                }
            }
            if (engines.isEmpty()) throw new Fail(rel(ruleapp) + " has no Decision Engine ruleset (classic rule engine rulesets can't run locally)");
            Map.Entry<String, Path> chosen = null;
            String want = a.get("ruleset");
            for (Map.Entry<String, Path> e : engines.entrySet()) {
                if (want == null ? chosen == null : e.getKey().contains("/" + want + "/")) chosen = e;
            }
            if (chosen == null) throw new Fail("no ruleset '" + want + "' in " + rel(ruleapp) + " (have: " + String.join(", ", engines.keySet()) + ")");
            if (want == null && engines.size() > 1) System.out.println("note: several rulesets, using " + chosen.getKey() + " (--ruleset <name> to choose)");

            Path report = a.get("html") != null ? Paths.get(a.get("html")).toAbsolutePath().normalize()
                    : pdir.resolve(cfg.getProperty("output", rp.resolve("output").toString()).trim()).resolve("test-report.html").normalize();
            String title = "--title=" + rp.getFileName() + " — test report";
            List<String> cp = new ArrayList<>();
            List<String> cmd = new ArrayList<>();
            Path workDir = pdir;
            if (drDir != null) {
                System.out.println("ruleset /" + chosen.getKey() + " from " + rel(ruleapp) + ", Decision Runner runtime ODM " + r.version()
                        + " (" + rel(drDir) + ", as Decision Center tests), Java " + r.jdk());
                List<String> tried = new ArrayList<>();
                Path builder = findCompilerJar(a, pdir, tried);
                if (builder != null && !odmRelease(builder).version().equals(r.version())) {
                    System.out.println("WARN  built with rules compiler ODM " + odmRelease(builder).version() + ", tested on ODM " + r.version()
                            + ": run `odm compiler --force` then `odm build` to match Decision Center");
                }
                for (Path j : glob(drDir, ".jar")) cp.add(j.toString()); // first: its Jackson wins over the XOM's lib/
                cp.add(runner.toString());
                cp.add(skillDir().resolve(TEST_READER_JAR).toString());
                for (Path j : xomJars) cp.add(j.toString());
                cmd.addAll(List.of(javaBin(home).toString(), "-cp", String.join(File.pathSeparator, cp),
                        "odm.toolkit.testing.J2seTestRunner", "--html=" + report, title, ruleapp.toString(), chosen.getKey()));
                // the embedded XU keeps a file repository under ./target: run it in the scratch directory
                workDir = Files.createDirectories(tmp.resolve("xu"));
            } else {
                if (engineOpt.equals("auto")) {
                    System.out.println("note: no Decision Runner runtime, running on the rules compiler's engine;"
                            + " `odm decision-runner` installs the runtime Decision Center tests run on");
                }
                System.out.println("ruleset /" + chosen.getKey() + " from " + rel(ruleapp) + ", rules compiler engine ODM " + r.version() + ", Java " + r.jdk());
                cp.addAll(List.of(compiler.toString(), runner.toString()));
                for (Path j : xomJars) cp.add(j.toString());
                cmd.addAll(List.of(javaBin(home).toString(), "-cp", String.join(File.pathSeparator, cp),
                        "odm.toolkit.testing.LocalTestRunner", "--html=" + report, title, chosen.getValue().toString()));
            }
            for (Path s : suites) cmd.add(s.toString());
            Process p = new ProcessBuilder(cmd).directory(workDir.toFile()).redirectErrorStream(true).start();
            p.getOutputStream().close();
            try (InputStream in = p.getInputStream()) {
                in.transferTo(System.out);
            }
            try {
                rc = p.waitFor();
            } catch (InterruptedException e) {
                p.destroy();
                Thread.currentThread().interrupt();
                throw new Fail("interrupted while running the tests");
            }
        } finally {
            deleteTree(tmp);
        }
        return rc;
    }

    /** Ruleset variables from rules/*.var: name -> {type, verbalization}. */
    static Map<String, String[]> testVariables(Path rp) throws IOException {
        Map<String, String[]> vars = new LinkedHashMap<>();
        Pattern tag = Pattern.compile("<variables\\b([^>]*)>");
        for (Path p : glob(rp.resolve("rules"), ".var")) {
            Matcher m = tag.matcher(read(p));
            while (m.find()) {
                String at = m.group(1);
                String name = group(Pattern.compile("\\bname=\"([^\"]+)\""), at, 1);
                String type = group(Pattern.compile("\\btype=\"([^\"]+)\""), at, 1);
                String verb = group(Pattern.compile("\\bverbalization=\"([^\"]*)\""), at, 1);
                if (name != null && type != null) vars.put(name, new String[] { type, verb });
            }
        }
        return vars;
    }

    /** BOM attributes: "pkg.Class.attr" -> declared type (as written in the .bom). */
    static Map<String, String> bomAttributeTypes(Path rp) throws IOException {
        Map<String, String> types = new HashMap<>();
        Pattern attr = Pattern.compile("^\\s*public\\s+(?:static\\s+)?(?:final\\s+)?(?:readonly\\s+)?([\\w.<>\\[\\]]+)\\s+(\\w+)\\s*(?:;|\\s+domain\\b|\\s+property\\b)");
        for (Path p : glob(rp.resolve("bom"), ".bom")) {
            String pkg = "", cls = null;
            for (String line : read(p).split("\\R")) {
                Matcher m;
                if ((m = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;").matcher(line)).find()) pkg = m.group(1) + ".";
                else if ((m = Pattern.compile("\\bclass\\s+(\\w+)").matcher(line)).find()) cls = pkg + m.group(1);
                else if (cls != null && !line.contains("(") && (m = attr.matcher(line)).find()) {
                    String t = m.group(1);
                    types.put(cls + "." + m.group(2), t.contains(".") ? t : (Character.isUpperCase(t.charAt(0)) ? pkg + t : t));
                }
            }
        }
        return types;
    }

    /** .voc navigation phrases "{label} of {this}": "pkg.Class|label" -> attribute. */
    static Map<String, String> vocNavigationLabels(Path rp) throws IOException {
        Map<String, String> labels = new HashMap<>();
        Pattern nav = Pattern.compile("^([\\w.]+)\\.(\\w+)#phrase\\.navigation\\s*=\\s*\\{([^}]+)\\}\\s+of\\s+\\{this\\}\\s*$");
        for (Path p : glob(rp.resolve("bom"), ".voc")) {
            for (String line : read(p).split("\\R")) {
                Matcher m = nav.matcher(line.strip());
                if (m.find()) labels.put(m.group(1) + "|" + m.group(3).strip().toLowerCase(Locale.ROOT), m.group(2));
            }
        }
        return labels;
    }

    /**
     * Operand of a check, as the Decision Runner expects it: a path from a ruleset variable ("transaction.riskScore.totalScore").
     * Accepts that path directly, or a vocabulary navigation ("the total score of the risk score of the transaction").
     */
    static String testOperand(String expr, Map<String, String[]> vars, Map<String, String> attrTypes, Map<String, String> navLabels) {
        String e = expr.strip().replaceAll("\\s+", " ");
        if (e.matches("[A-Za-z_]\\w*(\\.[A-Za-z_]\\w*)*")) {
            String var = e.split("\\.")[0];
            if (!vars.containsKey(var)) throw new Fail("check '" + expr + "': '" + var + "' is not a ruleset variable");
            return e;
        }
        String[] r = navigate(e, vars, attrTypes, navLabels);
        if (r == null) throw new Fail("check '" + expr + "': cannot map it to a ruleset variable path through the vocabulary;"
                + " write the path instead (e.g. " + vars.keySet().iterator().next() + ".someAttribute)");
        return r[0];
    }

    /** Resolves "the <label> of <expr>" recursively: returns {path, type} or null. */
    static String[] navigate(String e, Map<String, String[]> vars, Map<String, String> attrTypes, Map<String, String> navLabels) {
        for (Map.Entry<String, String[]> v : vars.entrySet()) {
            String verb = v.getValue()[1] != null && !v.getValue()[1].isBlank() ? v.getValue()[1] : "the " + v.getKey();
            if (e.equalsIgnoreCase(verb) || e.equalsIgnoreCase(v.getKey())) return new String[] { v.getKey(), v.getValue()[0] };
        }
        String low = e.toLowerCase(Locale.ROOT);
        if (!low.startsWith("the ")) return null;
        for (int i = low.indexOf(" of "); i >= 0; i = low.indexOf(" of ", i + 1)) {
            String label = low.substring(4, i).strip();
            String[] owner = navigate(e.substring(i + 4).strip(), vars, attrTypes, navLabels);
            if (owner == null) continue;
            String attr = navLabels.get(owner[1] + "|" + label);
            if (attr == null) continue;
            return new String[] { owner[0] + "." + attr, attrTypes.getOrDefault(owner[1] + "." + attr, "") };
        }
        return null;
    }

    static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String escapeAttr(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }

    static String strField(Map<String, Object> m, String key, String def) {
        Object v = m.get(key);
        return v instanceof String ? (String) v : def;
    }

    static String jsonString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** Serializes an already-parsed JSON value back to compact JSON string (for CDATA embedding). */
    static String toJsonValue(Object v) {
        if (v == null) return "null";
        if (v instanceof String) return jsonString((String) v);
        if (v instanceof Boolean || v instanceof Number) return v.toString();
        if (v instanceof List) {
            @SuppressWarnings("unchecked") List<Object> l = (List<Object>) v;
            return "[" + l.stream().map(Odm::toJsonValue).collect(Collectors.joining(",")) + "]";
        }
        if (v instanceof Map) {
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) v;
            StringBuilder b = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (!first) b.append(",");
                first = false;
                b.append(jsonString(e.getKey())).append(":").append(toJsonValue(e.getValue()));
            }
            b.append("}");
            return b.toString();
        }
        return v.toString();
    }

    /**
     * Minimal JSON array parser. Only handles the flat structure produced by the agent:
     * top-level array of objects, field values are strings, numbers, booleans, null, objects, or string arrays.
     * No streaming: for test-suite files (typically < 500 KB) this is fast enough.
     */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> parseJsonArray(String json) {
        json = json.strip();
        if (!json.startsWith("[")) throw new Fail("test cases JSON must be an array (starts with '[')");
        return (List<Map<String, Object>>) parseValue(new int[]{0}, json);
    }

    static Object parseValue(int[] pos, String s) {
        skipWs(pos, s);
        if (pos[0] >= s.length()) throw new Fail("unexpected end of JSON at position " + pos[0]);
        char c = s.charAt(pos[0]);
        if (c == '"') return parseString(pos, s);
        if (c == '{') return parseObject(pos, s);
        if (c == '[') return parseArray(pos, s);
        if (c == 't') { expectLiteral(pos, s, "true"); return Boolean.TRUE; }
        if (c == 'f') { expectLiteral(pos, s, "false"); return Boolean.FALSE; }
        if (c == 'n') { expectLiteral(pos, s, "null"); return null; }
        if (c == '-' || Character.isDigit(c)) return parseNumber(pos, s);
        throw new Fail("unexpected character '" + c + "' at position " + pos[0]);
    }

    static void skipWs(int[] pos, String s) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    static void expectLiteral(int[] pos, String s, String lit) {
        if (!s.startsWith(lit, pos[0])) throw new Fail("expected '" + lit + "' at position " + pos[0]);
        pos[0] += lit.length();
    }

    static String parseString(int[] pos, String s) {
        pos[0]++; // opening "
        StringBuilder b = new StringBuilder();
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]++);
            if (c == '"') return b.toString();
            if (c == '\\' && pos[0] < s.length()) {
                char e = s.charAt(pos[0]++);
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u':
                        if (pos[0] + 4 > s.length()) throw new Fail("bad \\u escape in JSON at position " + pos[0]);
                        try { b.append((char) Integer.parseInt(s.substring(pos[0], pos[0] + 4), 16)); }
                        catch (NumberFormatException ex) { throw new Fail("bad \\u escape in JSON at position " + pos[0]); }
                        pos[0] += 4;
                        break;
                    default: b.append('\\'); b.append(e);
                }
            } else {
                b.append(c);
            }
        }
        throw new Fail("unterminated string in JSON");
    }

    static Number parseNumber(int[] pos, String s) {
        int start = pos[0];
        while (pos[0] < s.length() && "0123456789.-+eE".indexOf(s.charAt(pos[0])) >= 0) pos[0]++;
        String num = s.substring(start, pos[0]);
        try { if (num.contains(".") || num.contains("e") || num.contains("E")) return Double.valueOf(num); return Long.valueOf(num); }
        catch (NumberFormatException ex) { throw new Fail("invalid number '" + num + "' at position " + start); }
    }

    static Map<String, Object> parseObject(int[] pos, String s) {
        pos[0]++; // {
        Map<String, Object> m = new LinkedHashMap<>();
        skipWs(pos, s);
        if (pos[0] < s.length() && s.charAt(pos[0]) == '}') { pos[0]++; return m; }
        while (pos[0] < s.length()) {
            skipWs(pos, s);
            String key = parseString(pos, s);
            skipWs(pos, s);
            if (pos[0] >= s.length() || s.charAt(pos[0]) != ':') throw new Fail("expected ':' at position " + pos[0]);
            pos[0]++;
            m.put(key, parseValue(pos, s));
            skipWs(pos, s);
            if (pos[0] >= s.length()) break;
            char c = s.charAt(pos[0]);
            if (c == '}') { pos[0]++; return m; }
            if (c == ',') { pos[0]++; continue; }
            throw new Fail("expected ',' or '}' at position " + pos[0]);
        }
        throw new Fail("unterminated JSON object");
    }

    static List<Object> parseArray(int[] pos, String s) {
        pos[0]++; // [
        List<Object> l = new ArrayList<>();
        skipWs(pos, s);
        if (pos[0] < s.length() && s.charAt(pos[0]) == ']') { pos[0]++; return l; }
        while (pos[0] < s.length()) {
            l.add(parseValue(pos, s));
            skipWs(pos, s);
            if (pos[0] >= s.length()) break;
            char c = s.charAt(pos[0]);
            if (c == ']') { pos[0]++; return l; }
            if (c == ',') { pos[0]++; continue; }
            throw new Fail("expected ',' or ']' at position " + pos[0]);
        }
        throw new Fail("unterminated JSON array");
    }

    // ------------------------------------------------------------------------- arguments

    /** Option spec: name, takes a value, repeatable, required, default, help. */
    record Opt(String name, boolean value, boolean repeat, boolean required, String def, String help) {
        static Opt val(String n, String def, String help) { return new Opt(n, true, false, false, def, help); }
        static Opt req(String n, String help) { return new Opt(n, true, false, true, null, help); }
        static Opt flag(String n, String help) { return new Opt(n, false, false, false, null, help); }
    }

    record Cmd(String name, String help, List<String> positionals, List<Opt> opts) {}

    static final Cmd INIT = new Cmd("init", "scaffold XOM + rule project", List.of(), List.of(
            Opt.req("name", "rule project name, camelCase (e.g. LoanApproval)"),
            Opt.req("xom", "XOM project name (e.g. loan-approval-xom)"),
            Opt.req("base", "base name shared by .bom/.b2xa/.voc (e.g. loan-approval)"),
            Opt.req("package", "Java package of the XOM (e.g. com.example.loan)"),
            new Opt("var", true, true, true, null, "ruleset parameter name:Type[:IN|OUT|IN_OUT] (repeatable; default IN_OUT)"),
            Opt.req("packages", "ordered rule packages, one Fastpath task each, e.g. validation,scoring,decision"),
            Opt.val("ruleflow", "main-ruleflow", "ruleflow name"),
            Opt.val("locale", "en_US", "vocabulary locale"),
            Opt.val("version", "1.0", "ruleset.version in the .dep"),
            Opt.val("dir", ".", "parent directory for both projects"),
            Opt.val("props", null, "build .properties path (default <dir>/<name>.properties)"),
            Opt.flag("fetch-jackson", "download Jackson " + JACKSON_VERSION + " jars into lib/"),
            Opt.flag("force", "overwrite existing files")));
    static final Cmd RULE = new Cmd("rule", "create a .brl from a BAL body (stdin or --file)",
            List.of("project", "package", "name"), List.of(
            Opt.val("file", null, "file containing the BAL body (default: stdin)"),
            Opt.val("locale", "en_US", "rule locale"),
            Opt.flag("force", "overwrite an existing rule")));
    static final Cmd CHECK = new Cmd("check", "consistency, lint and best-practice checks", List.of("project"), List.of(
            Opt.flag("no-lint", "skip BAL/decision-table lint and best-practice warnings")));
    static final Cmd FIX = new Cmd("fix", "repair a project so Decision Center accepts it (.project/.classpath, <targets>, name)", List.of("project"), List.of(
            Opt.val("rename", null, "rename the rule project (folder, .ruleproject, .dop, .dep, .var, .bom, files named after it, build .properties) to this camelCase name"),
            Opt.flag("fastpath", "also set every ruleflow task to Fastpath (run `odm deps` first: rules that chain inside a task need splitting)"),
            Opt.flag("new-uuids", "replace every UUID by a fresh random one (placeholder or copied UUIDs clash in Decision Center)")));
    static final Cmd DEPS = new Cmd("deps", "rule dependencies (who writes what others read) vs the ruleflow order",
            List.of("project"), List.of(
            Opt.val("xom", null, "XOM project or source dir (default: the XOM named in .ruleproject)"),
            Opt.val("ruleflow", null, "ruleflow name (default: the one the .dop uses)"),
            Opt.flag("verbose", "also print what each rule reads and writes")));
    static final Cmd RULEFLOW = new Cmd("ruleflow", "rewrite the ruleflow as ordered rule tasks (keeps name + UUID)",
            List.of("project"), List.of(
            Opt.req("packages", "ordered Fastpath tasks, e.g. validation,scoring+pricing,decision ('+' = same task)"),
            Opt.val("name", null, "ruleflow name (default: the one the .dop uses)"),
            Opt.flag("force", "replace a non-linear ruleflow, or leave out packages that have rules")));
    static final String JAR_HELP = "rules-compiler.jar (used when there is no buildcommand/rules-compiler/rules-compiler.jar in the"
            + " working directory or the project root; then $ODM_RULES_COMPILER, then <skill>/tools/rules-compiler.jar)";
    static final Cmd XOM = new Cmd("xom", "compile XOM (--release 17) and package its jar", List.of("xom_dir"), List.of(
            Opt.val("release", "17", "javac --release level (must not exceed the JDK of the ODM release)"),
            Opt.val("jar", null, JAR_HELP)));
    static final Cmd JDK = new Cmd("jdk", "show the ODM release and the JDK the rules compiler needs", List.of(), List.of(
            Opt.val("jar", null, JAR_HELP)));
    static final Cmd COMPILER = new Cmd("compiler", "install rules-compiler.jar in <dir>/buildcommand/rules-compiler ($ODM_HOME, else the ODM Docker image)", List.of(), List.of(
            Opt.val("dir", ".", "project root"),
            Opt.val("odm-home", null, "ODM install directory (default: $ODM_HOME)"),
            Opt.val("tag", "latest", "ODM release of the " + ODM_IMAGE + " image used when there is no ODM install: latest, or the version the user asked for (9.0, 9.5, 9.6; 9.5.0.1 is read as 9.5)"),
            Opt.flag("force", "replace a jar already installed"),
            Opt.flag("accept-license", "the user accepted the IBM license terms of the jar taken from the Docker image (or set LICENSE=accept); without it, only the terms are copied, into buildcommand/licenses")));
    static final Cmd BUILD = new Cmd("build", "run the rules compiler (XOM embedded in the RuleApp) on the JDK of its ODM release", List.of("config"), List.of(
            Opt.val("jar", null, JAR_HELP),
            Opt.val("max-lines", "40", "max relevant lines to print"),
            Opt.flag("full", "print the full compiler log")));
    static final Cmd EXPORT = new Cmd("export", "zip rule project + compiled XOM for Decision Center import", List.of("project"), List.of(
            Opt.val("out", null, "archive path (default: <project>.zip next to the project)"),
            Opt.val("xom", null, "XOM project dir (default: the XOM named in .ruleproject)"),
            Opt.flag("no-check", "skip the `odm check` errors gate"),
            Opt.flag("force", "export even if the name has spaces, the .dep has <targets> or a task is not Fastpath")));
    static final Cmd TEST = new Cmd("test", "generate a TSTX test suite from a JSON test cases file",
            List.of("project", "suite_name"), List.of(
            Opt.req("cases", "JSON file describing test cases (array of {name, input, checks})"),
            Opt.val("operation", null, "operation name (.dop stem, default: first .dop in deployment/)"),
            Opt.val("locale", "en_US", "test suite locale"),
            Opt.flag("force", "overwrite an existing suite (keeps its UUID)")));

    static final Cmd DECISION_RUNNER = new Cmd("decision-runner", "install the Decision Runner runtime (the one Decision Center tests run on) in <dir>/buildcommand/decision-runner, for run-tests", List.of(), List.of(
            Opt.val("dir", ".", "project root"),
            Opt.val("tag", "latest", "ODM release of the " + ODM_IMAGE + " image: latest, or the version the user asked for (9.5, 9.6; 9.5.0.1 is read as 9.5)"),
            Opt.val("war", null, "take the jars from this DecisionRunner.war (file or exploded directory) instead of the Docker image"),
            Opt.flag("force", "replace a runtime already installed"),
            Opt.flag("accept-license", "the user accepted the IBM license terms of these jars (or set LICENSE=accept); without it, only the terms are copied, into buildcommand/licenses")));

    static final Cmd RUN_TESTS = new Cmd("run-tests", "run the tests/*.tstx suites locally on the last built ruleset (no Decision Center)",
            List.of("config"), List.of(
            Opt.val("suite", null, "run only tests/<suite>.tstx"),
            Opt.val("ruleset", null, "ruleset name when the RuleApp has several"),
            Opt.val("html", null, "HTML report path (default: <output>/test-report.html)"),
            Opt.val("engine", "auto", "auto (Decision Runner runtime when installed, else the rules compiler's engine), decision-runner or rules-compiler"),
            Opt.val("decision-runner", null, "Decision Runner runtime directory (used when there is no buildcommand/decision-runner in the working directory or the project root; then $ODM_DECISION_RUNNER)"),
            Opt.val("jar", null, JAR_HELP)));

    static final String USAGE = "usage: odm <init|rule|check|fix|deps|ruleflow|xom|jdk|compiler|decision-runner|build|export|test|run-tests|uuid> [options]   (odm <subcommand> -h for details)\n\n"
            + "ODM Decision Service helper " + VERSION + ": scaffold boilerplate, add rules, check consistency, build, export, test.\n"
            + Stream.of(INIT, RULE, CHECK, FIX, DEPS, RULEFLOW, XOM, JDK, COMPILER, DECISION_RUNNER, BUILD, EXPORT, TEST, RUN_TESTS).map(c -> String.format("  %-15s %s", c.name, c.help)).collect(Collectors.joining("\n"))
            + "\n  uuid            print a fresh UUID";

    static final class Args {
        final Map<String, List<String>> vals = new HashMap<>();
        final List<String> pos = new ArrayList<>();
        final Cmd cmd;

        Args(Cmd cmd) { this.cmd = cmd; }

        String get(String n) {
            List<String> v = vals.get(n);
            return v == null || v.isEmpty() ? null : v.get(v.size() - 1);
        }

        List<String> all(String n) { return vals.getOrDefault(n, List.of()); }

        boolean flag(String n) { return vals.containsKey(n); }

        String pos(int i) { return pos.get(i); }

        static Args parse(Cmd cmd, String[] argv) {
            Args a = new Args(cmd);
            Map<String, Opt> byName = new LinkedHashMap<>();
            for (Opt o : cmd.opts) byName.put(o.name, o);
            for (int i = 0; i < argv.length; i++) {
                String s = argv[i];
                if (s.equals("-h") || s.equals("--help")) {
                    System.out.println(help(cmd));
                    throw new Fail("", 0);
                }
                if (s.startsWith("--") && s.length() > 2) {
                    String n = s.substring(2), v = null;
                    int eq = n.indexOf('=');
                    if (eq >= 0) { v = n.substring(eq + 1); n = n.substring(0, eq); }
                    Opt o = byName.get(n);
                    if (o == null) throw new Fail("odm " + cmd.name + ": unknown option --" + n + "\n\n" + help(cmd), 2);
                    if (o.value) {
                        if (v == null) {
                            if (i + 1 >= argv.length) throw new Fail("odm " + cmd.name + ": --" + n + " needs a value", 2);
                            v = argv[++i];
                        }
                        List<String> list = a.vals.computeIfAbsent(n, k -> new ArrayList<>());
                        if (!o.repeat) list.clear();
                        list.add(v);
                    } else {
                        if (v != null) throw new Fail("odm " + cmd.name + ": --" + n + " takes no value", 2);
                        a.vals.put(n, List.of());
                    }
                } else {
                    a.pos.add(s);
                }
            }
            List<String> missing = new ArrayList<>();
            for (Opt o : cmd.opts) {
                if (o.required && !a.vals.containsKey(o.name)) missing.add("--" + o.name);
                if (o.def != null && !a.vals.containsKey(o.name)) a.vals.put(o.name, List.of(o.def));
            }
            if (a.pos.size() < cmd.positionals.size()) {
                missing.addAll(cmd.positionals.subList(a.pos.size(), cmd.positionals.size()));
            } else if (a.pos.size() > cmd.positionals.size()) {
                throw new Fail("odm " + cmd.name + ": unexpected argument(s) " + a.pos.subList(cmd.positionals.size(), a.pos.size())
                        + "\n\n" + help(cmd), 2);
            }
            if (!missing.isEmpty()) {
                throw new Fail("odm " + cmd.name + ": missing required argument(s): " + String.join(", ", missing) + "\n\n" + help(cmd), 2);
            }
            return a;
        }

        static String help(Cmd cmd) {
            StringBuilder b = new StringBuilder("usage: odm " + cmd.name);
            for (String p : cmd.positionals) b.append(' ').append(p);
            b.append(" [options]\n\n").append(cmd.help).append("\n\noptions:\n");
            for (Opt o : cmd.opts) {
                String left = "--" + o.name + (o.value ? " <" + o.name.toUpperCase(Locale.ROOT).replace('-', '_') + ">" : "");
                String extra = (o.required ? " (required)" : "") + (o.def != null ? " (default: " + o.def + ")" : "");
                b.append(String.format("  %-26s %s%s%n", left, o.help, extra));
            }
            return b.toString().stripTrailing();
        }
    }
}

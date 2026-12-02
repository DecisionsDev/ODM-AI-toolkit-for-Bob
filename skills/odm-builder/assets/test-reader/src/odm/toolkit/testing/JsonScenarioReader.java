package odm.toolkit.testing;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.batch.api.BatchProperty;
import javax.batch.api.chunk.AbstractItemReader;
import javax.inject.Inject;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ibm.rules.cdi.core.RuntimeError;
import com.ibm.rules.cdi.core.Scenario;
import com.ibm.rules.cdi.core.Test;

/**
 * Generic Decision Center test-suite reader: builds scenarios and tests from the JSON that
 * `odm test` embeds in the .tstx (stringProperty "testCases").
 *
 * JSON shape:
 * <pre>
 * {
 *   "variables": { "transaction": "com.example.Transaction" },          // ruleset parameter -> XOM class
 *   "tests":     { "transaction.fraudDecision Equals": "transaction.fraudDecision" },  // predicate id -> operand
 *   "scenarios": [ { "name": "...", "description": "...",
 *                    "inputs":   { "transaction": { ... } },
 *                    "expected": { "transaction.fraudDecision Equals": "APPROVE" } } ]
 * }
 * </pre>
 *
 * The class is shipped inside the managed XOM library by `odm export`, so Decision Center and the
 * Decision Runner load it from the XOM class loader: nothing to install on the server.
 */
public class JsonScenarioReader extends AbstractItemReader {

    @Inject
    @BatchProperty(name = "testCases")
    String testCases;

    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true);
    private final List<JsonNode> scenarios = new ArrayList<>();
    private JsonNode variables;
    private JsonNode tests;
    private int index;

    @Override
    public void open(Serializable checkpoint) throws Exception {
        if (testCases == null || testCases.trim().isEmpty()) {
            throw new IllegalStateException("JsonScenarioReader: the 'testCases' property is empty."
                    + " Regenerate the .tstx with `odm test`.");
        }
        JsonNode root = mapper.readTree(testCases);
        variables = root.path("variables");
        tests = root.path("tests");
        for (JsonNode s : root.path("scenarios")) scenarios.add(s);
        index = checkpoint instanceof Integer ? (Integer) checkpoint : 0;
    }

    @Override
    public Serializable checkpointInfo() {
        return index;
    }

    @Override
    public Object readItem() throws Exception {
        if (index >= scenarios.size()) return null;
        JsonNode s = scenarios.get(index);
        index++;

        Scenario scenario = new Scenario();
        scenario.setId(String.valueOf(index));
        scenario.setName(s.path("name").asText("Scenario " + index));
        if (s.hasNonNull("description")) scenario.setDescription(s.get("description").asText());

        ClassLoader xom = getClass().getClassLoader();
        for (Iterator<Map.Entry<String, JsonNode>> it = s.path("inputs").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> in = it.next();
            String var = in.getKey();
            try {
                String type = variables.path(var).asText(null);
                if (type == null) throw new IllegalArgumentException("no type declared for ruleset parameter '" + var + "'");
                Object value = mapper.convertValue(in.getValue(), Class.forName(type, true, xom));
                scenario.addInputParameter(var, value);
            } catch (Exception e) {
                scenario.addError(new RuntimeError(new IllegalArgumentException("Input '" + var + "': " + e.getMessage(), e)));
            }
        }

        for (Iterator<Map.Entry<String, JsonNode>> it = s.path("expected").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> ex = it.next();
            Test test = new Test();
            test.setId(ex.getKey());
            test.setName(ex.getKey());
            try {
                Type target = operandType(tests.path(ex.getKey()).asText(null), xom);
                Object expected = target == null
                        ? mapper.treeToValue(ex.getValue(), Object.class)
                        : mapper.convertValue(ex.getValue(), mapper.getTypeFactory().constructType(target));
                test.setExpectedValues(new Object[] { expected });
            } catch (Exception e) {
                test.addError(new RuntimeError(new IllegalArgumentException("Expected value of '" + ex.getKey() + "': " + e.getMessage(), e)));
            }
            scenario.addTest(test);
        }
        return scenario;
    }

    /** Java type of an operand such as "transaction.riskScore.totalScore", from the XOM getters; null if unknown. */
    private Type operandType(String operand, ClassLoader xom) {
        if (operand == null) return null;
        String[] parts = operand.split("\\.");
        String type = variables.path(parts[0]).asText(null);
        if (type == null) return null;
        try {
            Type current = Class.forName(type, false, xom);
            for (int i = 1; i < parts.length; i++) {
                if (!(current instanceof Class)) return null;
                Method getter = getter((Class<?>) current, parts[i]);
                if (getter == null) return null;
                current = getter.getGenericReturnType();
            }
            return current;
        } catch (Exception e) {
            return null;
        }
    }

    private static Method getter(Class<?> c, String attr) {
        String cap = Character.toUpperCase(attr.charAt(0)) + attr.substring(1);
        for (String name : new String[] { "get" + cap, "is" + cap, attr }) {
            try {
                return c.getMethod(name);
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }
}

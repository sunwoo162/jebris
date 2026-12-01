package jebris.extension;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import jebris.util.Json;

/** Runtime fields of a validated contracts/v1/extension-manifest document. */
public final class ExtensionManifest {
    static final String API_PLACEHOLDER = "${CAREERON_API}";
    private static final Set<String> FIELDS = Set.of("schemaVersion", "id", "version", "displayName",
            "keywords", "intents", "permissions", "endpoint", "auth", "outputs", "ai", "timeoutMs");
    private static final Pattern EXTENSION_ID = Pattern.compile("[a-z][a-z0-9-]*");
    private static final Pattern VERSION = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.+-]+)?");
    private static final Pattern CONTRACT_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,159}");
    private static final Pattern PERMISSION = Pattern.compile("[a-z][a-z0-9_]*:[a-z][a-z0-9_]*");
    private static final Pattern API_PATH = Pattern.compile("/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+");
    private static final Set<String> OUTPUTS = Set.of("voice", "card");
    private static final Set<String> AI_USES = Set.of("none", "summary_only");

    private final String id;
    private final String displayName;
    private final List<String> keywords;
    private final List<String> intents;
    private final String endpoint;
    private final List<String> outputs;
    private final int timeoutMs;

    private ExtensionManifest(String id, String displayName, List<String> keywords, List<String> intents,
            String endpoint, List<String> outputs, int timeoutMs) {
        this.id = id;
        this.displayName = displayName;
        this.keywords = keywords;
        this.intents = intents;
        this.endpoint = endpoint;
        this.outputs = outputs;
        this.timeoutMs = timeoutMs;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public List<String> keywords() { return keywords; }
    public List<String> intents() { return intents; }
    public String endpoint() { return endpoint; }
    public List<String> outputs() { return outputs; }
    public int timeoutMs() { return timeoutMs; }

    public static List<ExtensionManifest> load(Path directory, Consumer<String> warn) {
        List<ExtensionManifest> manifests = new ArrayList<>();
        try (var children = Files.list(directory)) {
            for (Path file : children.filter(path -> path.toString().endsWith(".json")).sorted().toList()) {
                try {
                    manifests.add(parse(file.getFileName().toString(), Files.readString(file)));
                } catch (IOException | RuntimeException e) {
                    String filename = file.getFileName().toString().replaceAll("[\\p{Cntrl}]", "?");
                    warn.accept("확장 manifest를 읽지 못했어요 (" + filename + ").");
                }
            }
        } catch (IOException | java.io.UncheckedIOException | SecurityException e) {
            warn.accept("확장 manifest 폴더를 읽지 못했어요.");
        }
        return List.copyOf(manifests);
    }

    public static ExtensionManifest parse(String filename, String json) {
        Map<String, Object> fields = Json.asMap(Json.parse(json));
        require(fields != null && fields.keySet().equals(FIELDS), "manifest fields");
        require(isInteger(fields.get("schemaVersion"), 1, 1), "schemaVersion");
        String id = text(fields, "id");
        require(EXTENSION_ID.matcher(id).matches() && (id + ".json").equals(filename), "id");
        require(VERSION.matcher(text(fields, "version")).matches(), "version");
        String displayName = text(fields, "displayName");
        List<String> keywords = strings(fields, "keywords", 0, value -> !value.isEmpty());
        List<String> intents = strings(fields, "intents", 1, CONTRACT_ID.asMatchPredicate());
        strings(fields, "permissions", 0, PERMISSION.asMatchPredicate());
        String endpoint = text(fields, "endpoint");
        require(validEndpoint(endpoint), "endpoint");
        require("extension-token".equals(fields.get("auth")), "auth");
        List<String> outputs = strings(fields, "outputs", 1, OUTPUTS::contains);

        Map<String, Object> ai = Json.asMap(fields.get("ai"));
        require(ai != null && ai.get("use") instanceof String use && AI_USES.contains(use)
                && Set.of("use", "cacheKey").containsAll(ai.keySet()), "ai.use");
        boolean summary = "summary_only".equals(ai.get("use"));
        if (summary || ai.containsKey("cacheKey")) {
            strings(ai, "cacheKey", summary ? 1 : 0, CONTRACT_ID.asMatchPredicate());
        }
        Object timeout = fields.get("timeoutMs");
        require(isInteger(timeout, 1, 3000), "timeoutMs");
        return new ExtensionManifest(id, displayName, keywords, intents, endpoint, outputs,
                ((Number) timeout).intValue());
    }

    private static boolean validEndpoint(String endpoint) {
        if (endpoint.startsWith(API_PLACEHOLDER)) {
            return API_PATH.matcher(endpoint.substring(API_PLACEHOLDER.length())).matches();
        }
        return endpoint.startsWith("https://") && URI.create(endpoint).getHost() != null;
    }

    static boolean isInteger(Object value, int min, int max) {
        if (!(value instanceof Number number)) {
            return false;
        }
        double candidate = number.doubleValue();
        return candidate >= min && candidate <= max && candidate == number.intValue();
    }

    private static String text(Map<String, Object> fields, String field) {
        Object value = fields.get(field);
        require(value instanceof String string && !string.isEmpty(), field);
        return (String) value;
    }

    private static List<String> strings(Map<String, Object> fields, String field, int minimum, Predicate<String> rule) {
        List<Object> values = Json.asList(fields.get(field));
        require(values != null && values.size() >= minimum && new HashSet<>(values).size() == values.size(), field);
        List<String> strings = new ArrayList<>();
        for (Object value : values) {
            require(value instanceof String string && rule.test(string), field);
            strings.add((String) value);
        }
        return List.copyOf(strings);
    }

    private static void require(boolean condition, String field) {
        if (!condition) {
            throw new IllegalArgumentException("Invalid " + field);
        }
    }
}

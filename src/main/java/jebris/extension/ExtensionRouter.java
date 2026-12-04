package jebris.extension;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.regex.Pattern;

import jebris.util.Json;
import jebris.extension.devlog.DevlogIntent;

/** Matches an explicit intent or keyword before any private context or model is needed. */
public final class ExtensionRouter {
    private static final System.Logger LOG = System.getLogger(ExtensionRouter.class.getName());
    private static final Pattern ASCII_WORD = Pattern.compile("[a-z0-9_]");
    private static final int MAX_SPEECH_LENGTH = 1300;
    private final List<ExtensionManifest> manifests;
    private final List<Keyword> keywords;
    private final LongFunction<String> userRefs;
    private final Transport transport;

    public ExtensionRouter(List<ExtensionManifest> manifests, LongFunction<String> userRefs, Transport transport) {
        this.manifests = manifests.stream().sorted(Comparator.comparing(ExtensionManifest::id)).toList();
        this.keywords = this.manifests.stream()
                .flatMap(manifest -> manifest.keywords().stream()
                        .map(ExtensionRouter::normalize)
                        .filter(keyword -> !keyword.isEmpty())
                        .map(keyword -> new Keyword(manifest, compile(keyword), keyword.length())))
                .sorted(Comparator.comparingInt(Keyword::length).reversed())
                .toList();
        this.userRefs = userRefs;
        this.transport = transport;
    }

    public static ExtensionRouter configured() {
        return configured(System::getenv, ExtensionTransport.configured(System::getenv));
    }

    static ExtensionRouter configured(Function<String, String> env, Transport transport) {
        if (!"true".equalsIgnoreCase(env.apply("JEBRIS_EXTENSIONS_ENABLED"))) {
            return new ExtensionRouter(List.of(), id -> null, transport);
        }
        String directory = env.apply("JEBRIS_EXTENSION_DIR");
        String linksFile = env.apply("JEBRIS_EXTENSION_USER_REFS_FILE");
        List<ExtensionManifest> manifests;
        try {
            manifests = ExtensionManifest.load(Path.of(directory == null ? "extensions" : directory),
                    warning -> LOG.log(System.Logger.Level.WARNING, warning));
        } catch (InvalidPathException e) {
            LOG.log(System.Logger.Level.WARNING, "확장 manifest 폴더를 읽지 못했어요.");
            manifests = List.of();
        }
        Map<Long, String> links = ExtensionAccountLinks.load(linksFile,
                warning -> LOG.log(System.Logger.Level.WARNING, warning));
        return new ExtensionRouter(manifests, links::get, transport);
    }

    public Optional<String> answer(String text, long memberId) {
        Optional<Route> match = match(normalize(text));
        if (match.isEmpty()) {
            // Known workspace intents stay local even when manifests are disabled or unavailable.
            if (DevlogIntent.recognizes(normalize(text))) return Optional.of(unavailable("개발 기록"));
            return Optional.empty();
        }
        Route route = match.get();
        ExtensionManifest manifest = route.manifest();
        String userRef = userRefs.apply(memberId);
        if (!ExtensionAccountLinks.valid(userRef)) {
            return Optional.of(unavailable(manifest));
        }
        String body = Json.stringify(Map.of("schemaVersion", 1, "intent", route.intent(),
                "userRef", userRef, "slots", "devlog".equals(manifest.id()) ? DevlogIntent.slots(text) : Map.of(),
                "locale", "ko-KR", "outputs", manifest.outputs()));
        CompletableFuture<String> response = null;
        try {
            response = transport.send(manifest, body);
            String speech = readSpeech(response.get(manifest.timeoutMs(), TimeUnit.MILLISECONDS), route.intent());
            return Optional.of(speech);
        } catch (InterruptedException e) {
            response.cancel(true);
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            response.cancel(true);
            LOG.log(System.Logger.Level.WARNING, "확장 응답 시간 초과: {0}", manifest.id());
        } catch (ExecutionException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "확장 응답 실패: {0}", manifest.id());
        }
        return Optional.of(unavailable(manifest));
    }

    private static String unavailable(ExtensionManifest manifest) {
        return unavailable(manifest.displayName());
    }

    private static String unavailable(String displayName) {
        return displayName + " 기능을 지금 불러오지 못했어요. 연결 설정을 확인한 뒤 같은 명령을 다시 요청해 주세요.";
    }

    private Optional<Route> match(String text) {
        for (ExtensionManifest manifest : manifests) {
            for (String intent : manifest.intents()) {
                if (normalize(intent).equals(text)) {
                    return Optional.of(new Route(manifest, intent));
                }
            }
        }
        // Built-in devlog predicates run before literal keyword fallback, so harmless word order
        // changes cannot fall through to the personal assistant/model path.
        String devlogIntent = DevlogIntent.match(text);
        if (devlogIntent != null) {
            for (ExtensionManifest manifest : manifests) {
                if ("devlog".equals(manifest.id()) && manifest.intents().contains(devlogIntent)) {
                    return Optional.of(new Route(manifest, devlogIntent));
                }
            }
        }
        for (Keyword keyword : keywords) {
            if (keyword.pattern().matcher(text).find()) {
                // Manifest v1 lists keywords for the extension. The first intent is its default.
                ExtensionManifest manifest = keyword.manifest();
                if ("devlog".equals(manifest.id())) {
                    String intent = DevlogIntent.match(text);
                    if (intent != null && manifest.intents().contains(intent)) return Optional.of(new Route(manifest, intent));
                }
                return Optional.of(new Route(manifest, manifest.intents().get(0)));
            }
        }
        return Optional.empty();
    }

    private static String readSpeech(String json, String intent) {
        Map<String, Object> response = Json.asMap(Json.parse(json));
        if (response != null && ExtensionManifest.isInteger(response.get("schemaVersion"), 1, 1)
                && intent.equals(response.get("intent")) && response.get("speech") instanceof String speech
                && !speech.isBlank() && speech.length() <= MAX_SPEECH_LENGTH) {
            return speech.strip();
        }
        throw new IllegalArgumentException("Invalid extension speech");
    }

    private static String normalize(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFC).strip().toLowerCase(Locale.ROOT);
    }

    private static Pattern compile(String keyword) {
        String start = ASCII_WORD.matcher(keyword.substring(0, 1)).matches() ? "(?<![a-z0-9_])" : "";
        String end = ASCII_WORD.matcher(keyword.substring(keyword.length() - 1)).matches() ? "(?![a-z0-9_])" : "";
        return Pattern.compile(start + Pattern.quote(keyword) + end);
    }

    @FunctionalInterface
    public interface Transport {
        CompletableFuture<String> send(ExtensionManifest manifest, String body);
    }

    private record Route(ExtensionManifest manifest, String intent) {}
    private record Keyword(ExtensionManifest manifest, Pattern pattern, int length) {}
}

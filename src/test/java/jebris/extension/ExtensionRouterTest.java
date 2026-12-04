package jebris.extension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import jebris.util.Json;

public class ExtensionRouterTest {
    public static void main(String[] args) throws Exception {
        var fixture = Files.createTempFile("jebris-extension-runtime-links", ".txt");
        try {
            Files.writeString(fixture, "52=usr_fixture-52\n");
            List<String> intents = new ArrayList<>();
            ExtensionRouter.Transport fakeTransport = (manifest, body) -> {
                Map<String, Object> request = Json.asMap(Json.parse(body));
                check("usr_fixture-52".equals(request.get("userRef")), "uses the configured opaque ref");
                String intent = Json.str(request, "intent");
                intents.add(intent);
                return CompletableFuture.completedFuture(Json.stringify(
                        Map.of("schemaVersion", 1, "intent", intent, "speech", "확장 응답이에요.")));
            };
            ExtensionRouter disabled = ExtensionRouter.configured(Map.of(
                    "JEBRIS_EXTENSION_USER_REFS_FILE", fixture.toString())::get, fakeTransport);
            check(disabled.answer("PR", 52).orElseThrow().contains("같은 명령을 다시 요청") && intents.isEmpty(), "disabled by default");
            check(disabled.answer("preview the schedule", 52).isEmpty(), "disabled devlog keeps unrelated requests personal");
            for (String query : List.of("커밋", "devlog.pr_summary", "이번 주 팀 활동")) check(disabled.answer(query, 52).orElseThrow().contains("같은 명령을 다시 요청"), "disabled known commands stay local");
            ExtensionRouter enabled = ExtensionRouter.configured(Map.of(
                    "JEBRIS_EXTENSIONS_ENABLED", "true", "JEBRIS_EXTENSION_DIR", "extensions",
                    "JEBRIS_EXTENSION_USER_REFS_FILE", fixture.toString())::get, fakeTransport);
            check(enabled.answer("PR", 52).orElseThrow().equals("확장 응답이에요."),
                    "loads and calls the configured extension");
            check(enabled.answer("PR", 53).orElseThrow().contains("지금 불러오지 못했어요"),
                    "an unlinked account cannot use another account's reference");
            check(intents.equals(List.of("devlog.pr_summary")), "only the linked account calls transport");

            String json = Files.readString(Path.of("extensions/devlog.json"));
            ExtensionManifest devlog = ExtensionManifest.parse("devlog.json", json);
            Map<String, Object> team = Json.asMap(Json.parse(json));
            team.put("id", "team");
            team.put("keywords", List.of("팀 커밋"));
            team.put("intents", List.of("team.activity", "team.vote"));
            ExtensionRouter overlapping = new ExtensionRouter(
                    List.of(ExtensionManifest.parse("team.json", Json.stringify(team)), devlog),
                    id -> "usr_fixture-52", fakeTransport);
            overlapping.answer("팀 커밋 알려줘", 52);
            overlapping.answer("team.vote", 52);
            check(intents.equals(List.of("devlog.pr_summary", "team.activity", "team.vote")),
                    "longest keyword and explicit non-default intent route deterministically");
        } finally {
            Files.delete(fixture);
        }
        System.out.println("ExtensionRouterTest passed");
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}

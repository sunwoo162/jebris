package jebris.extension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import jebris.extension.devlog.DevlogIntent;
import jebris.util.Json;

public class DevlogRoutingTest {
    public static void main(String[] args) throws Exception {
        ExtensionManifest manifest = ExtensionManifest.parse("devlog.json", Files.readString(Path.of("extensions/devlog.json")));
        List<Map<String, Object>> requests = new ArrayList<>();
        ExtensionRouter router = new ExtensionRouter(List.of(manifest), id -> id == 7 ? "usr_fixture-user" : null,
                (target, body) -> {
                    Map<String, Object> request = Json.asMap(Json.parse(body));
                    requests.add(request);
                    return CompletableFuture.completedFuture(Json.stringify(Map.of("schemaVersion", 1,
                            "intent", request.get("intent"), "speech", "근거가 있는 합성 답변이에요.")));
                });
        String[][] queries = {
                {"최근 PR 요약해줘", "devlog.pr_summary"},
                {"이번 주 우리 팀 뭐 했어?", "devlog.team_activity"},
                {"PRJ-1 공모전 어디까지 됐어?", "devlog.progress"},
                {"디자인 바뀐 거 있어?", "devlog.design_changes"},
                {"마감 전에 남은 거 뭐야?", "devlog.remaining"},
                {"CI 왜 깨졌어?", "devlog.ci_status"},
                {"팀 활동을 이번 주 기준으로 알려줘", "devlog.team_activity"}
        };
        for (String[] query : queries) {
            check(router.answer(query[0], 7).orElseThrow().contains("합성"), "routes known intent");
            Map<String, Object> request = requests.get(requests.size() - 1);
            check(query[1].equals(request.get("intent")), "selects intent " + query[1]);
            check(request.keySet().equals(java.util.Set.of("schemaVersion", "intent", "userRef", "slots", "locale", "outputs")), "only minimal envelope");
            check(!Json.stringify(request).contains(query[0]), "does not send the utterance");
        }
        check(Json.asMap(requests.get(2).get("slots")).get("projectId").equals("PRJ-1"), "opaque selector only");
        check(DevlogIntent.slots("PRJ-1 PRJ-2").isEmpty(), "multiple selectors require clarification");
        check(router.answer("최근 PR", 8).orElseThrow().contains("불러오지 못했어요"), "unlinked account is unavailable");
        check(requests.size() == 7, "unlinked account never sends");
        check(router.answer("내일 일정", 7).isEmpty(), "personal schedule stays local");
        ExtensionRouter broken = new ExtensionRouter(List.of(manifest), id -> "usr_fixture-user",
                (target, body) -> CompletableFuture.failedFuture(new IllegalStateException("synthetic outage")));
        for (String[] query : queries) check(broken.answer(query[0], 7).orElseThrow().contains("불러오지 못했어요"), "outage never falls through to model");
        System.out.println("DevlogRoutingTest passed (6 intents + reordered weekly query; minimal slots; no live calls)");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

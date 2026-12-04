package jebris.extension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import jebris.util.Json;

public final class PlanningKitTest {
    public static void main(String[] args) throws Exception {
        String root = jebris.testutil.TestContracts.root().toString();
        if (root == null) throw new AssertionError("shared D26 fixture directory required");
        Map<String,Object> fixture = Json.asMap(Json.parse(Files.readString(Path.of(root,"fixtures/valid/planning-kit/d26.json"))));
        Map<String,Object> kit = PlanningKit.project(fixture);
        check(kit.equals(fixture), "preserves all planning fields verbatim");
        check(kit != fixture, "does not share input mutable map");
        Map<String,Object> component = new java.util.LinkedHashMap<>(Map.of(
            "featureId","ui", "repository","fixture/ui", "license","MIT", "reason","합성 선정 이유", "attribution","fixture/ui 출처 표시",
            "sourceUrl","https://github.com/fixture/ui", "checkedAt","2026-12-04T00:00:00Z", "stars",20L,
            "lastPushedAt","2026-12-01T00:00:00Z", "ruleReview",fixture.get("ruleReview")));
        fixture.put("components",List.of(component));
        check(((List<?>) PlanningKit.project(fixture).get("components")).size()==1, "valid component kept");
        for (String bad : List.of("https://token@github.com/fixture/ui", "https://github.com/other/ui", "http://localhost/private")) {
            component.put("sourceUrl",bad); rejected(() -> PlanningKit.project(fixture));
        }
        component.put("sourceUrl","https://github.com/fixture/ui"); component.put("license","GPL-3.0-only");
        rejected(() -> PlanningKit.project(fixture)); component.put("license","MIT");
        fixture.put("policy","old"); rejected(() -> PlanningKit.project(fixture)); fixture.put("policy","D26");
        fixture.put("curriculum",List.of()); rejected(() -> PlanningKit.project(fixture));
        System.out.println("PlanningKitTest passed (shared contract, exact checklist and canonical sources)");
    }
    private static void rejected(Runnable run) {
        try {run.run();} catch (IllegalArgumentException expected) {return;}
        throw new AssertionError("invalid planning data accepted");
    }
    private static void check(boolean result,String message) {if(!result)throw new AssertionError(message);}
}

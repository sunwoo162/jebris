package jebris.extension.opportunity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jebris.extension.ExtensionManifest;
import jebris.util.Json;

/** Synthetic v1 documents for tests. No real user data, endpoints or tokens. */
final class SyntheticV1 {
    private SyntheticV1() {}

    static ExtensionManifest manifest(int timeoutMs, String... intents) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schemaVersion", 1);
        m.put("id", "opportunity");
        m.put("version", "1.0.0");
        m.put("displayName", "공고");
        m.put("keywords", List.of());
        m.put("intents", List.of(intents));
        m.put("permissions", List.of("opportunity:read"));
        m.put("endpoint", "${CAREERON_API}/ext/opportunity");
        m.put("auth", "extension-token");
        m.put("outputs", List.of("card"));
        m.put("ai", Map.of("use", "none"));
        m.put("timeoutMs", timeoutMs);
        return ExtensionManifest.parse("opportunity.json", Json.stringify(m));
    }

    static ExtensionManifest manifest() {
        return manifest(1000, OpportunityExtensionClient.LIST_INTENT, OpportunityExtensionClient.GET_INTENT);
    }

    static Map<String, Object> deadline(String id, String type, String date, String datetime, long changedAt) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("deadlineId", id);
        d.put("type", type);
        d.put("date", date);
        d.put("datetime", datetime);
        d.put("timezone", "Asia/Seoul");
        d.put("precision", datetime == null ? "date" : "minute");
        d.put("evidenceRefs", List.of("ev:official-1"));
        d.put("state", "confirmed");
        if (changedAt > 0) {
            d.put("changedAtRevision", changedAt);
        }
        return d;
    }

    static Map<String, Object> unknownDeadline(String id) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("deadlineId", id);
        d.put("type", "application");
        d.put("date", null);
        d.put("datetime", null);
        d.put("timezone", "Asia/Seoul");
        d.put("precision", "unknown");
        d.put("evidenceRefs", List.of());
        d.put("state", "unknown");
        return d;
    }

    @SafeVarargs
    static Map<String, Object> opportunity(String id, long revision, String state, String title,
                                           Map<String, Object>... deadlines) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("schemaVersion", 1);
        o.put("opportunityId", id);
        o.put("revision", revision);
        o.put("state", state);
        o.put("category", "scholarship");
        o.put("title", title);
        o.put("sourceRefs", List.of(Map.of("kind", "official", "url", "https://example.org/opportunities/1",
                "checkedAt", "2026-12-02T09:00:00+09:00")));
        o.put("observedAt", "2026-12-02T09:00:00+09:00");
        o.put("verifiedAt", "2026-12-02T09:00:00+09:00");
        o.put("eligibility", List.of());
        o.put("deadlines", new ArrayList<>(List.of(deadlines)));
        o.put("revisionReason", revision == 1 ? "initial" : "deadline_changed");
        o.put("updatedAt", "2026-12-02T09:00:00+09:00");
        return o;
    }

    static Map<String, Object> tombstone(String id, long revision) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("schemaVersion", 1);
        o.put("opportunityId", id);
        o.put("revision", revision);
        o.put("state", "tombstone");
        return o;
    }

    static String event(String eventId, String type, String id, long revision, long previousRevision) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", 1);
        if ("opportunity.revised".equals(type)) {
            payload.put("revisionReason", "deadline_changed");
            payload.put("previousRevision", previousRevision);
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("schemaVersion", 1);
        e.put("eventId", eventId);
        e.put("sequence", revision);
        e.put("occurredAt", "2026-12-02T09:00:00+09:00");
        e.put("type", type);
        e.put("subjectRef", Map.of("kind", "opportunity", "id", id, "revision", revision));
        e.put("payload", payload);
        return Json.stringify(e);
    }

    /** Extension response envelope as a JSON string. */
    static String response(String intent, List<?> items) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schemaVersion", 1);
        r.put("intent", intent);
        r.put("data", Map.of("items", items));
        return Json.stringify(r);
    }

    static Map<String, Object> parse(String json) {
        return Json.asMap(Json.parse(json));
    }
}

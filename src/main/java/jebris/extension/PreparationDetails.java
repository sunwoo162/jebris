package jebris.extension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jebris.util.Json;

final class PreparationDetails {
    static final List<String> STAGES = List.of("requirements", "documents", "review");

    private PreparationDetails() {}

    static List<Map<String, Object>> estimates(long requirements, long documents, long review) {
        long[] minutes = {requirements, documents, review};
        var tasks = new ArrayList<Map<String, Object>>(STAGES.size());
        for (int i = 0; i < STAGES.size(); i++) {
            if (minutes[i] < 1 || minutes[i] > 525600) {
                throw new IllegalArgumentException("Invalid preparation estimate");
            }
            tasks.add(Map.of("id", STAGES.get(i), "durationMinutes", minutes[i],
                    "predecessors", i == 0 ? List.of() : List.of(STAGES.get(i - 1))));
        }
        return List.copyOf(tasks);
    }

    static Map<String, Object> deadlines(String body, String opportunityId) {
        var source = opportunity(body, opportunityId);
        var confirmed = new ArrayList<Map<String, Object>>();
        if ("open".equals(source.get("state")) && source.get("verifiedAt") instanceof String) {
            for (Object entry : list(source.get("deadlines"))) {
                var value = object(entry);
                if ("confirmed".equals(value.get("state"))) confirmed.add(deadline(value));
            }
        }
        Object title = source.get("title");
        return Map.of("opportunityId", opportunityId, "revision", source.get("revision"),
                "title", title instanceof String value && !value.isBlank() && value.length() <= 2000 ? value : opportunityId,
                "deadlines", List.copyOf(confirmed));
    }

    static Map<String, Object> checklist(String body, String opportunityId) {
        var source = opportunity(body, opportunityId);
        var items = new ArrayList<Map<String, Object>>();
        for (Object entry : list(source.get("items"))) {
            var item = object(entry);
            items.add(Map.of("type", choice(item.get("type"), Set.of("recommendation_letter", "consent_form", "certificate")),
                    "status", choice(item.get("status"), Set.of("required", "not_required", "unknown")),
                    "evidenceRefs", list(item.get("evidenceRefs")).stream().map(PreparationDetails::text).toList(),
                    "relatedDeadlines", list(item.get("relatedDeadlines")).stream().map(PreparationDetails::checklistDeadline).toList()));
        }
        return Map.of("opportunityId", opportunityId, "revision", source.get("revision"),
                "items", List.copyOf(items), "schoolNominationDeadlines",
                list(source.get("schoolNominationDeadlines")).stream().map(PreparationDetails::checklistDeadline).toList());
    }

    static Map<String, Object> plan(String body, String opportunityId, String deadlineId) {
        var source = opportunity(body, opportunityId);
        var target = deadline(object(source.get("deadline")));
        var stages = new ArrayList<Map<String, Object>>();
        var remaining = new ArrayList<>(STAGES);
        for (Object entry : list(source.get("stages"))) {
            var stage = object(entry);
            String id = text(stage.get("id"));
            if (!remaining.remove(id)) throw invalid();
            stages.add(Map.of("id", id, "startsAt", instant(stage.get("startsAt")), "endsAt", instant(stage.get("endsAt"))));
        }
        if (!remaining.isEmpty() || !deadlineId.equals(target.get("deadlineId"))) throw invalid();
        return Map.of("opportunityId", opportunityId, "revision", source.get("revision"), "deadline", target,
                "planningCutoffAt", instant(source.get("planningCutoffAt")), "stages", List.copyOf(stages),
                "cutoffBasis", choice(source.get("cutoffBasis"), Set.of("start_of_deadline_date", "confirmed_deadline_time")));
    }

    private static Map<?, ?> opportunity(String body, String id) {
        var object = object(Json.parse(body));
        if (!id.equals(object.get("opportunityId")) || !(object.get("revision") instanceof Long revision)
                || revision < 1 || revision > 9007199254740991L) {
            throw invalid();
        }
        return object;
    }

    private static Map<String, Object> checklistDeadline(Object input) {
        var value = object(input);
        if ("unknown".equals(value.get("state"))) return Map.of("state", "unknown");
        if (!"confirmed".equals(value.get("state"))) throw invalid();
        return deadline(value);
    }

    private static Map<String, Object> deadline(Map<?, ?> value) {
        String id = text(value.get("deadlineId"));
        if (!validDeadlineId(id) || !"Asia/Seoul".equals(value.get("timezone"))) throw invalid();
        String date = LocalDate.parse(text(value.get("date"))).toString();
        String type = text(value.get("type"));
        String precision = choice(value.get("precision"), Set.of("date", "minute"));
        if ("date".equals(precision)) return Map.of("deadlineId", id, "type", type, "date", date, "precision", precision);
        String datetime = text(value.get("datetime"));
        OffsetDateTime.parse(datetime);
        return Map.of("deadlineId", id, "type", type, "date", date, "precision", precision, "datetime", datetime);
    }

    static boolean validDeadlineId(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,159}");
    }

    private static String instant(Object value) {
        return Instant.parse(text(value)).toString();
    }

    private static String text(Object value) {
        if (!(value instanceof String text) || text.isBlank() || text.length() > 256) throw invalid();
        return text;
    }

    private static String choice(Object value, Set<String> choices) {
        String result = text(value);
        if (!choices.contains(result)) throw invalid();
        return result;
    }

    private static Map<?, ?> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw invalid();
        return map;
    }

    private static List<?> list(Object value) {
        if (!(value instanceof List<?> list) || list.size() > 100) throw invalid();
        return list;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid preparation details");
    }
}

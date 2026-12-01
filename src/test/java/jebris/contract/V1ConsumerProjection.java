package jebris.contract;

import jebris.service.OpportunityBrief;
import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.DeadlineKind;
import jebris.service.OpportunityBrief.Opportunity;
import jebris.service.OpportunityBrief.State;
import jebris.util.Json;

import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Test-only expectations at the Jebris response boundary. The backend suite validates full producer schemas. */
final class V1ConsumerProjection {
    record OpportunityRevision(String eventId, String opportunityId, long revision, long previousRevision, String reason) {}
    record Proposal(String id, long version, String digest, List<String> trialSteps) {}
    record Manifest(String id, String displayName, String endpoint, List<String> cacheKey) {}

    private V1ConsumerProjection() {}

    static Opportunity opportunity(Map<String, Object> body) {
        requireV1(body);
        String id = text(body, "opportunityId");
        long revision = positiveInteger(body, "revision");
        String state = text(body, "state");
        if ("tombstone".equals(state)) return new Opportunity(id, revision, State.CANCELLED, null);

        State briefState = switch (state) {
            case "open" -> State.OPEN;
            case "needs_review" -> State.NEEDS_REVIEW;
            case "cancelled", "closed", "merged" -> State.CANCELLED;
            default -> throw invalid("opportunity state");
        };
        for (Object entry : array(body, "eligibility")) validateEligibility(object(entry));
        List<Deadline> deadlines = array(body, "deadlines").stream()
                .map(entry -> deadline(object(entry)))
                .flatMap(Optional::stream)
                .toList();
        return new Opportunity(id, revision, briefState, null, deadlines);
    }

    private static void validateEligibility(Map<String, Object> entry) {
        String verification = text(entry, "verification");
        Object value = entry.get("value");
        boolean verified = "verified".equals(verification);
        boolean hasEvidence = !strings(entry, "evidenceRefs").isEmpty();
        if (!entry.containsKey("value") || (verified && (value == null || !hasEvidence)) || (!verified && value != null)) {
            throw invalid("eligibility value or evidence");
        }
    }

    private static Optional<Deadline> deadline(Map<String, Object> entry) {
        if (!OpportunityBrief.KST.getId().equals(text(entry, "timezone"))) throw invalid("deadline timezone");

        String state = text(entry, "state");
        String precision = text(entry, "precision");
        var evidence = strings(entry, "evidenceRefs");
        if ("conflict".equals(state) && (evidence.size() < 2 || new HashSet<>(evidence).size() != evidence.size())) {
            throw invalid("conflict evidence");
        }
        if (!entry.containsKey("date") || !entry.containsKey("datetime")) throw invalid("deadline date or datetime");
        if ("unknown".equals(state) || "conflict".equals(state)) {
            if (!"unknown".equals(precision) || entry.get("date") != null || entry.get("datetime") != null) {
                throw invalid("unknown deadline precision/date");
            }
            return Optional.empty();
        }
        if (!"confirmed".equals(state) || evidence.isEmpty()) throw invalid("confirmed deadline state or evidence");

        String id = text(entry, "deadlineId");
        DeadlineKind kind = switch (text(entry, "type")) {
            case "school_nomination" -> DeadlineKind.SCHOOL_NOMINATION;
            case "application" -> DeadlineKind.STUDENT_APPLICATION;
            case "final_round" -> DeadlineKind.FINAL_ROUND;
            default -> DeadlineKind.OTHER;
        };
        // Zero denotes missing change history to the existing OpportunityBrief model.
        long changedAt = entry.containsKey("changedAtRevision") ? positiveInteger(entry, "changedAtRevision") : 0L;
        LocalDate date = deadlineDate(entry);
        return switch (precision) {
            case "date" -> {
                if (entry.get("datetime") != null) throw invalid("date precision requires a null deadline datetime");
                yield Optional.of(new Deadline(id, kind, date, changedAt));
            }
            case "minute" -> {
                var seoul = deadlineTime(entry).atZoneSameInstant(OpportunityBrief.KST);
                if (!seoul.toLocalDate().equals(date)) throw invalid("deadline datetime must match the Seoul date");
                yield Optional.of(new Deadline(id, kind, date, seoul.toLocalTime(), changedAt));
            }
            default -> throw invalid("deadline precision");
        };
    }

    private static LocalDate deadlineDate(Map<String, Object> entry) {
        String date = text(entry, "date");
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid("deadline date");
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException error) {
            throw invalid("deadline date");
        }
    }

    private static OffsetDateTime deadlineTime(Map<String, Object> entry) {
        String datetime = text(entry, "datetime");
        if (!datetime.matches(".*(?:Z|[+-][0-9]{2}:[0-9]{2})")) throw invalid("deadline datetime offset");
        try {
            return OffsetDateTime.parse(datetime);
        } catch (DateTimeParseException error) {
            throw invalid("deadline datetime");
        }
    }

    static OpportunityRevision opportunityRevision(Map<String, Object> body) {
        requireV1(body);
        var subject = object(body.get("subjectRef"));
        var payload = object(body.get("payload"));
        requireV1(payload);
        if (!"opportunity.revised".equals(text(body, "type")) || !"opportunity".equals(text(subject, "kind"))) {
            throw invalid("opportunity revision event");
        }
        long revision = positiveInteger(subject, "revision");
        long previousRevision = positiveInteger(payload, "previousRevision");
        if (previousRevision >= revision) throw invalid("previousRevision");
        return new OpportunityRevision(text(body, "eventId"), text(subject, "id"), revision,
                previousRevision, text(payload, "revisionReason"));
    }

    static Proposal proposal(Map<String, Object> body) {
        requireV1(body);
        String digest = text(body, "digest");
        if (!digest.matches("sha256:[0-9a-f]{64}")) throw invalid("digest");
        var steps = array(body, "trialSteps");
        if (steps.size() < 2) throw invalid("trialSteps");
        return new Proposal(text(body, "proposalId"), positiveInteger(body, "version"), digest,
                steps.stream().map(step -> text(object(step), "description")).toList());
    }

    static Manifest manifest(Map<String, Object> body) {
        requireV1(body);
        String displayName = text(body, "displayName");
        String endpoint = text(body, "endpoint");
        if (!endpoint.matches("\\$\\{CAREERON_API\\}/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+")) {
            URI url = URI.create(endpoint);
            if (!"https".equals(url.getScheme()) || url.getHost() == null) throw invalid("endpoint");
        }
        var ai = object(body.get("ai"));
        List<String> cacheKey = switch (text(ai, "use")) {
            case "none" -> List.of();
            case "summary_only" -> strings(ai, "cacheKey");
            default -> throw invalid("AI use");
        };
        if ("summary_only".equals(ai.get("use")) && cacheKey.isEmpty()) throw invalid("cacheKey");
        return new Manifest(text(body, "id"), displayName, endpoint, cacheKey);
    }

    static Map<String, Object> object(Object value) {
        var map = Json.asMap(value);
        if (map == null) throw invalid("object");
        return map;
    }

    static List<Object> array(Map<String, Object> body, String key) {
        var list = Json.asList(body.get(key));
        if (list == null) throw invalid(key);
        return list;
    }

    private static void requireV1(Map<String, Object> body) {
        if (!Long.valueOf(1).equals(body.get("schemaVersion"))) throw invalid("schemaVersion");
    }

    private static String text(Map<String, Object> body, String key) {
        return text(body.get(key), key);
    }

    private static String text(Object value, String key) {
        if (value instanceof String text && !text.isBlank()) return text;
        throw invalid(key);
    }

    private static long positiveInteger(Map<String, Object> body, String key) {
        if (body.get(key) instanceof Long value && value > 0) return value;
        throw invalid(key);
    }

    private static List<String> strings(Map<String, Object> body, String key) {
        return array(body, key).stream().map(item -> text(item, key)).toList();
    }

    private static IllegalArgumentException invalid(String description) {
        return new IllegalArgumentException("Invalid v1 " + description);
    }
}

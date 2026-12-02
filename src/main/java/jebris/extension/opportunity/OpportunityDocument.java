package jebris.extension.opportunity;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import jebris.service.OpportunityBrief;
import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.DeadlineKind;
import jebris.service.OpportunityBrief.Opportunity;
import jebris.service.OpportunityBrief.State;
import jebris.util.Json;

/**
 * A v1 opportunity (contracts/v1/opportunity.schema.json) projected to what the inbox needs.
 *
 * <p>Fail-closed: anything that does not fit the consumer projection is rejected with
 * IllegalArgumentException. unknown/conflict deadlines carry no date and produce no reminder.
 * title is null only for a tombstone.
 */
public record OpportunityDocument(Opportunity opportunity, String title) {
    static final int MAX_TITLE = 200;
    static final int MAX_DEADLINES = 30;
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern OFFSET = Pattern.compile(".*T.*(?:Z|[+-][0-9]{2}:[0-9]{2})");

    public OpportunityDocument {
        Objects.requireNonNull(opportunity);
    }

    public String id() {
        return opportunity.id();
    }

    public long revision() {
        return opportunity.revision();
    }

    public static OpportunityDocument fromV1(Map<String, Object> body) {
        requireV1(body);
        String id = text(body, "opportunityId");
        long revision = positive(body, "revision");
        String state = text(body, "state");
        if ("tombstone".equals(state)) {
            return new OpportunityDocument(new Opportunity(id, revision, State.CANCELLED, null), null);
        }
        State briefState = switch (state) {
            case "open" -> State.OPEN;
            case "needs_review" -> State.NEEDS_REVIEW;
            case "cancelled", "closed", "merged" -> State.CANCELLED;
            default -> throw invalid("state");
        };
        String title = cleanTitle(text(body, "title"));
        List<Object> entries = array(body, "deadlines");
        if (entries.size() > MAX_DEADLINES) throw invalid("deadlines");
        List<Deadline> deadlines = new ArrayList<>();
        for (Object entry : entries) {
            deadline(object(entry)).ifPresent(deadlines::add);
        }
        return new OpportunityDocument(new Opportunity(id, revision, briefState, null, deadlines), title);
    }

    private static Optional<Deadline> deadline(Map<String, Object> entry) {
        if (!OpportunityBrief.KST.getId().equals(entry.get("timezone"))) throw invalid("deadline timezone");
        if (!entry.containsKey("date") || !entry.containsKey("datetime")) throw invalid("deadline date");
        String state = text(entry, "state");
        String precision = text(entry, "precision");
        List<String> evidence = strings(entry, "evidenceRefs");
        if ("unknown".equals(state) || "conflict".equals(state)) {
            if (!"unknown".equals(precision) || entry.get("date") != null || entry.get("datetime") != null
                    || ("conflict".equals(state) && (evidence.size() < 2
                    || new HashSet<>(evidence).size() != evidence.size()))) {
                throw invalid("unconfirmed deadline");
            }
            return Optional.empty();
        }
        if (!"confirmed".equals(state) || evidence.isEmpty()) throw invalid("deadline state");
        String deadlineId = text(entry, "deadlineId");
        DeadlineKind kind = switch (text(entry, "type")) {
            case "school_nomination" -> DeadlineKind.SCHOOL_NOMINATION;
            case "application" -> DeadlineKind.STUDENT_APPLICATION;
            case "final_round" -> DeadlineKind.FINAL_ROUND;
            default -> DeadlineKind.OTHER;
        };
        // 0 means the producer gave no change history (OpportunityBrief legacy key form).
        long changedAt = entry.containsKey("changedAtRevision") ? positive(entry, "changedAtRevision") : 0L;
        LocalDate date = date(text(entry, "date"));
        return switch (precision) {
            case "date" -> {
                if (entry.get("datetime") != null) throw invalid("deadline datetime");
                yield Optional.of(new Deadline(deadlineId, kind, date, changedAt));
            }
            case "minute" -> {
                var seoul = dateTime(text(entry, "datetime")).atZoneSameInstant(OpportunityBrief.KST);
                if (!seoul.toLocalDate().equals(date)) throw invalid("deadline datetime");
                yield Optional.of(new Deadline(deadlineId, kind, date, seoul.toLocalTime().withSecond(0).withNano(0),
                        changedAt));
            }
            default -> throw invalid("deadline precision");
        };
    }

    /** Collapses whitespace and control characters; a title longer than the column is cut. */
    static String cleanTitle(String title) {
        String clean = title.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (clean.isEmpty()) throw invalid("title");
        return clean.length() <= MAX_TITLE ? clean : clean.substring(0, MAX_TITLE - 1) + "…";
    }

    private static LocalDate date(String value) {
        if (!DATE.matcher(value).matches()) throw invalid("deadline date");
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw invalid("deadline date");
        }
    }

    private static OffsetDateTime dateTime(String value) {
        if (!OFFSET.matcher(value).matches()) throw invalid("deadline datetime");
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            throw invalid("deadline datetime");
        }
    }

    static void requireV1(Map<String, Object> body) {
        if (body == null || !Long.valueOf(1).equals(body.get("schemaVersion"))) throw invalid("schemaVersion");
    }

    static Map<String, Object> object(Object value) {
        Map<String, Object> map = Json.asMap(value);
        if (map == null) throw invalid("object");
        return map;
    }

    static List<Object> array(Map<String, Object> body, String key) {
        List<Object> list = Json.asList(body.get(key));
        if (list == null) throw invalid(key);
        return list;
    }

    static String text(Map<String, Object> body, String key) {
        if (body.get(key) instanceof String value && !value.isBlank()) return value;
        throw invalid(key);
    }

    static long positive(Map<String, Object> body, String key) {
        if (body.get(key) instanceof Long value && value > 0) return value;
        throw invalid(key);
    }

    private static List<String> strings(Map<String, Object> body, String key) {
        List<String> values = new ArrayList<>();
        for (Object item : array(body, key)) {
            if (!(item instanceof String value) || value.isBlank()) throw invalid(key);
            values.add(value);
        }
        return values;
    }

    static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException("Invalid v1 opportunity " + field);
    }
}

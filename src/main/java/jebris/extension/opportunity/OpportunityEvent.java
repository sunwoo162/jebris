package jebris.extension.opportunity;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The opportunity reference inside a v1 event (contracts/v1/event.schema.json).
 * Payloads are minimal by contract, so the inbox fetches the referenced revision itself.
 */
public record OpportunityEvent(String eventId, String type, String opportunityId, long revision) {
    private static final Set<String> TYPES = Set.of("opportunity.created", "opportunity.revised",
            "opportunity.state_changed");

    /** Empty for non-opportunity events; IllegalArgumentException for a malformed opportunity event. */
    public static Optional<OpportunityEvent> fromV1(Map<String, Object> body) {
        OpportunityDocument.requireV1(body);
        String eventId = OpportunityDocument.text(body, "eventId");
        String type = OpportunityDocument.text(body, "type");
        if (!TYPES.contains(type)) {
            return Optional.empty();
        }
        Map<String, Object> subject = OpportunityDocument.object(body.get("subjectRef"));
        if (!"opportunity".equals(subject.get("kind"))) {
            throw OpportunityDocument.invalid("event subject");
        }
        String id = OpportunityDocument.text(subject, "id");
        long revision = OpportunityDocument.positive(subject, "revision");
        Map<String, Object> payload = OpportunityDocument.object(body.get("payload"));
        OpportunityDocument.requireV1(payload);
        if ("opportunity.revised".equals(type)
                && OpportunityDocument.positive(payload, "previousRevision") >= revision) {
            throw OpportunityDocument.invalid("previousRevision");
        }
        return Optional.of(new OpportunityEvent(eventId, type, id, revision));
    }
}

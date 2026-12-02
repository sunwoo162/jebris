package jebris.extension.opportunity;

import static jebris.extension.opportunity.SyntheticV1.deadline;
import static jebris.extension.opportunity.SyntheticV1.opportunity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.DeadlineKind;
import jebris.service.OpportunityBrief.State;
import jebris.util.Json;

public class OpportunityDocumentTest {
    public static void main(String[] args) throws IOException {
        synthetic();
        events();
        int fixtures = sharedFixtures();
        System.out.println("OpportunityDocumentTest passed"
                + (fixtures < 0 ? " (shared v1 fixtures skipped: contracts not found)" : " (" + fixtures + " shared v1 fixtures)"));
    }

    private static void synthetic() {
        var doc = parse(opportunity("OPP-9", 3, "open", "  합성\n공고  ",
                deadline("DL-school", "school_nomination", "2026-12-14", null, 1),
                deadline("DL-app", "application", "2026-12-20", "2026-12-20T09:00:00Z", 3),
                SyntheticV1.unknownDeadline("DL-unknown")));
        eq("OPP-9", doc.id(), "id");
        eq(3L, doc.revision(), "revision");
        eq("합성 공고", doc.title(), "title whitespace collapsed");
        eq(State.OPEN, doc.opportunity().state(), "state");
        List<Deadline> deadlines = doc.opportunity().deadlines();
        eq(2, deadlines.size(), "unknown deadline carries no date");
        Deadline application = deadlines.stream().filter(d -> d.kind() == DeadlineKind.STUDENT_APPLICATION)
                .findFirst().orElseThrow();
        eq(LocalTime.of(18, 0), application.time(), "UTC instant converted to Seoul minute");
        eq(3L, application.changedAtRevision(), "change revision kept");
        eq(LocalDate.of(2026, 12, 20), doc.opportunity().deadline(), "application deadline");

        for (String state : List.of("closed", "cancelled", "merged")) {
            eq(State.CANCELLED, parse(opportunity("OPP-9", 4, state, "합성")).opportunity().state(), state);
        }
        eq(State.NEEDS_REVIEW, parse(opportunity("OPP-9", 4, "needs_review", "합성")).opportunity().state(),
                "needs_review");
        var tomb = parse(SyntheticV1.tombstone("OPP-9", 5));
        eq(State.CANCELLED, tomb.opportunity().state(), "tombstone state");
        eq(null, tomb.title(), "tombstone has no title");
        eq(200, parse(opportunity("OPP-9", 1, "open", "가".repeat(500))).title().length(), "long title cut");

        Map<String, Object> bad = opportunity("OPP-9", 1, "open", "합성");
        bad.put("schemaVersion", 2);
        rejects(bad, "schemaVersion");
        rejects(opportunity("OPP-9", 0, "open", "합성"), "revision");
        rejects(opportunity("OPP-9", 1, "draft", "합성"), "state");
        rejects(opportunity("OPP-9", 1, "open", " "), "title");
        rejects(opportunity("OPP:9", 1, "open", "합성"), "id outside OpportunityBrief identity");
        rejects(opportunity("OPP-9", 1, "open", "합성",
                deadline("DL-app", "application", "2026-12-20", "2026-12-20T18:00:00", 1)), "no offset");
        rejects(opportunity("OPP-9", 1, "open", "합성",
                deadline("DL-app", "application", "2026-12-20", "2026-12-20T18:00:00Z", 1)), "Seoul date mismatch");
        rejects(opportunity("OPP-9", 1, "open", "합성",
                deadline("DL-app", "application", "2026-02-30", null, 1)), "impossible date");
        rejects(opportunity("OPP-9", 1, "open", "합성",
                deadline("DL-app", "application", "2026-12-20", null, 2)), "change after revision");
        Map<String, Object> zone = deadline("DL-app", "application", "2026-12-20", null, 1);
        zone.put("timezone", "UTC");
        rejects(opportunity("OPP-9", 1, "open", "합성", zone), "timezone");
        Map<String, Object> conflict = SyntheticV1.unknownDeadline("DL-c");
        conflict.put("state", "conflict");
        conflict.put("evidenceRefs", List.of("ev:a"));
        rejects(opportunity("OPP-9", 1, "open", "합성", conflict), "conflict needs two evidence refs");
        Map<String, Object> noEvidence = deadline("DL-app", "application", "2026-12-20", null, 1);
        noEvidence.put("evidenceRefs", List.of());
        rejects(opportunity("OPP-9", 1, "open", "합성", noEvidence), "confirmed needs evidence");
    }

    private static void events() {
        var revised = OpportunityEvent.fromV1(SyntheticV1.parse(
                SyntheticV1.event("EVT-2", "opportunity.revised", "OPP-1", 2, 1))).orElseThrow();
        eq(new OpportunityEvent("EVT-2", "opportunity.revised", "OPP-1", 2), revised, "revised event");
        var other = SyntheticV1.parse(SyntheticV1.event("EVT-3", "opportunity.created", "OPP-1", 1, 0));
        other.put("type", "team.task_changed");
        eq(true, OpportunityEvent.fromV1(other).isEmpty(), "non-opportunity events ignored");
        expectInvalid(() -> OpportunityEvent.fromV1(SyntheticV1.parse(
                SyntheticV1.event("EVT-4", "opportunity.revised", "OPP-1", 2, 2))), "previousRevision");
        var noRevision = SyntheticV1.parse(SyntheticV1.event("EVT-5", "opportunity.created", "OPP-1", 1, 0));
        noRevision.put("subjectRef", Map.of("kind", "opportunity", "id", "OPP-1"));
        expectInvalid(() -> OpportunityEvent.fromV1(noRevision), "revision required");
    }

    /** Same shared fixtures as SharedContractTest, read through the production projection. */
    private static int sharedFixtures() throws IOException {
        Path contracts = contracts();
        if (contracts == null) return -1;
        Path fixtures = contracts.resolve("fixtures");
        var first = OpportunityDocument.fromV1(fixture(fixtures, "valid/opportunity/revision-1"));
        eq("OPP-1", first.id(), "fixture identity");
        eq("합성 장학금 공고", first.title(), "fixture title");
        var moved = OpportunityDocument.fromV1(fixture(fixtures, "valid/opportunity/revision-2-deadline-changed"));
        eq(LocalDate.of(2026, 12, 22), moved.opportunity().deadline(), "revised application date");
        eq(State.CANCELLED, OpportunityDocument.fromV1(fixture(fixtures, "valid/opportunity/tombstone"))
                .opportunity().state(), "fixture tombstone");
        var mixed = OpportunityDocument.fromV1(fixture(fixtures, "valid/opportunity/date-only-and-datetime-deadlines"));
        eq(LocalTime.of(18, 0), mixed.opportunity().deadlines().get(1).time(), "fixture minute deadline");
        eq(null, OpportunityDocument.fromV1(fixture(fixtures, "valid/opportunity/deadline-conflict"))
                .opportunity().deadline(), "fixture conflict has no application date");
        eq(new OpportunityEvent("EVT-2", "opportunity.revised", "OPP-1", 2),
                OpportunityEvent.fromV1(fixture(fixtures, "valid/event/opportunity-revised")).orElseThrow(),
                "fixture event");
        for (String name : List.of("conflict-with-single-evidence", "impossible-calendar-date",
                "datetime-without-offset")) {
            var payload = fixture(fixtures, "invalid/opportunity/" + name);
            expectInvalid(() -> OpportunityDocument.fromV1(payload), name);
        }
        return 9;
    }

    private static Path contracts() {
        String configured = System.getenv("JEBRIS_CONTRACTS_DIR");
        if (configured != null && !configured.isBlank()) return Path.of(configured);
        Path parent = Path.of("").toAbsolutePath().getParent();
        for (int level = 0; level < 2 && parent != null; level++, parent = parent.getParent()) {
            Path checkout = parent.resolve("career-on-codex");
            if (Files.isDirectory(checkout)) return checkout.resolve("contracts/v1");
        }
        return null;
    }

    private static Map<String, Object> fixture(Path fixtures, String name) throws IOException {
        Path file = fixtures.resolve(name + ".json");
        if (!Files.isRegularFile(file)) throw new IOException("Missing required v1 fixture " + file);
        return Json.asMap(Json.parse(Files.readString(file)));
    }

    static OpportunityDocument parse(Map<String, Object> body) {
        return OpportunityDocument.fromV1(SyntheticV1.parse(Json.stringify(body)));
    }

    private static void rejects(Map<String, Object> body, String reason) {
        expectInvalid(() -> parse(body), reason);
    }

    private static void expectInvalid(Runnable action, String reason) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected rejection: " + reason);
    }

    private static void eq(Object expected, Object actual, String reason) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
        }
    }
}

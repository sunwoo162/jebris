package jebris.contract;

import jebris.service.OpportunityBrief;
import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.Interest;
import jebris.service.OpportunityBrief.Kind;
import jebris.service.OpportunityBrief.Opportunity;
import jebris.service.OpportunityBrief.Precision;
import jebris.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

public final class SharedContractTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);
    private static final String CONTRACTS_DIR = "JEBRIS_CONTRACTS_DIR";
    private final Path fixtures;
    private int fixtureCount;

    private SharedContractTest(Path contracts) {
        fixtures = contracts.resolve("fixtures");
    }

    public static void main(String[] args) throws IOException {
        Path contracts = contracts();
        if (contracts == null) {
            System.out.println("SharedContractTest SKIP (standalone checkout; set " + CONTRACTS_DIR
                    + " to career-on-codex/contracts/v1 to run the shared fixtures)");
            return;
        }
        SharedContractTest test = new SharedContractTest(contracts);
        test.opportunityFixtures();
        test.eventFixtures();
        test.proposalFixtures();
        test.manifestFixtures();
        System.out.println("SharedContractTest passed (" + test.fixtureCount + " shared v1 fixtures)");
    }

    private void opportunityFixtures() throws IOException {
        Opportunity first = V1ConsumerProjection.opportunity(fixture("valid/opportunity/revision-1"));
        if (first == null) throw new AssertionError("Expected a projected opportunity from the first v1 revision");
        eq("OPP-1", first.id(), "first revision identity");
        Opportunity moved = V1ConsumerProjection.opportunity(fixture("valid/opportunity/revision-2-deadline-changed"));
        Opportunity tombstone = V1ConsumerProjection.opportunity(fixture("valid/opportunity/tombstone"));
        eq(Kind.NEW_MATCH, OpportunityBrief.change(null, first, TODAY, Interest.MATCH_ONLY, true)
                .orElseThrow().kind(), "first revision notification");
        var change = OpportunityBrief.change(first, moved, TODAY, Interest.SAVED, true).orElseThrow();
        eq(Kind.DEADLINE_CHANGED, change.kind(), "revised deadline notification");
        eq(LocalDate.of(2026, 12, 20), change.previousDeadline(), "previous application date");
        eq(LocalDate.of(2026, 12, 22), change.deadline(), "revised application date");
        eq(List.of(1L, 2L), moved.deadlines().stream().map(Deadline::changedAtRevision).toList(),
                "school and application change revisions");
        eq(Kind.CANCELLED, OpportunityBrief.change(moved, tombstone, TODAY, Interest.SAVED, true)
                .orElseThrow().kind(), "tombstone notification");
        eq(List.of(), OpportunityBrief.reminders(tombstone, TODAY, 10, Interest.SAVED), "tombstone reminders");

        var mixedPayload = fixture("valid/opportunity/date-only-and-datetime-deadlines");
        var mixed = V1ConsumerProjection.opportunity(mixedPayload);
        eq(List.of(Precision.DATE, Precision.DATETIME), mixed.deadlines().stream().map(Deadline::precision).toList(),
                "date and minute precision");
        eq(null, mixed.deadlines().get(0).dateTime(), "date-only deadline time");
        eq(LocalTime.of(18, 0), mixed.deadlines().get(1).time(), "minute deadline time in Seoul");
        var minutes = V1ConsumerProjection.object(V1ConsumerProjection.array(mixedPayload, "deadlines").get(1));
        minutes.put("datetime", "2026-12-20T09:00:00Z");
        eq(mixed, V1ConsumerProjection.opportunity(mixedPayload), "UTC offset produces the same Seoul deadline");
        minutes.put("datetime", "2026-12-20T18:00:00Z");
        expectRejected(() -> V1ConsumerProjection.opportunity(mixedPayload), "Seoul date");

        var conflict = V1ConsumerProjection.opportunity(fixture("valid/opportunity/deadline-conflict"));
        eq(null, conflict.deadline(), "unknown application deadline");
        eq(List.of(Precision.DATE), OpportunityBrief.reminders(conflict, TODAY, 10, Interest.SAVED).stream()
                .flatMap(notice -> notice.deadlines().stream()).map(Deadline::precision).toList(), "confirmed reminders only");

        // The producer schema rejects dDay. Consumers ignore it and derive reminders from the clock.
        var withDday = V1ConsumerProjection.opportunity(fixture("invalid/opportunity/deadline-with-d-day"));
        eq(first, withDday, "producer-only dDay has no effect on projection");
        eq(OpportunityBrief.reminders(first, TODAY, 10, Interest.SAVED),
                OpportunityBrief.reminders(withDday, TODAY, 10, Interest.SAVED), "dDay has no effect on reminders");

        reject("opportunity/unknown-eligibility-with-guessed-value", V1ConsumerProjection::opportunity, "eligibility value");
        reject("opportunity/conflict-with-single-evidence", V1ConsumerProjection::opportunity, "conflict evidence");
        reject("opportunity/impossible-calendar-date", V1ConsumerProjection::opportunity, "deadline date");
        reject("opportunity/datetime-without-offset", V1ConsumerProjection::opportunity, "deadline datetime");

        mixedPayload.put("schemaVersion", 2L);
        expectRejected(() -> V1ConsumerProjection.opportunity(mixedPayload), "schemaVersion");
    }

    private void eventFixtures() throws IOException {
        var event = V1ConsumerProjection.opportunityRevision(fixture("valid/event/opportunity-revised"));
        eq(new V1ConsumerProjection.OpportunityRevision("EVT-2", "OPP-1", 2, 1, "deadline_changed"), event,
                "opportunity revision fields");
        var extra = V1ConsumerProjection.opportunityRevision(fixture("invalid/event/payload-with-personal-profile"));
        eq(event, extra, "unknown event payload fields are excluded from the projection");
    }

    private void proposalFixtures() throws IOException {
        var proposal = V1ConsumerProjection.proposal(fixture("valid/proposal/version-1"));
        eq("PRP-1", proposal.id(), "proposal identity");
        eq(1L, proposal.version(), "proposal version");
        eq("sha256:" + "a".repeat(64), proposal.digest(), "proposal digest");
        eq(List.of("조건을 확인해요.", "마감을 기록해요."), proposal.trialSteps(), "proposal trial steps");
        reject("proposal/single-trial-step", V1ConsumerProjection::proposal, "trialSteps");
    }

    private void manifestFixtures() throws IOException {
        var manifest = V1ConsumerProjection.manifest(fixture("valid/extension-manifest/devlog"));
        eq("devlog", manifest.id(), "manifest identity");
        eq("개발 기록", manifest.displayName(), "manifest display name");
        eq("${CAREERON_API}/ext/devlog", manifest.endpoint(), "manifest endpoint");
        eq(List.of("pr.headSha", "intent"), manifest.cacheKey(), "manifest summary cache key");
        reject("extension-manifest/missing-display-name", V1ConsumerProjection::manifest, "displayName");
        reject("extension-manifest/endpoint-not-https", V1ConsumerProjection::manifest, "endpoint");
        reject("extension-manifest/summary-without-cache-key", V1ConsumerProjection::manifest, "cacheKey");
    }

    private void reject(String name, Consumer<Map<String, Object>> project, String reason) throws IOException {
        var payload = fixture("invalid/" + name);
        expectRejected(() -> project.accept(payload), reason);
    }

    private Map<String, Object> fixture(String name) throws IOException {
        Path file = fixtures.resolve(name + ".json");
        if (!Files.isRegularFile(file)) {
            throw new IOException("Missing required v1 fixture " + file + " (check " + CONTRACTS_DIR + ")");
        }
        var payload = Json.asMap(Json.parse(Files.readString(file)));
        if (payload == null) throw new AssertionError("Expected an object in " + file);
        fixtureCount++;
        return payload;
    }

    private static Path contracts() {
        String configured = System.getenv(CONTRACTS_DIR);
        if (configured != null && !configured.isBlank()) return Path.of(configured);
        // The central checkout is a sibling of either jebris or its .worktrees container.
        Path root = Path.of("").toAbsolutePath();
        Path parent = root.getParent();
        for (int level = 0; level < 2 && parent != null; level++, parent = parent.getParent()) {
            Path checkout = parent.resolve("career-on-codex");
            if (Files.isDirectory(checkout)) return checkout.resolve("contracts/v1");
        }
        return null;
    }

    private static void expectRejected(Runnable action, String reason) {
        try {
            action.run();
        } catch (IllegalArgumentException error) {
            if (error.getMessage().contains(reason)) return;
            throw new AssertionError("Expected rejection for " + reason + ", received " + error.getMessage(), error);
        }
        throw new AssertionError("Expected rejection for " + reason);
    }

    private static void eq(Object expected, Object actual, String reason) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
        }
    }
}

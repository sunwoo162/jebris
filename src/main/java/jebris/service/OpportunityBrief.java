package jebris.service;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/** Deterministic alert decisions over verified opportunity snapshots. */
public final class OpportunityBrief {
    private OpportunityBrief() {}

    public enum State { OPEN, NEEDS_REVIEW, CANCELLED }
    public enum Kind { NEW_MATCH, DEADLINE_CHANGED, NEEDS_REVIEW, CANCELLED, DEADLINE_APPROACHING }

    public record Opportunity(String id, long revision, State state, LocalDate deadline) {
        public Opportunity {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,120}") || revision < 1) {
                throw new IllegalArgumentException("Invalid opportunity identity");
            }
            Objects.requireNonNull(state);
        }
    }

    public record Notice(String key, String opportunityId, Kind kind, LocalDate deadline, LocalDate previousDeadline) {}

    public static Optional<Notice> change(Opportunity prior, Opportunity current, boolean tracked, boolean matches) {
        Objects.requireNonNull(current);
        if (prior != null && !prior.id().equals(current.id())) {
            throw new IllegalArgumentException("Opportunity IDs must match");
        }
        if (prior != null && prior.revision() >= current.revision()) return Optional.empty();

        if (matches && current.state() == State.OPEN && (prior == null || !tracked && prior.state() == State.NEEDS_REVIEW)) {
            return Optional.of(notice(current, Kind.NEW_MATCH, "first"));
        }
        if (!tracked || prior == null) return Optional.empty();

        if (prior.state() != current.state()) {
            if (current.state() == State.CANCELLED) return revisionNotice(current, Kind.CANCELLED);
            if (current.state() == State.NEEDS_REVIEW) return revisionNotice(current, Kind.NEEDS_REVIEW);
        }
        if (current.state() == State.OPEN &&
                (prior.state() != State.OPEN || !Objects.equals(prior.deadline(), current.deadline()))) {
            return Optional.of(notice(current, Kind.DEADLINE_CHANGED, Long.toString(current.revision()), prior.deadline()));
        }
        return Optional.empty();
    }

    public static Optional<Notice> reminder(Opportunity opportunity, LocalDate today, int leadDays, boolean tracked) {
        Objects.requireNonNull(opportunity);
        Objects.requireNonNull(today);
        if (leadDays < 0 || leadDays > 365) throw new IllegalArgumentException("Invalid reminder window");
        LocalDate deadline = opportunity.deadline();
        if (!tracked || opportunity.state() != State.OPEN || deadline == null ||
                deadline.isBefore(today) || deadline.isAfter(today.plusDays(leadDays))) {
            return Optional.empty();
        }
        return Optional.of(notice(opportunity, Kind.DEADLINE_APPROACHING, deadline + ":" + leadDays));
    }

    private static Optional<Notice> revisionNotice(Opportunity opportunity, Kind kind) {
        return Optional.of(notice(opportunity, kind, Long.toString(opportunity.revision())));
    }

    private static Notice notice(Opportunity opportunity, Kind kind, String occurrence) {
        return notice(opportunity, kind, occurrence, null);
    }

    private static Notice notice(Opportunity opportunity, Kind kind, String occurrence, LocalDate previousDeadline) {
        LocalDate deadline = opportunity.state() == State.OPEN ? opportunity.deadline() : null;
        return new Notice(opportunity.id() + ":" + kind + ":" + occurrence, opportunity.id(), kind, deadline, previousDeadline);
    }
}

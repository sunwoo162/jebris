package jebris.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Deterministic alert decisions over verified opportunity snapshots.
 *
 * <p>Decisions use the supplied instant and the Asia/Seoul calendar. A DATETIME deadline
 * is valid through its exact instant; a DATE deadline is valid through its entire Seoul day.
 * Reminder lead days count Seoul calendar days. The LocalDate overloads evaluate at the
 * start of the supplied Seoul day for callers with date-only input.
 *
 * <p>NEEDS_REVIEW -> OPEN: if the deadlines equal the last OPEN revision (or that revision is
 * unknown) the outcome is {@link Kind#RECONFIRMED}, never DEADLINE_CHANGED; a real difference
 * yields DEADLINE_CHANGED with previous (last OPEN) and new deadlines.
 *
 * <p>Keys: NEW_MATCH {@code id:NEW_MATCH:first}; DEADLINE_CHANGED / NEEDS_REVIEW / CANCELLED /
 * RECONFIRMED {@code id:KIND:revision}; DEADLINE_APPROACHING
 * {@code id:DEADLINE_APPROACHING:deadlineId:changedAtRevision:date[Thh:mm]:leadDays}
 * (legacy single-deadline form without revision: {@code id:DEADLINE_APPROACHING:date:leadDays}).
 */
public final class OpportunityBrief {
    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private OpportunityBrief() {}

    public enum State { OPEN, NEEDS_REVIEW, CANCELLED }
    public enum Kind { NEW_MATCH, DEADLINE_CHANGED, NEEDS_REVIEW, CANCELLED, DEADLINE_APPROACHING, RECONFIRMED }
    public enum Precision { DATE, DATETIME }
    public enum DeadlineKind { SCHOOL_NOMINATION, STUDENT_APPLICATION, FINAL_ROUND, OTHER }
    public enum Interest {
        MATCH_ONLY, TRACKED, DISMISSED, SAVED, APPLYING, DISMISSED_WITH_ACTIVE_INTEREST;

        public static Interest fromPreferences(boolean tracked, boolean dismissed, boolean saved, boolean applying) {
            if (dismissed) return saved || applying ? DISMISSED_WITH_ACTIVE_INTEREST : DISMISSED;
            if (applying) return APPLYING;
            if (saved) return SAVED;
            return tracked ? TRACKED : MATCH_ONLY;
        }

        private boolean receivesUpdates() {
            return this == TRACKED || this == SAVED || this == APPLYING || this == DISMISSED_WITH_ACTIVE_INTEREST;
        }

        private boolean allowsRecommendation() {
            return this != DISMISSED && this != DISMISSED_WITH_ACTIVE_INTEREST;
        }
    }

    /** changedAtRevision identifies this occurrence of the date, even after A → B → A. */
    public record Deadline(String id, DeadlineKind kind, LocalDate date, LocalTime time, long changedAtRevision) {
        public Deadline {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,120}")) {
                throw new IllegalArgumentException("Invalid deadline identity");
            }
            Objects.requireNonNull(kind);
            Objects.requireNonNull(date);
            if (changedAtRevision < 0) throw new IllegalArgumentException("Invalid deadline revision");
        }

        public Deadline(String id, DeadlineKind kind, LocalDate date, long changedAtRevision) {
            this(id, kind, date, null, changedAtRevision);
        }

        public Deadline(DeadlineKind kind, LocalDate date, long changedAtRevision) {
            this(kind.name(), kind, date, null, changedAtRevision);
        }

        /** DATE when only the day is known (no time is invented); DATETIME when a KST time is given. */
        public Precision precision() {
            return time == null ? Precision.DATE : Precision.DATETIME;
        }

        public ZoneId timezone() {
            return KST;
        }

        /** The exact KST instant for DATETIME precision; null for DATE precision. */
        public ZonedDateTime dateTime() {
            return time == null ? null : ZonedDateTime.of(date, time, KST);
        }

        private String value() {
            return time == null ? date.toString() : date + "T" + time;
        }
    }

    public record Opportunity(String id, long revision, State state, LocalDate deadline, List<Deadline> deadlines) {
        public Opportunity {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,120}") || revision < 1) {
                throw new IllegalArgumentException("Invalid opportunity identity");
            }
            Objects.requireNonNull(state);
            deadlines = deadlines.stream().sorted(Comparator.comparing(Deadline::kind).thenComparing(Deadline::id)).toList();
            var seen = new HashSet<String>();
            for (Deadline entry : deadlines) {
                if (!seen.add(entry.id()) || entry.changedAtRevision() > revision) {
                    throw new IllegalArgumentException("Invalid deadline in opportunity revision");
                }
            }
            deadline = applicationDeadline(deadlines);
        }

        public Opportunity(String id, long revision, State state, LocalDate deadline) {
            this(id, revision, state, deadline, deadline == null ? List.of()
                    : List.of(new Deadline(DeadlineKind.STUDENT_APPLICATION, deadline, 0)));
        }

        public static Opportunity withDeadlines(String id, long revision, State state, List<Deadline> deadlines) {
            if (deadlines.stream().anyMatch(entry -> entry.changedAtRevision() == 0)) {
                throw new IllegalArgumentException("Versioned deadlines require a change revision");
            }
            return new Opportunity(id, revision, state, null, deadlines);
        }
    }

    public record Notice(String key, String opportunityId, Kind kind, List<Deadline> deadlines,
                         List<Deadline> previousDeadlines) {
        public LocalDate deadline() {
            return deadlines.size() == 1 ? deadlines.get(0).date() : applicationDeadline(deadlines);
        }

        public LocalDate previousDeadline() {
            return applicationDeadline(previousDeadlines);
        }
    }

    public static Optional<Notice> change(Opportunity prior, Opportunity current, LocalDate today,
                                          Interest interest, boolean matches) {
        return change(prior, current, today.atStartOfDay(KST).toInstant(), interest, matches);
    }

    public static Optional<Notice> change(Opportunity prior, Opportunity lastOpen, Opportunity current,
                                          LocalDate today, Interest interest, boolean matches) {
        return change(prior, lastOpen, current, today.atStartOfDay(KST).toInstant(), interest, matches);
    }

    public static Optional<Notice> change(Opportunity prior, Opportunity current, Instant now,
                                          Interest interest, boolean matches) {
        Opportunity lastOpen = prior != null && prior.state() == State.OPEN ? prior : null;
        return change(prior, lastOpen, current, now, interest, matches);
    }

    public static Optional<Notice> change(Opportunity prior, Opportunity lastOpen, Opportunity current,
                                          Instant now, Interest interest, boolean matches) {
        Objects.requireNonNull(current);
        LocalDate today = now.atZone(KST).toLocalDate();
        Objects.requireNonNull(interest);
        if (prior != null && !prior.id().equals(current.id())) {
            throw new IllegalArgumentException("Opportunity IDs must match");
        }
        if (lastOpen != null && (prior == null || lastOpen.state() != State.OPEN
                || !lastOpen.id().equals(current.id()) || lastOpen.revision() > prior.revision())) {
            throw new IllegalArgumentException("Invalid last open opportunity");
        }
        if (prior != null && prior.revision() >= current.revision()) return Optional.empty();
        if (interest == Interest.DISMISSED) return Optional.empty();

        if (matches && interest.allowsRecommendation() && current.state() == State.OPEN
                && (prior == null || (!interest.receivesUpdates() && prior.state() == State.NEEDS_REVIEW))
                && hasActiveRecommendationDeadline(current, today, now)) {
            return Optional.of(notice(current, Kind.NEW_MATCH, "first", current.deadlines(), List.of()));
        }
        if (!interest.receivesUpdates() || prior == null) return Optional.empty();

        if (prior.state() != current.state()) {
            if (current.state() == State.CANCELLED) return revisionNotice(current, Kind.CANCELLED);
            if (current.state() == State.NEEDS_REVIEW) return revisionNotice(current, Kind.NEEDS_REVIEW);
        }
        if (current.state() == State.OPEN && lastOpen != null && !sameDates(lastOpen.deadlines(), current.deadlines())) {
            return Optional.of(notice(current, Kind.DEADLINE_CHANGED, Long.toString(current.revision()),
                    current.deadlines(), lastOpen.deadlines()));
        }
        if (current.state() == State.OPEN && prior.state() == State.NEEDS_REVIEW) {
            return Optional.of(notice(current, Kind.RECONFIRMED, Long.toString(current.revision()),
                    current.deadlines(), List.of()));
        }
        return Optional.empty();
    }

    public static Optional<Notice> reminder(Opportunity opportunity, LocalDate today, int leadDays, boolean tracked) {
        return reminder(opportunity, today.atStartOfDay(KST).toInstant(), leadDays, tracked);
    }

    public static Optional<Notice> reminder(Opportunity opportunity, Instant now, int leadDays, boolean tracked) {
        return reminders(opportunity, now, leadDays, tracked ? Interest.TRACKED : Interest.MATCH_ONLY)
                .stream().findFirst();
    }

    public static List<Notice> reminders(Opportunity opportunity, LocalDate today, int leadDays, Interest interest) {
        return reminders(opportunity, today.atStartOfDay(KST).toInstant(), leadDays, interest);
    }

    public static List<Notice> reminders(Opportunity opportunity, Instant now, int leadDays, Interest interest) {
        Objects.requireNonNull(opportunity);
        LocalDate today = now.atZone(KST).toLocalDate();
        Objects.requireNonNull(interest);
        if (leadDays < 0 || leadDays > 365) throw new IllegalArgumentException("Invalid reminder window");
        if (!interest.receivesUpdates() || opportunity.state() != State.OPEN) return List.of();

        LocalDate limit = today.plusDays(leadDays);
        return opportunity.deadlines().stream()
                .filter(entry -> !entry.date().isAfter(limit) && isActive(entry, today, now))
                .map(entry -> {
                    String occurrence = entry.changedAtRevision() == 0 ? entry.date() + ":" + leadDays
                            : entry.id() + ":" + entry.changedAtRevision() + ":" + entry.value() + ":" + leadDays;
                    return notice(opportunity, Kind.DEADLINE_APPROACHING, occurrence, List.of(entry), List.of());
                })
                .toList();
    }

    private static boolean hasActiveRecommendationDeadline(Opportunity opportunity, LocalDate today, Instant now) {
        boolean hasStudentApplication = opportunity.deadline() != null;
        return opportunity.deadlines().stream()
                .filter(entry -> !hasStudentApplication || entry.kind() == DeadlineKind.STUDENT_APPLICATION)
                .anyMatch(entry -> isActive(entry, today, now));
    }

    private static boolean isActive(Deadline deadline, LocalDate today, Instant now) {
        ZonedDateTime cutoff = deadline.dateTime();
        return cutoff == null ? !deadline.date().isBefore(today) : !now.isAfter(cutoff.toInstant());
    }

    private static boolean sameDates(List<Deadline> previous, List<Deadline> current) {
        if (previous.size() != current.size()) return false;
        for (int i = 0; i < current.size(); i++) {
            Deadline before = previous.get(i);
            Deadline after = current.get(i);
            if (!before.id().equals(after.id()) || before.kind() != after.kind() || !before.date().equals(after.date())
                    || !Objects.equals(before.time(), after.time())) {
                return false;
            }
        }
        return true;
    }

    private static LocalDate applicationDeadline(List<Deadline> deadlines) {
        return deadlines.stream().filter(entry -> entry.kind() == DeadlineKind.STUDENT_APPLICATION)
                .map(Deadline::date).max(Comparator.naturalOrder()).orElse(null);
    }

    private static Optional<Notice> revisionNotice(Opportunity opportunity, Kind kind) {
        return Optional.of(notice(opportunity, kind, Long.toString(opportunity.revision()), List.of(), List.of()));
    }

    private static Notice notice(Opportunity opportunity, Kind kind, String occurrence,
                                 List<Deadline> deadlines, List<Deadline> previousDeadlines) {
        return new Notice(opportunity.id() + ":" + kind + ":" + occurrence, opportunity.id(), kind,
                deadlines, previousDeadlines);
    }
}

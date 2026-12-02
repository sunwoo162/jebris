package jebris.extension.opportunity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Runs {@link OpportunityInbox#sync} in the background, at most once per member per interval (P2-C2).
 *
 * <p>{@link #request} never blocks and never throws, so it is safe right after login and when the inbox
 * opens. A member whose sync is running or started within the interval is skipped, whatever the last
 * result was, so a failing backend is not retried more often than the interval. Only an executor
 * rejection (nothing ran) lets the next request try again at once. The per-member table is bounded.
 */
public final class InboxSyncScheduler {
    public static final Duration DEFAULT_INTERVAL = Duration.ofMinutes(10);
    public static final int DEFAULT_MAX_MEMBERS = 10_000;
    private static final System.Logger LOG = System.getLogger(InboxSyncScheduler.class.getName());

    /** NEVER: no attempt yet. AVAILABLE/UNAVAILABLE: the backend answered or not. FAILED: local error. */
    public enum Status { NEVER, RUNNING, AVAILABLE, UNAVAILABLE, FAILED }

    /** What the inbox screen needs to explain freshness. Times are null until they happen. */
    public record State(Status status, Instant lastStartedAt, Instant lastFinishedAt) {
        static final State NEVER = new State(Status.NEVER, null, null);
    }

    @FunctionalInterface
    public interface Syncer {
        OpportunityInbox.SyncResult sync(long memberId, Instant now) throws Exception;
    }

    private final Syncer syncer;
    private final Executor executor;
    private final Clock clock;
    private final Duration interval;
    private final int maxMembers;
    private final Map<Long, State> states = new HashMap<>();

    public InboxSyncScheduler(Syncer syncer, Executor executor, Clock clock, Duration interval, int maxMembers) {
        this.syncer = Objects.requireNonNull(syncer);
        this.executor = Objects.requireNonNull(executor);
        this.clock = Objects.requireNonNull(clock);
        if (interval.isNegative() || interval.isZero() || maxMembers < 1) {
            throw new IllegalArgumentException("Invalid sync limits");
        }
        this.interval = interval;
        this.maxMembers = maxMembers;
    }

    /** true when a sync was handed to the executor; false when skipped (throttled, running, full, invalid). */
    public boolean request(long memberId) {
        if (memberId <= 0) {
            return false;
        }
        Instant now = clock.instant();
        State previous;
        synchronized (this) {
            previous = states.getOrDefault(memberId, State.NEVER);
            if (previous.status() == Status.RUNNING || (previous.lastStartedAt() != null
                    && now.isBefore(previous.lastStartedAt().plus(interval)))) {
                return false;
            }
            if (!states.containsKey(memberId) && !makeRoom(now)) {
                LOG.log(System.Logger.Level.WARNING, "알림함 동기화 대기 회원이 너무 많아 이번 요청을 건너뜁니다.");
                return false;
            }
            states.put(memberId, new State(Status.RUNNING, now, previous.lastFinishedAt()));
        }
        try {
            executor.execute(() -> run(memberId, now));
            return true;
        } catch (RejectedExecutionException e) {
            synchronized (this) {
                states.put(memberId, previous);
            }
            LOG.log(System.Logger.Level.WARNING, "알림함 동기화 작업을 예약하지 못했어요.");
            return false;
        }
    }

    public synchronized State state(long memberId) {
        return states.getOrDefault(memberId, State.NEVER);
    }

    synchronized int trackedMembers() {
        return states.size();
    }

    private void run(long memberId, Instant startedAt) {
        Status status;
        try {
            OpportunityInbox.SyncResult result = syncer.sync(memberId, startedAt);
            status = result != null && result.available() ? Status.AVAILABLE : Status.UNAVAILABLE;
        } catch (Exception | LinkageError e) {
            // Never log the member id or backend body; the type is enough to find the failing layer.
            LOG.log(System.Logger.Level.WARNING, "알림함 동기화 실패: {0}", e.getClass().getSimpleName());
            status = Status.FAILED;
        }
        Instant finishedAt = clock.instant();
        synchronized (this) {
            states.put(memberId, new State(status, startedAt, finishedAt));
        }
    }

    /** Drops idle entries whose interval has passed; true when there is room for one more member. */
    private boolean makeRoom(Instant now) {
        if (states.size() < maxMembers) {
            return true;
        }
        states.values().removeIf(state -> state.status() != Status.RUNNING
                && (state.lastStartedAt() == null || !now.isBefore(state.lastStartedAt().plus(interval))));
        return states.size() < maxMembers;
    }
}

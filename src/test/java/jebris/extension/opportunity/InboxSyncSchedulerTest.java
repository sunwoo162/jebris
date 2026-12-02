package jebris.extension.opportunity;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import jebris.extension.opportunity.InboxSyncScheduler.Status;

public class InboxSyncSchedulerTest {
    private static final Duration TEN_MIN = Duration.ofMinutes(10);

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-02T00:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    /** Holds tasks until the test runs them, like a busy pool. */
    private static final class ManualExecutor implements Executor {
        final List<Runnable> tasks = new ArrayList<>();
        boolean reject;

        @Override
        public void execute(Runnable task) {
            if (reject) throw new RejectedExecutionException("full");
            tasks.add(task);
        }

        void runAll() {
            List<Runnable> copy = new ArrayList<>(tasks);
            tasks.clear();
            copy.forEach(Runnable::run);
        }
    }

    public static void main(String[] args) {
        throttlesPerMemberAndSkipsRunning();
        resultStatesAndFailures();
        rejectionAllowsRetry();
        boundedMemberTable();
        System.out.println("InboxSyncSchedulerTest passed");
    }

    private static void throttlesPerMemberAndSkipsRunning() {
        MutableClock clock = new MutableClock();
        ManualExecutor executor = new ManualExecutor();
        List<Long> synced = new ArrayList<>();
        List<Instant> times = new ArrayList<>();
        var scheduler = new InboxSyncScheduler((member, now) -> {
            synced.add(member);
            times.add(now);
            return new OpportunityInbox.SyncResult(true, 0, 0, 0);
        }, executor, clock, TEN_MIN, 100);

        check(scheduler.state(1).status() == Status.NEVER, "unknown member is NEVER");
        check(!scheduler.request(0) && !scheduler.request(-3), "invalid member ids are ignored");
        check(scheduler.request(1), "first request schedules");
        check(scheduler.state(1).status() == Status.RUNNING, "RUNNING until the task finishes");
        check(!scheduler.request(1), "a running member is not scheduled twice");
        check(executor.tasks.size() == 1, "request never runs the sync on the caller thread");
        clock.advance(TEN_MIN.plusMinutes(1));
        check(!scheduler.request(1), "still running after the interval: no second sync");
        executor.runAll();
        check(synced.equals(List.of(1L)), "sync ran once for the session member");
        check(times.get(0).equals(Instant.parse("2026-12-02T00:00:00Z")), "sync uses the request time");
        check(scheduler.state(1).status() == Status.AVAILABLE, "AVAILABLE after a good sync");

        check(scheduler.request(2), "other members are independent");
        executor.runAll();
        clock.advance(Duration.ofMinutes(5));
        check(!scheduler.request(2), "within 10 minutes: throttled (login then inbox open)");
        clock.advance(Duration.ofMinutes(5));
        check(scheduler.request(2), "after 10 minutes: allowed again");
        executor.runAll();
        check(synced.equals(List.of(1L, 2L, 2L)), "three syncs in total");
    }

    private static void resultStatesAndFailures() {
        MutableClock clock = new MutableClock();
        ManualExecutor executor = new ManualExecutor();
        var scheduler = new InboxSyncScheduler((member, now) -> {
            if (member == 1) return new OpportunityInbox.SyncResult(false, 0, 0, 2);
            if (member == 2) throw new SQLException("db down");
            if (member == 3) throw new IllegalStateException("bug");
            return null;
        }, executor, clock, TEN_MIN, 100);
        for (long m = 1; m <= 4; m++) {
            check(scheduler.request(m), "scheduled " + m);
        }
        executor.runAll(); // must not throw even though the syncer does
        check(scheduler.state(1).status() == Status.UNAVAILABLE, "backend unavailable is reported, not thrown");
        check(scheduler.state(2).status() == Status.FAILED, "SQLException becomes FAILED");
        check(scheduler.state(3).status() == Status.FAILED, "runtime error becomes FAILED");
        check(scheduler.state(4).status() == Status.UNAVAILABLE, "null result is treated as unavailable");
        check(scheduler.state(1).lastFinishedAt() != null, "finish time recorded");
        clock.advance(Duration.ofMinutes(9));
        check(!scheduler.request(1) && !scheduler.request(2), "a failing backend is not hammered");
    }

    private static void rejectionAllowsRetry() {
        MutableClock clock = new MutableClock();
        ManualExecutor executor = new ManualExecutor();
        var scheduler = new InboxSyncScheduler((member, now) -> new OpportunityInbox.SyncResult(true, 0, 0, 0),
                executor, clock, TEN_MIN, 100);
        executor.reject = true;
        check(!scheduler.request(7), "rejected work reports false and does not throw");
        check(scheduler.state(7).status() == Status.NEVER, "rejection restores the previous state");
        executor.reject = false;
        check(scheduler.request(7), "nothing ran, so the next request may try at once");
    }

    private static void boundedMemberTable() {
        MutableClock clock = new MutableClock();
        ManualExecutor executor = new ManualExecutor();
        var scheduler = new InboxSyncScheduler((member, now) -> new OpportunityInbox.SyncResult(true, 0, 0, 0),
                executor, clock, TEN_MIN, 2);
        check(scheduler.request(1) && scheduler.request(2), "two members fit");
        check(!scheduler.request(3), "a full table of running members refuses new members");
        executor.runAll();
        check(!scheduler.request(3), "finished but recent entries are kept for throttling");
        clock.advance(TEN_MIN);
        check(scheduler.request(3), "expired entries are evicted to make room");
        check(scheduler.trackedMembers() <= 2, "table stays bounded");
        try {
            new InboxSyncScheduler((m, n) -> null, executor, clock, Duration.ZERO, 1);
            throw new AssertionError("zero interval must be rejected");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

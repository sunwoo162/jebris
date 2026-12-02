package jebris.web;

import java.time.Duration;

public final class LoginAttemptLimiterTest {
    public static void main(String[] args) {
        locksIdAfterFiveFailuresAndUnlocksAfterWindow();
        unknownAndKnownIdsBehaveTheSame();
        successClearsOnlyThatId();
        ipLimitAcrossManyIds();
        mapSizeIsBounded();
        System.out.println("LoginAttemptLimiterTest passed");
    }

    private static void locksIdAfterFiveFailuresAndUnlocksAfterWindow() {
        TestClock clock = new TestClock();
        LoginAttemptLimiter l = new LoginAttemptLimiter(clock);
        for (int i = 0; i < 4; i++) {
            l.recordFailure("student1", "10.0.0." + i);
            check(!l.isBlocked("student1", "10.0.0.99"), "not blocked before 5th failure");
        }
        l.recordFailure("student1", "10.0.0.4");
        check(l.isBlocked("student1", "10.0.0.99"), "blocked after 5 failures, from any IP");
        check(l.isBlocked("STUDENT1", "10.0.0.99"), "id key ignores case");
        check(!l.isBlocked("student2", "10.0.0.99"), "other ids not blocked");

        clock.advance(Duration.ofMinutes(14));
        check(l.isBlocked("student1", "10.0.0.99"), "still blocked inside 15 min window");
        clock.advance(Duration.ofMinutes(1));
        check(!l.isBlocked("student1", "10.0.0.99"), "unblocked when window ends");
        l.recordFailure("student1", "10.0.0.98");
        check(!l.isBlocked("student1", "10.0.0.99"), "new window starts from one failure");
    }

    private static void unknownAndKnownIdsBehaveTheSame() {
        // 제한기는 DB를 모른다: 존재하지 않는 아이디도 같은 규칙으로 잠긴다.
        LoginAttemptLimiter l = new LoginAttemptLimiter(new TestClock());
        for (int i = 0; i < 5; i++) {
            l.recordFailure("no_such_user", "10.1.0." + i);
        }
        check(l.isBlocked("no_such_user", "10.1.0.200"), "unknown id is blocked like a real one");
    }

    private static void successClearsOnlyThatId() {
        LoginAttemptLimiter l = new LoginAttemptLimiter(new TestClock());
        for (int i = 0; i < 4; i++) {
            l.recordFailure("alice", "10.2.0.1");
            l.recordFailure("bob", "10.2.0.2");
        }
        l.recordSuccess("ALICE");
        l.recordFailure("alice", "10.2.0.1");
        check(!l.isBlocked("alice", "10.2.0.3"), "success reset alice's counter");
        l.recordFailure("bob", "10.2.0.2");
        check(l.isBlocked("bob", "10.2.0.3"), "bob's counter untouched");
    }

    private static void ipLimitAcrossManyIds() {
        LoginAttemptLimiter l = new LoginAttemptLimiter(new TestClock());
        for (int i = 0; i < LoginAttemptLimiter.DEFAULT_MAX_PER_IP; i++) {
            check(!l.isBlocked("user" + i, "192.168.0.7"), "ip not blocked before limit");
            l.recordFailure("user" + i, "192.168.0.7");
        }
        check(l.isBlocked("fresh_user", "192.168.0.7"), "password spraying from one IP is blocked");
        check(!l.isBlocked("fresh_user", "192.168.0.8"), "other IP unaffected");
    }

    private static void mapSizeIsBounded() {
        TestClock clock = new TestClock();
        LoginAttemptLimiter l = new LoginAttemptLimiter(clock, 5, 1_000_000, Duration.ofMinutes(15), 100);
        for (int i = 0; i < 10_000; i++) {
            l.recordFailure("spray" + i, "10.9." + (i / 250) + "." + (i % 250));
            check(l.size() <= 100, "size bounded at " + l.size());
        }
        // 가장 최근 항목은 남아 있다
        for (int i = 0; i < 4; i++) {
            l.recordFailure("spray9999", "10.250.0.1");
        }
        check(l.isBlocked("spray9999", "10.250.0.2"), "recent entry kept after eviction");
        clock.advance(Duration.ofMinutes(16));
        l.recordFailure("after", "10.250.0.3");
        check(l.size() == 2, "expired entries purged when full, size=" + l.size());
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}

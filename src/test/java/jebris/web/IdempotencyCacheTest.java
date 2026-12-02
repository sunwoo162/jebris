package jebris.web;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class IdempotencyCacheTest {
    private static final String KEY = "0f8fad5b-d9cb-469f-a165-70867728950e";

    public static void main(String[] args) throws Exception {
        keyFormat();
        retryReturnsStoredReplyWithoutRerun();
        scopesAreSeparate();
        differentRequestWithSameKeyIsRejected();
        failuresAreNotStored();
        exceptionsAreNotStored();
        entriesExpire();
        concurrentDuplicatesRunOnce();
        waiterTimesOut();
        sizeIsBounded();
        System.out.println("IdempotencyCacheTest passed");
    }

    private static void keyFormat() {
        check(IdempotencyCache.isValidKey(KEY), "uuid accepted");
        check(IdempotencyCache.isValidKey("abcdEFGH_1"), "short token accepted");
        check(!IdempotencyCache.isValidKey(null), "null rejected");
        check(!IdempotencyCache.isValidKey("short"), "too short rejected");
        check(!IdempotencyCache.isValidKey("x".repeat(65)), "too long rejected");
        check(!IdempotencyCache.isValidKey("abc def ghi"), "space rejected");
        check(!IdempotencyCache.isValidKey("abcdefgh\n"), "newline rejected");
    }

    private static void retryReturnsStoredReplyWithoutRerun() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        AtomicInteger runs = new AtomicInteger();
        String first = c.execute("1", KEY, "fp", () -> "reply-" + runs.incrementAndGet(), r -> true);
        String retry = c.execute("1", KEY, "fp", () -> "reply-" + runs.incrementAndGet(), r -> true);
        check(runs.get() == 1, "action ran once, ran " + runs.get());
        check(first.equals("reply-1") && retry.equals("reply-1"), "retry gets stored reply");
        String other = c.execute("1", KEY.replace('0', '1'), "fp", () -> "reply-" + runs.incrementAndGet(), r -> true);
        check(other.equals("reply-2"), "new key runs again");
    }

    private static void scopesAreSeparate() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        c.execute("member-1", KEY, "fp", () -> "secret of member 1", r -> true);
        String r = c.execute("member-2", KEY, "fp", () -> "member 2 reply", r2 -> true);
        check(r.equals("member 2 reply"), "same key from another member does not leak reply");
    }

    private static void differentRequestWithSameKeyIsRejected() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        c.execute("1", KEY, "true:내일 일정", () -> "a", r -> true);
        try {
            c.execute("1", KEY, "true:모레 일정", () -> "b", r -> true);
            throw new AssertionError("expected KeyReusedException");
        } catch (IdempotencyCache.KeyReusedException expected) {
            // ok
        }
    }

    private static void failuresAreNotStored() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        AtomicInteger runs = new AtomicInteger();
        c.execute("1", KEY, "fp", () -> "fail-" + runs.incrementAndGet(), r -> !r.startsWith("fail"));
        check(c.size() == 0, "failed reply not kept");
        c.execute("1", KEY, "fp", () -> "fail-" + runs.incrementAndGet(), r -> !r.startsWith("fail"));
        check(runs.get() == 2, "retry after failure runs again");
    }

    private static void exceptionsAreNotStored() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        try {
            c.execute("1", KEY, "fp", () -> {
                throw new IllegalStateException("db down");
            }, r -> true);
            throw new AssertionError("expected exception");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().equals("db down"), "original exception propagates");
        }
        check(c.size() == 0, "exception not kept");
        check(c.execute("1", KEY, "fp", () -> "ok", r -> true).equals("ok"), "retry after exception runs");
    }

    private static void entriesExpire() {
        TestClock clock = new TestClock();
        IdempotencyCache<String> c = new IdempotencyCache<>(clock);
        AtomicInteger runs = new AtomicInteger();
        c.execute("1", KEY, "fp", () -> "r" + runs.incrementAndGet(), r -> true);
        clock.advance(IdempotencyCache.DEFAULT_TTL.minusSeconds(1));
        c.execute("1", KEY, "fp", () -> "r" + runs.incrementAndGet(), r -> true);
        check(runs.get() == 1, "still cached just before ttl");
        clock.advance(Duration.ofSeconds(1));
        c.execute("1", KEY, "fp", () -> "r" + runs.incrementAndGet(), r -> true);
        check(runs.get() == 2, "runs again after ttl");
    }

    private static void concurrentDuplicatesRunOnce() throws Exception {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock());
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            results.add(pool.submit(() -> c.execute("1", KEY, "fp", () -> {
                runs.incrementAndGet();
                started.countDown();
                await(release);
                return "only-once";
            }, r -> true)));
            check(started.await(5, TimeUnit.SECONDS), "first request started");
            for (int i = 1; i < threads; i++) {
                results.add(pool.submit(() -> c.execute("1", KEY, "fp", () -> {
                    runs.incrementAndGet();
                    return "duplicate";
                }, r -> true)));
            }
            Thread.sleep(100); // 두 번째 이후 요청이 기다리는 상태에 들어가게 한다
            release.countDown();
            for (Future<String> f : results) {
                check(f.get(5, TimeUnit.SECONDS).equals("only-once"), "all callers get the first result");
            }
            check(runs.get() == 1, "action ran once under concurrency, ran " + runs.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private static void waiterTimesOut() throws Exception {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock(), Duration.ofMinutes(10), 16, 4,
                Duration.ofMillis(50));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread owner = new Thread(() -> c.execute("1", KEY, "fp", () -> {
            started.countDown();
            await(release);
            return "late";
        }, r -> true));
        owner.start();
        check(started.await(5, TimeUnit.SECONDS), "owner started");
        try {
            c.execute("1", KEY, "fp", () -> "dup", r -> true);
            throw new AssertionError("expected StillRunningException");
        } catch (IdempotencyCache.StillRunningException expected) {
            // ok
        } finally {
            release.countDown();
            owner.join(5000);
        }
        check(c.execute("1", KEY, "fp", () -> "dup", r -> true).equals("late"), "stored after owner finished");
    }

    private static void sizeIsBounded() {
        IdempotencyCache<String> c = new IdempotencyCache<>(new TestClock(), Duration.ofMinutes(10), 20, 3,
                Duration.ofSeconds(1));
        for (int m = 0; m < 50; m++) {
            for (int i = 0; i < 10; i++) {
                c.execute("m" + m, "key-" + m + "-" + i, "fp", () -> "r", r -> true);
                check(c.size() <= 20, "global bound, size=" + c.size());
            }
        }
        // 한 회원은 최근 3개만 남는다
        AtomicInteger runs = new AtomicInteger();
        c.execute("m49", "key-49-9", "fp", () -> "x" + runs.incrementAndGet(), r -> true);
        c.execute("m49", "key-49-7", "fp", () -> "x" + runs.incrementAndGet(), r -> true);
        check(runs.get() == 0, "latest per-member entries kept");
        c.execute("m49", "key-49-0", "fp", () -> "x" + runs.incrementAndGet(), r -> true);
        check(runs.get() == 1, "old per-member entry evicted");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}

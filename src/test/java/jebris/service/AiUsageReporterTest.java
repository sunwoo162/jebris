package jebris.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static jebris.service.AiUsageMeterTest.kst;
import static jebris.service.AiUsageMeterTest.messages;

/**
 * P4-C: reporter retry bound, rejection, and isolation from chat/speech. Senders are in-memory fakes
 * (no network, no token).
 */
public class AiUsageReporterTest {

    public static void main(String[] args) throws Exception {
        retriesAreBoundedThenDropped();
        rejectedBatchIsDroppedAtOnce();
        enqueueDoesNotWaitForASlowSend();
        failingReporterNeverBreaksChatOrSpeech();
        check(!AiUsageReporter.shared().enabled(), "production reporter stays off without configuration");
        AiUsageReporter.shutdown();
        AiUsageReporter.shutdown();
        System.out.println("AiUsageReporterTest passed");
    }

    private static AiUsageMeter meter() {
        return new AiUsageMeter(new AiUsageMeterTest.MovableClock(kst("2026-12-02T09:00")));
    }

    private static void retriesAreBoundedThenDropped() {
        List<String> keys = new ArrayList<>();
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            keys.add(key);
            throw new IOException("synthetic HTTP 503");
        });
        AiUsageMeter meter = meter();
        for (int i = 0; i < 120; i++) reporter.enqueue(meter.recordChat("flash-next", 1, 1, null, false));
        for (int i = 0; i < AiUsageReporter.MAX_ATTEMPTS - 1; i++) {
            expect(0, reporter.drainQuietly(), "nothing sent");
            expect(120, reporter.size(), "batch kept for retry " + (i + 1));
        }
        expect(0, reporter.drainQuietly(), "last attempt");
        expect(20, reporter.size(), "first batch dropped after the retry bound");
        expect(100, reporter.dropped(), "dropped batch counted");
        check(keys.stream().distinct().count() == 1, "all attempts used one Idempotency-Key");
        expect(AiUsageReporter.MAX_ATTEMPTS, keys.size(), "exactly MAX_ATTEMPTS sends");
        reporter.drainQuietly();
        check(!keys.get(keys.size() - 1).equals(keys.get(0)), "next batch has a new key");
    }

    private static void rejectedBatchIsDroppedAtOnce() {
        int[] calls = {0};
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            calls[0]++;
            throw new AiUsageReporter.RejectedException("AI usage report rejected: HTTP 403");
        });
        AiUsageMeter meter = meter();
        reporter.enqueue(meter.recordChat("flash-next", 1, 1, null, false));
        reporter.enqueue(meter.recordSpeech("supertonic", 10));
        expect(0, reporter.drainQuietly(), "nothing accepted");
        expect(0, reporter.size(), "rejected batch not retried");
        expect(2, reporter.dropped(), "counted as dropped");
        expect(1, calls[0], "sent once");
    }

    private static void enqueueDoesNotWaitForASlowSend() throws Exception {
        CountDownLatch inSend = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            inSend.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        AiUsageMeter meter = meter();
        reporter.enqueue(meter.recordChat("flash-next", 1, 1, null, false));
        Thread background = new Thread(reporter::drainQuietly);
        background.start();
        check(inSend.await(5, TimeUnit.SECONDS), "send started");
        Thread chat = new Thread(() -> reporter.enqueue(meter.recordChat("flash-next", 1, 1, null, false)));
        chat.start();
        chat.join(2000);
        check(!chat.isAlive(), "enqueue finished while the send is blocked");
        expect(0, reporter.flush(), "a second flush does not wait for the running send");
        expect(2, reporter.size(), "in-flight batch plus the new record");
        release.countDown();
        background.join(5000);
        check(!background.isAlive(), "background send finished");
        expect(0, reporter.size(), "both sent (second batch in the same drain)");
    }

    private static void failingReporterNeverBreaksChatOrSpeech() throws Exception {
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            throw new IllegalStateException("synthetic sender bug");
        });
        AiUsageMeterTest.FakeHub hub = new AiUsageMeterTest.FakeHub();
        JebService jeb = new JebService(hub, meter(), reporter);
        expect("안녕하세요", jeb.chat(messages("합성 질문"), 100), "chat answers");
        check(jeb.speak("합성 문장", "F1").length == 3, "speech returns audio");
        expect(0, reporter.drainQuietly(), "drain swallows sender failures");
        expect("안녕하세요", jeb.chat(messages("합성 질문"), 100), "chat still answers after a failed report");
        expect(3, reporter.size(), "records kept for the next attempt");
    }

    private static void expect(Object expected, Object actual, String description) {
        if (!expected.equals(actual)) {
            throw new AssertionError(description + ": expected " + expected + " but was " + actual);
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}

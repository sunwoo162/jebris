package jebris.service;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import jebris.extension.AiUsageHttpSender;
import jebris.util.AppConfig;
import jebris.util.Json;

/**
 * 구인윤 백엔드로 보낼 AI 사용량 보고를 모아 둔다 (P4-C).
 *
 * <p>보관은 메모리에 최대 {@link #MAX_BUFFER}건이고, 넘치면 오래된 것부터 버리고 {@link #dropped()}에 센다.
 * 보내기는 기본으로 꺼져 있다: {@link #flush()}는 켜져 있고 보내는 함수가 있을 때만 보낸다. 한 번에
 * {@link #MAX_BATCH}건을 {@code POST /v1/ai-usage} 본문으로 만들고, 실패하면 같은 Idempotency-Key로 다시
 * 보낸다 (백엔드가 중복으로 세지 않는다). 같은 묶음은 최대 {@link #MAX_ATTEMPTS}번까지 보내고, 그래도 실패하거나
 * 백엔드가 거절하면({@link RejectedException}) 버리고 센다.
 *
 * <p>대화·음성 경로는 {@link #enqueue}만 부른다: 잠금 안에서 메모리에 넣기만 하고 네트워크를 기다리지 않는다.
 * 전송은 기록 잠금 밖에서 하므로 느린 백엔드가 대화를 막지 않는다. 운영에서는 JEBRIS_AI_USAGE_REPORT_ENABLED=true,
 * CAREERON_API, JEBRIS_EXTENSION_TOKEN_AI_USAGE가 모두 있을 때만 백그라운드 스레드가
 * {@link #FLUSH_INTERVAL}마다 보낸다. 로그에는 건수·HTTP 상태·예외 종류만 남기고 토큰·본문은 남기지 않는다.
 */
public final class AiUsageReporter {
    public static final int MAX_BUFFER = 1000;
    public static final int MAX_BATCH = 100;
    public static final int MAX_ATTEMPTS = 5;
    /** 한 번 비울 때 보내는 최대 묶음 수 (버퍼 전체 = 1000 / 100) */
    static final int MAX_BATCHES_PER_DRAIN = MAX_BUFFER / MAX_BATCH;
    static final Duration FLUSH_INTERVAL = Duration.ofSeconds(60);
    private static final System.Logger LOG = System.getLogger(AiUsageReporter.class.getName());

    /** 보내는 함수. 실패하면 IOException(다시 보냄) 또는 {@link RejectedException}(버림)을 던진다. */
    @FunctionalInterface
    public interface Sender {
        void send(String jsonBody, String idempotencyKey) throws IOException;
    }

    /** 백엔드가 이 묶음을 받지 않는다 (예: 400, 401, 403). 다시 보내도 소용이 없으므로 버린다. */
    public static final class RejectedException extends IOException {
        private static final long serialVersionUID = 1L;

        public RejectedException(String message) {
            super(message);
        }
    }

    private static final class Pending {
        final String key;
        final List<AiUsageRecord> records;
        int attempts;

        Pending(String key, List<AiUsageRecord> records) {
            this.key = key;
            this.records = records;
        }
    }

    private static AiUsageReporter shared;
    private static ScheduledExecutorService flusher;

    private final boolean enabled;
    private final Sender sender;
    private final Deque<AiUsageRecord> buffer = new ArrayDeque<>();
    /** 한 번에 하나의 전송만. 기록 잠금(this)과 분리해 전송 중에도 enqueue가 기다리지 않는다. */
    private final ReentrantLock sending = new ReentrantLock();
    private Pending pending;
    private int dropped;

    public AiUsageReporter(boolean enabled, Sender sender) {
        this.enabled = enabled;
        this.sender = sender;
    }

    /**
     * 운영용 공용 보고기. 설정(환경 변수 우선, 없으면 config.properties의 같은 이름)이 모두 있을 때만 켜지고, 그때만
     * 백그라운드 전송 스레드를 만든다. 그 밖에는 꺼진 채 보고만 모은다.
     */
    public static synchronized AiUsageReporter shared() {
        if (shared == null) {
            AiUsageReporter.Sender sender = null;
            try {
                sender = AiUsageHttpSender.fromEnvironment(name -> AppConfig.get(name, null));
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "AI 사용량 보고 설정을 읽지 못해 보내기를 끕니다: {0}",
                        e.getClass().getSimpleName());
            }
            shared = new AiUsageReporter(sender != null, sender);
            if (shared.enabled()) {
                startFlusher(shared);
            }
        }
        return shared;
    }

    private static void startFlusher(AiUsageReporter reporter) {
        ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "jebris-ai-usage-report");
            thread.setDaemon(true);
            return thread;
        });
        pool.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        long seconds = FLUSH_INTERVAL.toSeconds();
        pool.scheduleWithFixedDelay(reporter::drainQuietly, seconds, seconds, TimeUnit.SECONDS);
        flusher = pool;
    }

    /** 웹 앱이 멈출 때 전송 스레드를 정리한다. 남은 보고는 메모리에만 있으므로 버려진다. 여러 번 불러도 된다. */
    public static void shutdown() {
        ScheduledExecutorService current;
        synchronized (AiUsageReporter.class) {
            current = flusher;
            flusher = null;
        }
        if (current != null) {
            current.shutdownNow();
        }
    }

    public synchronized void enqueue(AiUsageRecord record) {
        if (record == null) return;
        buffer.addLast(record);
        while (buffer.size() > MAX_BUFFER) {
            buffer.removeFirst();
            dropped++;
        }
    }

    /**
     * 한 묶음을 보내고 보낸 건수를 돌려준다. 꺼져 있으면 0이고 보내는 함수를 부르지 않는다. 다른 스레드가 보내는 중이면
     * 기다리지 않고 0이다. 실패하면 예외를 던지고 다음에 같은 묶음(같은 키)을 다시 보낸다. 거절되었거나
     * {@link #MAX_ATTEMPTS}번 실패한 묶음은 버리고 {@link #dropped()}에 센다.
     */
    public int flush() throws IOException {
        if (!enabled || sender == null) return 0;
        if (!sending.tryLock()) return 0;
        try {
            Pending batch;
            synchronized (this) {
                if (pending == null) {
                    if (buffer.isEmpty()) return 0;
                    List<AiUsageRecord> records = new ArrayList<>();
                    while (!buffer.isEmpty() && records.size() < MAX_BATCH) records.add(buffer.removeFirst());
                    pending = new Pending("jebris-usage-" + UUID.randomUUID(), List.copyOf(records));
                }
                batch = pending;
            }
            try {
                sender.send(body(batch.records), batch.key);
            } catch (RejectedException e) {
                discard(batch);
                throw e;
            } catch (IOException | RuntimeException e) {
                batch.attempts++;
                if (batch.attempts >= MAX_ATTEMPTS) discard(batch);
                if (e instanceof IOException io) throw io;
                throw new IOException("AI usage sender failed: " + e.getClass().getSimpleName());
            }
            synchronized (this) {
                pending = null;
            }
            return batch.records.size();
        } finally {
            sending.unlock();
        }
    }

    private synchronized void discard(Pending batch) {
        if (pending == batch) {
            pending = null;
            dropped += batch.records.size();
        }
    }

    /**
     * 백그라운드용: 버퍼가 빌 때까지(최대 {@link #MAX_BATCHES_PER_DRAIN}묶음) 보내고 첫 실패에서 멈춘다. 예외를 던지지 않고
     * 비밀 없는 한 줄(상태·건수)만 남긴다. 보낸 건수를 돌려준다.
     */
    public int drainQuietly() {
        int sent = 0;
        try {
            for (int i = 0; i < MAX_BATCHES_PER_DRAIN; i++) {
                int n = flush();
                if (n == 0) break;
                sent += n;
            }
        } catch (RejectedException e) {
            LOG.log(System.Logger.Level.WARNING, "AI 사용량 보고가 거절되어 한 묶음을 버렸어요 ({0}). 대기 {1}건, 버림 누계 {2}건",
                    e.getMessage(), size(), dropped());
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "AI 사용량 보고 실패 ({0}). 대기 {1}건, 버림 누계 {2}건",
                    e instanceof IOException ? e.getMessage() : e.getClass().getSimpleName(), size(), dropped());
        }
        return sent;
    }

    /** {@code {schemaVersion:1, records:[...]}} */
    public static String body(List<AiUsageRecord> records) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", 1);
        List<Object> items = new ArrayList<>();
        for (AiUsageRecord r : records) items.add(r.toReport());
        body.put("records", items);
        return Json.stringify(body);
    }

    /** 아직 보내지 않은 건수 (재시도 대기 포함) */
    public synchronized int size() {
        return buffer.size() + (pending == null ? 0 : pending.records.size());
    }

    public synchronized int dropped() {
        return dropped;
    }

    public boolean enabled() {
        return enabled;
    }
}

package jebris.web;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 로그인 실패 횟수를 아이디별·IP별로 세어 일정 횟수를 넘으면 잠시 막는다 (P2-G).
 * <ul>
 * <li>규칙 기반, 메모리 안에서만 동작한다. 서버를 다시 켜면 초기화된다.</li>
 * <li>창(window)은 첫 실패부터 고정 길이다. 창 안에서 한도에 닿으면 창이 끝날 때까지 막는다.</li>
 * <li>아이디 키는 입력 문자열 그대로(소문자화) 세므로, 없는 아이디도 똑같이 막힌다. 아이디 존재 여부를 드러내지 않는다.</li>
 * <li>로그인에 성공하면 그 아이디의 기록만 지운다. IP 기록은 창이 끝날 때까지 남는다.</li>
 * <li>항목 수는 {@code maxEntries}로 묶는다. 가득 차면 만료된 항목을 먼저 지우고, 그래도 차 있으면 가장 오래 갱신되지 않은 항목을 지운다.</li>
 * </ul>
 */
public final class LoginAttemptLimiter {

    public static final int DEFAULT_MAX_PER_ID = 5;
    /** 학교 같은 공유 NAT에서 여러 학생이 같은 IP를 쓰므로 아이디보다 넉넉하게 둔다. */
    public static final int DEFAULT_MAX_PER_IP = 20;
    public static final Duration DEFAULT_WINDOW = Duration.ofMinutes(15);
    public static final int DEFAULT_MAX_ENTRIES = 10_000;

    private static final class Entry {
        int failures;
        long windowStart;
    }

    private final Clock clock;
    private final int maxPerId;
    private final int maxPerIp;
    private final long windowMillis;
    private final int maxEntries;
    /** 삽입 순서 = 마지막 갱신 순서 (갱신할 때 지우고 다시 넣는다) */
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

    public LoginAttemptLimiter(Clock clock) {
        this(clock, DEFAULT_MAX_PER_ID, DEFAULT_MAX_PER_IP, DEFAULT_WINDOW, DEFAULT_MAX_ENTRIES);
    }

    public LoginAttemptLimiter(Clock clock, int maxPerId, int maxPerIp, Duration window, int maxEntries) {
        if (clock == null || window == null || maxPerId < 1 || maxPerIp < 1 || maxEntries < 2
                || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("invalid limiter settings");
        }
        this.clock = clock;
        this.maxPerId = maxPerId;
        this.maxPerIp = maxPerIp;
        this.windowMillis = window.toMillis();
        this.maxEntries = maxEntries;
    }

    /** 아이디 또는 IP 중 하나라도 한도에 닿았으면 true. 이때는 비밀번호를 확인하지 않는다. */
    public synchronized boolean isBlocked(String loginId, String clientIp) {
        long now = clock.millis();
        return reached(idKey(loginId), maxPerId, now) || reached(ipKey(clientIp), maxPerIp, now);
    }

    /** 로그인 실패 한 번을 아이디와 IP 양쪽에 기록한다. */
    public synchronized void recordFailure(String loginId, String clientIp) {
        long now = clock.millis();
        bump(idKey(loginId), maxPerId, now);
        bump(ipKey(clientIp), maxPerIp, now);
    }

    /** 로그인 성공: 그 아이디의 실패 기록을 지운다. */
    public synchronized void recordSuccess(String loginId) {
        String key = idKey(loginId);
        if (key != null) {
            entries.remove(key);
        }
    }

    /** 테스트용: 현재 저장된 항목 수 */
    synchronized int size() {
        return entries.size();
    }

    private boolean reached(String key, int max, long now) {
        if (key == null) {
            return false;
        }
        Entry e = entries.get(key);
        if (e == null) {
            return false;
        }
        if (expired(e, now)) {
            entries.remove(key);
            return false;
        }
        return e.failures >= max;
    }

    private void bump(String key, int max, long now) {
        if (key == null) {
            return;
        }
        Entry e = entries.remove(key);
        if (e == null || expired(e, now)) {
            makeRoom(now);
            e = new Entry();
            e.windowStart = now;
            e.failures = 0;
        }
        if (e.failures < max) {
            e.failures++;
        }
        entries.put(key, e);
    }

    private void makeRoom(long now) {
        if (entries.size() < maxEntries) {
            return;
        }
        for (Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator(); it.hasNext();) {
            if (expired(it.next().getValue(), now)) {
                it.remove();
            }
        }
        while (entries.size() >= maxEntries) {
            Iterator<String> it = entries.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    private boolean expired(Entry e, long now) {
        return now - e.windowStart >= windowMillis;
    }

    private static String idKey(String loginId) {
        if (loginId == null || loginId.isBlank()) {
            return null;
        }
        return "id:" + loginId.trim().toLowerCase(Locale.ROOT);
    }

    private static String ipKey(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return null;
        }
        return "ip:" + clientIp.trim();
    }
}

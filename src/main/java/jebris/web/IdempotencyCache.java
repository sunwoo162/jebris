package jebris.web;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 재시도한 요청이 같은 작업을 두 번 하지 않게 하는 메모리 캐시 (P2-G, /api/chat).
 * <ul>
 * <li>키는 (scope, key)다. scope는 회원 번호라서 다른 회원의 답을 돌려주지 않는다.</li>
 * <li>같은 키가 처리 중이면 두 번째 요청은 새로 실행하지 않고 첫 요청의 결과를 기다린다.</li>
 * <li>끝난 결과는 {@code ttl} 동안 보관한다. {@code storeResult}가 false인 결과(실패 응답 등)와 예외는 보관하지 않아 재시도가 다시 실행된다.</li>
 * <li>같은 키로 다른 내용(fingerprint)을 보내면 {@link KeyReusedException}.</li>
 * <li>전체 항목 수와 scope별 항목 수를 묶는다. 넘치면 만료 항목, 끝난 항목 중 오래된 것, 그다음 가장 오래된 항목 순으로 지운다.</li>
 * </ul>
 */
public final class IdempotencyCache<V> {

    /** 허용하는 키 형식: UUID 등 영문·숫자·-·_ 8~64자 */
    private static final Pattern KEY_FORMAT = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(10);
    public static final int DEFAULT_MAX_ENTRIES = 256;
    public static final int DEFAULT_MAX_PER_SCOPE = 16;
    public static final Duration DEFAULT_WAIT = Duration.ofSeconds(90);

    /** 같은 키로 다른 요청 내용을 보냈다. */
    public static final class KeyReusedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        KeyReusedException() {
            super("idempotency key reused with different request");
        }
    }

    /** 같은 키의 첫 요청이 아직 끝나지 않았다 (기다리는 시간 초과). */
    public static final class StillRunningException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        StillRunningException() {
            super("request with this idempotency key is still running");
        }
    }

    private static final class Entry<V> {
        final String scope;
        final String fingerprint;
        final CompletableFuture<V> future = new CompletableFuture<>();
        /** 끝나서 보관 중이면 끝난 시각(ms), 처리 중이면 -1 */
        long completedAt = -1;

        Entry(String scope, String fingerprint) {
            this.scope = scope;
            this.fingerprint = fingerprint;
        }
    }

    private final Clock clock;
    private final long ttlMillis;
    private final int maxEntries;
    private final int maxPerScope;
    private final long waitMillis;
    private final LinkedHashMap<String, Entry<V>> entries = new LinkedHashMap<>();
    private final Map<String, Integer> perScope = new HashMap<>();

    public IdempotencyCache(Clock clock) {
        this(clock, DEFAULT_TTL, DEFAULT_MAX_ENTRIES, DEFAULT_MAX_PER_SCOPE, DEFAULT_WAIT);
    }

    public IdempotencyCache(Clock clock, Duration ttl, int maxEntries, int maxPerScope, Duration wait) {
        if (clock == null || ttl == null || wait == null || ttl.isNegative() || ttl.isZero() || wait.isNegative()
                || maxEntries < 1 || maxPerScope < 1) {
            throw new IllegalArgumentException("invalid cache settings");
        }
        this.clock = clock;
        this.ttlMillis = ttl.toMillis();
        this.maxEntries = maxEntries;
        this.maxPerScope = maxPerScope;
        this.waitMillis = wait.toMillis();
    }

    /** 클라이언트가 보낸 키가 허용 형식인지 */
    public static boolean isValidKey(String key) {
        return key != null && KEY_FORMAT.matcher(key).matches();
    }

    /**
     * 키가 처음이면 {@code action}을 실행하고, 이미 있으면 저장된(또는 처리 중인) 결과를 돌려준다.
     *
     * @throws KeyReusedException    같은 키로 다른 fingerprint를 보냈을 때
     * @throws StillRunningException 처리 중인 같은 키를 기다리다 시간이 다 됐을 때
     */
    public V execute(String scope, String key, String fingerprint, Supplier<V> action,
            Predicate<? super V> storeResult) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(storeResult, "storeResult");
        String mapKey = scope + '\u0000' + key;
        Entry<V> entry;
        boolean owner = false;
        synchronized (this) {
            long now = clock.millis();
            entry = entries.get(mapKey);
            if (entry != null && expired(entry, now)) {
                remove(mapKey, entry);
                entry = null;
            }
            if (entry == null) {
                makeRoom(scope, now);
                entry = new Entry<>(scope, fingerprint);
                entries.put(mapKey, entry);
                perScope.merge(scope, 1, Integer::sum);
                owner = true;
            } else if (!entry.fingerprint.equals(fingerprint)) {
                throw new KeyReusedException();
            }
        }
        return owner ? run(mapKey, entry, action, storeResult) : await(entry);
    }

    private V run(String mapKey, Entry<V> entry, Supplier<V> action, Predicate<? super V> storeResult) {
        V value;
        try {
            value = action.get();
        } catch (RuntimeException | Error e) {
            synchronized (this) {
                remove(mapKey, entry);
            }
            entry.future.completeExceptionally(e);
            throw e;
        }
        boolean keep;
        try {
            keep = storeResult.test(value);
        } catch (RuntimeException e) {
            keep = false;
        }
        synchronized (this) {
            if (keep && entries.get(mapKey) == entry) {
                entry.completedAt = clock.millis();
            } else {
                remove(mapKey, entry);
            }
        }
        entry.future.complete(value);
        return value;
    }

    private V await(Entry<V> entry) {
        try {
            return entry.future.get(waitMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new StillRunningException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StillRunningException();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new IllegalStateException(cause);
        }
    }

    /** 테스트용: 현재 항목 수 */
    synchronized int size() {
        return entries.size();
    }

    private boolean expired(Entry<V> e, long now) {
        return e.completedAt >= 0 && now - e.completedAt >= ttlMillis;
    }

    private void remove(String mapKey, Entry<V> entry) {
        if (entries.get(mapKey) == entry) {
            entries.remove(mapKey);
            perScope.computeIfPresent(entry.scope, (k, n) -> n <= 1 ? null : n - 1);
        }
    }

    private void makeRoom(String scope, long now) {
        if (entries.size() < maxEntries && perScope.getOrDefault(scope, 0) < maxPerScope) {
            return;
        }
        for (Iterator<Map.Entry<String, Entry<V>>> it = entries.entrySet().iterator(); it.hasNext();) {
            Map.Entry<String, Entry<V>> e = it.next();
            if (expired(e.getValue(), now)) {
                it.remove();
                perScope.computeIfPresent(e.getValue().scope, (k, n) -> n <= 1 ? null : n - 1);
            }
        }
        while (perScope.getOrDefault(scope, 0) >= maxPerScope) {
            evictOldest(scope);
        }
        while (entries.size() >= maxEntries) {
            evictOldest(null);
        }
    }

    /** scope가 null이면 전체에서, 아니면 그 scope 안에서 끝난 항목 중 가장 오래된 것(없으면 가장 오래된 것)을 지운다. */
    private void evictOldest(String scope) {
        String victim = null;
        String fallback = null;
        for (Map.Entry<String, Entry<V>> e : entries.entrySet()) {
            Entry<V> v = e.getValue();
            if (scope != null && !scope.equals(v.scope)) {
                continue;
            }
            if (fallback == null) {
                fallback = e.getKey();
            }
            if (v.completedAt >= 0) {
                victim = e.getKey();
                break;
            }
        }
        String key = victim != null ? victim : fallback;
        if (key == null) {
            throw new IllegalStateException("nothing to evict");
        }
        remove(key, entries.get(key));
    }
}

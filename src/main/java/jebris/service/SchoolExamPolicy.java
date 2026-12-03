package jebris.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import jebris.dao.SchoolCalendarDAO;

/** 시험일에는 일상 추천 브리핑만 미룬다. 중요·긴급 알림은 기존 규칙을 쓴다. */
public final class SchoolExamPolicy {
    private record Cached(LocalDate day, long expires, CompletableFuture<Boolean> result) {}
    private static final Map<Long, Cached> CACHE = new LinkedHashMap<>();
    private static final ThreadPoolExecutor FETCHES = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), job -> {
                Thread thread = new Thread(job, "jebris-school-calendar");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private SchoolExamPolicy() {}

    public static synchronized void invalidate(long memberId) { CACHE.remove(memberId); }

    public static synchronized boolean pause(long memberId, LocalDate day) {
        String key = System.getenv("NEIS_API_KEY");
        if (key == null || key.isBlank()) return false;
        Cached old = CACHE.get(memberId);
        if (old != null && old.day().equals(day) && old.expires() > System.currentTimeMillis()) {
            return old.result().getNow(true);
        }
        try {
            CompletableFuture<Boolean> pending = CompletableFuture.supplyAsync(() -> {
                try {
                    SchoolCalendar.School school = new SchoolCalendarDAO().find(memberId);
                    return school != null && new SchoolCalendar(key, NeisTransport::fetch)
                            .month(school, YearMonth.from(day)).pauseRoutineOn(day);
                } catch (Exception e) {
                    return false;
                }
            }, FETCHES);
            if (CACHE.size() >= 256) CACHE.remove(CACHE.keySet().iterator().next());
            CACHE.put(memberId, new Cached(day, System.currentTimeMillis() + 300_000, pending));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            return false;
        }
        return true;
    }
}

package jebris.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Objects;

import jebris.dto.InterestSettings;
import jebris.dto.Notification;

/**
 * 알림 중요도·조용한 시간·브리핑 시각 규칙 (AI 없음, 서울 시각). 저장소를 쓰지 않는 순수 함수다.
 *
 * <h2>중요도</h2>
 * <ul>
 *   <li>{@link Priority#CRITICAL} — 그날 행동이 필요하다: CANCELLED, 마감이 앞당겨진 DEADLINE_CHANGED
 *       (앞뒤 마감을 비교할 수 없으면 앞당겨진 것으로 본다), 마감이 오늘인 DEADLINE_APPROACHING,
 *       알 수 없는 kind.</li>
 *   <li>{@link Priority#IMPORTANT} — 따로 바로 알린다 (REQ-NOTI-010): 마감이 미뤄졌거나 같은
 *       DEADLINE_CHANGED, NEEDS_REVIEW.</li>
 *   <li>{@link Priority#ROUTINE} — 아침 브리핑에 묶는다: NEW_MATCH, RECONFIRMED, 마감이 내일 이후인
 *       DEADLINE_APPROACHING.</li>
 *   <li>{@link Priority#EXPIRED} — 보낼 의미가 없다: 마감이 이미 지난 DEADLINE_APPROACHING. 알림함에만 둔다.</li>
 * </ul>
 *
 * <h2>조용한 시간</h2>
 * 시작 시각 포함, 끝 시각 제외 [start, end). start &gt; end면 자정을 넘는다 (22:00~07:00).
 * 그 안에서는 IMPORTANT·CRITICAL을 붙잡아 두었다가 끝 시각에 따로 보낸다 (REQ-NOTI-012).
 * 회원이 urgentInQuiet를 켠 경우에만 CRITICAL을 바로 보내며, 이때도 음성으로 읽지 않는다.
 *
 * <h2>브리핑 시각</h2>
 * 명목 시각 = 그날 briefingMinute. 명목 시각이 조용한 시간 안이면 그 조용한 시간이 끝나는 시각으로 미룬다.
 * 브리핑은 실제 전달일(서울 날짜)마다 한 번이다. 서울은 일광 절약 시간이 없어(2026년 이후 전환 없음)
 * 하루는 항상 24시간이고 날짜마다 브리핑 시각이 정확히 하나다.
 */
public final class BriefingPolicy {
    public static final ZoneId KST = OpportunityBrief.KST;

    private BriefingPolicy() {}

    public enum Priority { EXPIRED, ROUTINE, IMPORTANT, CRITICAL }

    /** 조용한 시간 [start, end). start == end는 만들 수 없다. */
    public record QuietHours(LocalTime start, LocalTime end) {
        public QuietHours {
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            if (start.equals(end)) throw new IllegalArgumentException("Quiet hours need different start and end");
        }

        /** 꺼져 있으면 null */
        public static QuietHours of(InterestSettings settings) {
            return settings.isQuietOn() ? new QuietHours(settings.quietStart(), settings.quietEnd()) : null;
        }

        public boolean crossesMidnight() {
            return start.isAfter(end);
        }

        public boolean contains(LocalTime time) {
            return crossesMidnight()
                    ? !time.isBefore(start) || time.isBefore(end)
                    : !time.isBefore(start) && time.isBefore(end);
        }

        public boolean contains(Instant instant) {
            return contains(instant.atZone(KST).toLocalTime());
        }

        /** at이 조용한 시간 안일 때 그 구간이 끝나는 시각. 밖이면 at 그대로 */
        public ZonedDateTime releaseAt(ZonedDateTime at) {
            ZonedDateTime local = at.withZoneSameInstant(KST);
            if (!contains(local.toLocalTime())) return local;
            LocalDate day = local.toLocalTime().isBefore(end) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
            return ZonedDateTime.of(day, end, KST);
        }
    }

    /** now 시점의 중요도. Notification.kind와 서울 기준 deadlineAt("yyyy-MM-dd" 또는 "yyyy-MM-ddTHH:mm")만 본다. */
    public static Priority priority(Notification notification, Instant now) {
        Objects.requireNonNull(notification);
        Objects.requireNonNull(now);
        String kind = notification.getKind() == null ? "" : notification.getKind();
        switch (kind) {
            case "NEW_MATCH", "RECONFIRMED":
                return Priority.ROUTINE;
            case "NEEDS_REVIEW":
                return Priority.IMPORTANT;
            case "CANCELLED":
                return Priority.CRITICAL;
            case "DEADLINE_CHANGED": {
                LocalDateTime before = cutoff(notification.getPreviousDeadlineAt());
                LocalDateTime after = cutoff(notification.getDeadlineAt());
                if (before == null || after == null || after.isBefore(before)) return Priority.CRITICAL;
                return Priority.IMPORTANT;
            }
            case "DEADLINE_APPROACHING": {
                LocalDateTime deadline = cutoff(notification.getDeadlineAt());
                if (deadline == null) return Priority.CRITICAL;
                LocalDateTime local = LocalDateTime.ofInstant(now, KST);
                if (local.isAfter(deadline)) return Priority.EXPIRED;
                return deadline.toLocalDate().equals(local.toLocalDate()) ? Priority.CRITICAL : Priority.ROUTINE;
            }
            default:
                return Priority.CRITICAL;
        }
    }

    /**
     * 마감의 마지막 순간(서울). 날짜만 있으면 그날 23:59:59.999999999까지 유효하다 (OpportunityBrief와 같다).
     * 읽을 수 없으면 null.
     */
    static LocalDateTime cutoff(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return value.length() == 10 ? LocalDate.parse(value).atTime(LocalTime.MAX) : LocalDateTime.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** day(서울)에 실제로 전달할 브리핑 시각. 브리핑이 꺼져 있으면 null */
    public static ZonedDateTime briefingAt(InterestSettings settings, LocalDate day) {
        if (!settings.isBriefingOn()) return null;
        QuietHours quiet = QuietHours.of(settings);
        ZonedDateTime found = null;
        for (LocalDate nominal : new LocalDate[] {day.minusDays(1), day}) {
            ZonedDateTime at = ZonedDateTime.of(nominal, settings.briefingTime(), KST);
            ZonedDateTime effective = quiet == null ? at : quiet.releaseAt(at);
            if (effective.toLocalDate().equals(day) && (found == null || effective.isBefore(found))) {
                found = effective;
            }
        }
        return found;
    }

    /** now 이후(초과) 첫 브리핑 시각. 오늘 브리핑을 이미 보냈으면 todayDone=true. 꺼져 있으면 null */
    public static ZonedDateTime nextBriefingAt(InterestSettings settings, Instant now, boolean todayDone) {
        LocalDate today = now.atZone(KST).toLocalDate();
        for (int i = 0; i <= 2; i++) {
            if (i == 0 && todayDone) continue;
            ZonedDateTime at = briefingAt(settings, today.plusDays(i));
            if (at != null && (i > 0 || at.toInstant().isAfter(now))) return at;
        }
        return null;
    }

    /** now에 조용한 시간인지 */
    public static boolean inQuietHours(InterestSettings settings, Instant now) {
        QuietHours quiet = QuietHours.of(settings);
        return quiet != null && quiet.contains(now);
    }

    /** 조용한 시간이 끝나는 시각. 지금 조용한 시간이 아니면 null */
    public static Instant quietEndsAt(InterestSettings settings, Instant now) {
        QuietHours quiet = QuietHours.of(settings);
        if (quiet == null || !quiet.contains(now)) return null;
        return quiet.releaseAt(now.atZone(KST)).toInstant();
    }
}

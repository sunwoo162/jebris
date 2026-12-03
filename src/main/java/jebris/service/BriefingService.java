package jebris.service;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import jebris.dao.InterestDAO;
import jebris.dao.InterestDAO.DeliveryMode;
import jebris.dao.NotificationDAO;
import jebris.dto.InterestSettings;
import jebris.dto.InterestState;
import jebris.dto.Notification;
import jebris.service.BriefingPolicy.Priority;
import jebris.service.OpportunityBrief.Interest;

/**
 * 알림함(NOTIFICATION)에 쌓인 알림을 언제·어떻게 내보낼지 정한다. 규칙은 {@link BriefingPolicy}.
 *
 * <p>알림함 행 자체는 OpportunityInbox가 항상 만든다 (REQ-NOTI-011). 이 서비스는 그중 읽지 않은 알림의
 * 전달 방식만 한 번 정한다: 중요한 알림은 바로 따로(IMMEDIATE), 나머지는 하루 한 번 아침 브리핑에
 * 묶어서(BRIEFING), 보낼 의미가 없으면 알림함에만(INBOX). 조용한 시간에는 정하지 않고 붙잡아 둔다.
 *
 * <p>{@link #dispatch}는 주기 작업(P2-C2)이 회원마다 부른다. 같은 알림·같은 날 브리핑은 DB 기본 키로
 * 한 번만 정해지므로 여러 번, 동시에 불러도 중복이 없다. 실제 푸시·음성 재생은 호출자 몫이다.
 */
public final class BriefingService {
    /** 한 번에 살펴보는 읽지 않은 알림 수 */
    public static final int SCAN_LIMIT = 200;

    private final NotificationDAO notifications;
    private final InterestDAO interests;
    private final Clock clock;
    private final java.util.function.BiPredicate<Long, LocalDate> examPolicy;

    public BriefingService(NotificationDAO notifications, InterestDAO interests, Clock clock) {
        this(notifications, interests, clock, SchoolExamPolicy::pause);
    }

    BriefingService(NotificationDAO notifications, InterestDAO interests, Clock clock,
            java.util.function.BiPredicate<Long, LocalDate> examPolicy) {
        this.notifications = Objects.requireNonNull(notifications);
        this.interests = Objects.requireNonNull(interests);
        this.clock = Objects.requireNonNull(clock);
        this.examPolicy = Objects.requireNonNull(examPolicy);
    }

    /** 바로 보낼 알림 하나. voice는 회원이 음성을 켰고 조용한 시간이 아닐 때만 true */
    public record Delivery(Notification notification, Priority priority, boolean voice) {}

    /** 전달일(서울) 브리핑. summary는 해요체 한 문장. 항목이 없어도 하루 한 번 만든다. */
    public record Briefing(LocalDate date, List<Notification> items, Map<String, Integer> counts,
                           String summary, boolean voice) {}

    /**
     * 한 번 실행한 결과. held는 조용한 시간이라 붙잡아 둔 중요한 알림 수,
     * nextCheckAt은 다음에 불러야 할 시각(붙잡은 알림 해제나 다음 브리핑). 할 일이 없으면 null.
     */
    public record Dispatch(List<Delivery> immediate, Briefing briefing, int held, int inboxOnly,
                           Instant nextCheckAt) {}

    /** 화면 표시용 현재 상태 */
    public record Status(boolean quietNow, Instant quietEndsAt, Instant nextBriefingAt, boolean todayBriefed) {}

    public Dispatch dispatch(long memberId) throws SQLException {
        InterestService.requireMember(memberId);
        Instant now = clock.instant();
        LocalDate today = now.atZone(BriefingPolicy.KST).toLocalDate();
        InterestSettings settings = settings(memberId);
        boolean quiet = BriefingPolicy.inQuietHours(settings, now);
        boolean exams = examPolicy.test(memberId, today);

        List<Notification> pending = pending(memberId);
        Map<String, Interest> interestCache = new HashMap<>();
        List<Delivery> immediate = new ArrayList<>();
        List<Notification> routine = new ArrayList<>();
        int held = 0;
        int examHeld = 0;
        int inboxOnly = 0;
        for (Notification n : pending) {
            Priority priority = BriefingPolicy.priority(n, now);
            if (priority == Priority.EXPIRED || dismissed(memberId, n.getOpportunityId(), interestCache)) {
                if (interests.claimDelivery(memberId, n.getNotificationId(), DeliveryMode.INBOX, null)) inboxOnly++;
                continue;
            }
            switch (priority) {
                case ROUTINE -> {
                    if (exams && settings.isBriefingOn()) {
                        held++;
                        examHeld++;
                    } else if (settings.isBriefingOn()) {
                        routine.add(n);
                    } else if (interests.claimDelivery(memberId, n.getNotificationId(), DeliveryMode.INBOX, null)) {
                        inboxOnly++; // REQ-JEB-016: 브리핑을 끄면 묶음 알림 0회, 알림함에만 둔다
                    }
                }
                case IMPORTANT, CRITICAL -> {
                    boolean breakThrough = priority == Priority.CRITICAL && settings.isUrgentInQuiet();
                    if (quiet && !breakThrough) {
                        held++;
                    } else if (interests.claimDelivery(memberId, n.getNotificationId(), DeliveryMode.IMMEDIATE, null)) {
                        immediate.add(new Delivery(n, priority, settings.isVoiceOn() && !quiet));
                    }
                }
                default -> throw new IllegalStateException("unreachable");
            }
        }

        Briefing briefing = null;
        boolean todayDone = interests.briefingExists(memberId, today);
        ZonedDateTime briefingAt = BriefingPolicy.briefingAt(settings, today);
        if (!todayDone && !quiet && !exams && briefingAt != null && !now.isBefore(briefingAt.toInstant())
                && interests.insertBriefingIfAbsent(memberId, today, routine.size())) {
            List<Notification> items = new ArrayList<>();
            for (Notification n : routine) {
                if (interests.claimDelivery(memberId, n.getNotificationId(), DeliveryMode.BRIEFING, today)) {
                    items.add(n);
                }
            }
            briefing = briefing(today, items, settings.isVoiceOn());
            todayDone = true;
        }

        Instant next = null;
        if (held > 0) {
            if (held > examHeld) next = BriefingPolicy.quietEndsAt(settings, now);
            Instant examCheck = now.plusSeconds(60);
            if (examHeld > 0 && (next == null || examCheck.isBefore(next))) next = examCheck;
        }
        ZonedDateTime nextBriefing = BriefingPolicy.nextBriefingAt(settings, now, todayDone || exams);
        if (nextBriefing != null && (next == null || nextBriefing.toInstant().isBefore(next))) {
            next = nextBriefing.toInstant();
        }
        return new Dispatch(List.copyOf(immediate), briefing, held, inboxOnly, next);
    }

    /** 오늘(서울) 이미 만든 브리핑. 아직 없으면 null. 홈 화면 "오늘 브리핑" 카드용 */
    public Briefing todayBriefing(long memberId) throws SQLException {
        InterestService.requireMember(memberId);
        LocalDate today = clock.instant().atZone(BriefingPolicy.KST).toLocalDate();
        if (!interests.briefingExists(memberId, today)) return null;
        Set<Long> ids = new HashSet<>(interests.findBriefingNotificationIds(memberId, today));
        List<Notification> items = ids.isEmpty() ? List.of()
                : notifications.findByMember(memberId, false, SCAN_LIMIT).stream()
                        .filter(n -> n.getMemberId() == memberId && ids.contains(n.getNotificationId()))
                        .sorted(Comparator.comparingLong(Notification::getNotificationId))
                        .toList();
        return briefing(today, items, settings(memberId).isVoiceOn());
    }

    public Status status(long memberId) throws SQLException {
        InterestService.requireMember(memberId);
        Instant now = clock.instant();
        InterestSettings settings = settings(memberId);
        LocalDate day = now.atZone(BriefingPolicy.KST).toLocalDate();
        boolean todayDone = interests.briefingExists(memberId, day);
        ZonedDateTime next = BriefingPolicy.nextBriefingAt(settings, now, todayDone || examPolicy.test(memberId, day));
        return new Status(BriefingPolicy.inQuietHours(settings, now), BriefingPolicy.quietEndsAt(settings, now),
                next == null ? null : next.toInstant(), todayDone);
    }

    /** 화면 한 번에 필요한 것 (F-17). immediate는 이번 호출에서 바로 알림으로 정해진 것 */
    public record Today(Briefing briefing, Status status, InterestSettings settings, List<Delivery> immediate,
                        Instant nextCheckAt) {}

    /**
     * 화면을 열거나 /api/briefing을 부를 때 쓴다 (F-17). 먼저 {@link #dispatch}로 때가 된 브리핑·알림을
     * 정하고(DB 기본 키로 한 번만 정해지므로 여러 번 불러도 같다), 오늘 브리핑과 상태를 읽는다.
     * 글은 규칙 문장뿐이고 AI를 부르지 않는다.
     */
    public Today today(long memberId) throws SQLException {
        Dispatch dispatch = dispatch(memberId);
        return new Today(todayBriefing(memberId), status(memberId), settings(memberId), dispatch.immediate(), dispatch.nextCheckAt());
    }

    /** 저장된 설정, 없으면 기본값 */
    public InterestSettings settingsOf(long memberId) throws SQLException {
        InterestService.requireMember(memberId);
        return settings(memberId);
    }

    /** 지금 시각 (테스트는 시계를 주입한다) */
    public Instant now() {
        return clock.instant();
    }

    // ---------- 내부 ----------

    private InterestSettings settings(long memberId) throws SQLException {
        InterestSettings stored = interests.findSettings(memberId);
        return stored == null || stored.getMemberId() != memberId ? InterestSettings.defaults(memberId) : stored;
    }

    /** 이 회원의 읽지 않은 알림 중 전달 방식이 아직 정해지지 않은 것, 오래된 순 */
    private List<Notification> pending(long memberId) throws SQLException {
        List<Notification> unread = notifications.findByMember(memberId, true, SCAN_LIMIT).stream()
                .filter(n -> n.getMemberId() == memberId && n.getNotificationId() > 0)
                .sorted(Comparator.comparingLong(Notification::getNotificationId))
                .toList();
        if (unread.isEmpty()) return unread;
        Set<Long> delivered = interests.findDeliveredIds(memberId, unread.get(0).getNotificationId());
        return unread.stream().filter(n -> !delivered.contains(n.getNotificationId())).toList();
    }

    /** 관심 없음만 누른 기회(저장·지원 중 아님)는 이미 만들어진 알림도 내보내지 않는다 (D12) */
    private boolean dismissed(long memberId, String opportunityId, Map<String, Interest> cache) throws SQLException {
        if (opportunityId == null) return false;
        Interest interest = cache.get(opportunityId);
        if (interest == null) {
            InterestState state = interests.findInterest(memberId, opportunityId);
            interest = state == null || state.getMemberId() != memberId ? Interest.MATCH_ONLY : state.toInterest();
            cache.put(opportunityId, interest);
        }
        return interest == Interest.DISMISSED;
    }

    static Briefing briefing(LocalDate date, List<Notification> items, boolean voice) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Notification n : items) {
            counts.merge(n.getKind(), 1, Integer::sum);
        }
        return new Briefing(date, List.copyOf(items), Collections.unmodifiableMap(counts), summary(counts), voice);
    }

    /** 규칙 문장: "오늘 브리핑이에요. 새 추천 2건, 다가오는 마감 1건이 있어요." */
    static String summary(Map<String, Integer> counts) {
        if (counts.isEmpty()) return "오늘은 새 소식이 없어요.";
        Map<Label, Integer> byLabel = new EnumMap<>(Label.class);
        counts.forEach((kind, count) -> byLabel.merge(Label.of(kind), count, Integer::sum));
        List<String> parts = new ArrayList<>();
        byLabel.forEach((label, count) -> parts.add(label.text + " " + count + "건"));
        return "오늘 브리핑이에요. " + String.join(", ", parts) + "이 있어요.";
    }

    private enum Label {
        NEW_MATCH("새 추천"), DEADLINE_APPROACHING("다가오는 마감"), RECONFIRMED("다시 확인된 공고"), OTHER("기타 알림");

        final String text;

        Label(String text) {
            this.text = text;
        }

        static Label of(String kind) {
            for (Label label : values()) {
                if (label != OTHER && label.name().equals(kind)) return label;
            }
            return OTHER;
        }
    }
}

package jebris.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jebris.dto.InterestSettings;
import jebris.dto.Notification;
import jebris.extension.opportunity.InboxView;
import jebris.service.BriefingService.Briefing;
import jebris.service.BriefingService.Delivery;
import jebris.service.BriefingService.Status;

/**
 * 브리핑 화면·{@code /api/briefing} JSON 모양 (F-17). 서블릿 없이 테스트한다.
 *
 * <p>글은 가공하지 않고 돌려준다. JSP는 {@code H.e}로, 스크립트는 {@code textContent}로 넣는다.
 * 회원 id·이름 같은 개인 정보는 넣지 않는다. 시각은 서울 기준 "M월 d일 HH:mm" 문자열이다.
 */
public final class BriefingView {
    /** 화면에 보이는 바로 알림(중요) 최대 수 */
    public static final int MAX_IMMEDIATE = 20;

    private BriefingView() {}

    public static Map<String, Object> json(Briefing briefing, Status status, InterestSettings settings,
                                           List<Delivery> immediate, Instant now) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("briefingOn", settings.isBriefingOn());
        body.put("voiceOn", settings.isVoiceOn());
        body.put("quietNow", status != null && status.quietNow());
        body.put("quietEndsAt", time(status == null ? null : status.quietEndsAt()));
        body.put("nextBriefingAt", time(status == null ? null : status.nextBriefingAt()));
        body.put("briefingTime", BriefingForm.hhmm(settings.getBriefingMinute()));
        body.put("canSpeak", BriefingSpeech.canSpeak(settings, briefing, now));
        body.put("speakBlocked", BriefingSpeech.gate(settings, briefing, now).message);
        body.put("waiting", waiting(briefing, settings, status));
        if (briefing == null) {
            body.put("briefing", null);
        } else {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("date", date(briefing.date()));
            b.put("summary", briefing.summary());
            b.put("counts", briefing.counts());
            List<Map<String, Object>> items = new ArrayList<>();
            for (Notification n : briefing.items()) items.add(item(n));
            b.put("items", items);
            body.put("briefing", b);
        }
        List<Map<String, Object>> urgent = new ArrayList<>();
        if (immediate != null) {
            for (Delivery d : immediate) {
                if (urgent.size() >= MAX_IMMEDIATE) break;
                Map<String, Object> m = item(d.notification());
                m.put("priority", d.priority().name());
                urgent.add(m);
            }
        }
        body.put("immediate", urgent);
        return body;
    }

    /** 브리핑이 아직 없을 때 보여 줄 한 문장 (해요체) */
    public static String waiting(Briefing briefing, InterestSettings settings, Status status) {
        if (briefing != null) return "";
        if (!settings.isBriefingOn()) return "아침 브리핑이 꺼져 있어요. 알림은 알림함에 계속 쌓여요.";
        String next = time(status == null ? null : status.nextBriefingAt());
        return next == null ? "오늘 브리핑을 준비하고 있어요." : "다음 브리핑은 " + next + "에 준비돼요.";
    }

    public static Map<String, Object> item(Notification n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getNotificationId());
        m.put("kind", InboxView.kindClass(n.getKind()));
        m.put("label", InboxView.kindLabel(n.getKind()));
        m.put("title", n.getTitle() == null ? "" : n.getTitle());
        m.put("message", n.getMessage() == null ? "" : n.getMessage());
        m.put("deadline", InboxView.deadline(n.getDeadlineAt()));
        return m;
    }

    /** 서울 "M월 d일 HH:mm". null이면 null */
    public static String time(Instant at) {
        if (at == null) return null;
        ZonedDateTime z = at.atZone(BriefingPolicy.KST);
        return String.format("%d월 %d일 %02d:%02d", z.getMonthValue(), z.getDayOfMonth(), z.getHour(), z.getMinute());
    }

    public static String date(LocalDate d) {
        return d == null ? "" : d.getMonthValue() + "월 " + d.getDayOfMonth() + "일";
    }
}

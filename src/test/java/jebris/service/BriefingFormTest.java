package jebris.service;

import static jebris.service.BriefingPolicyTest.check;
import static jebris.service.BriefingPolicyTest.expect;
import static jebris.service.BriefingPolicyTest.kst;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jebris.dto.InterestSettings;
import jebris.dto.Notification;
import jebris.service.BriefingPolicy.Priority;
import jebris.service.BriefingService.Briefing;
import jebris.service.BriefingService.Delivery;
import jebris.service.BriefingService.Status;

/** F-17 브리핑 설정 폼 규칙과 화면 JSON 모양 (no Servlet API, no Oracle). */
public class BriefingFormTest {

    public static void main(String[] args) throws Exception {
        parsesForm();
        uncheckedBoxesTurnOff();
        rejectsBadTimes();
        keepsOtherSettings();
        savesThroughInterestService();
        viewJsonShape();
        viewWaitingText();
        System.out.println("BriefingFormTest passed");
    }

    private static Map<String, String> form(String briefingOn, String time, String quietOn, String start, String end,
                                            String voiceOn) {
        Map<String, String> f = new HashMap<>();
        f.put("briefingOn", briefingOn);
        f.put("briefingTime", time);
        f.put("quietOn", quietOn);
        f.put("quietStart", start);
        f.put("quietEnd", end);
        f.put("voiceOn", voiceOn);
        return f;
    }

    private static void parsesForm() {
        InterestSettings s = BriefingForm.apply(InterestSettings.defaults(1),
                form("on", "08:30", "on", "23:00", "06:30", "on"));
        check(s.isBriefingOn() && s.isQuietOn() && s.isVoiceOn(), "checkboxes on");
        expect(8 * 60 + 30, s.getBriefingMinute(), "briefing minute");
        expect(23 * 60, s.getQuietStartMinute(), "quiet start");
        expect(6 * 60 + 30, s.getQuietEndMinute(), "quiet end");
        s.validate();
        expect("08:30", BriefingForm.hhmm(s.getBriefingMinute()), "round trip");
        expect("00:00", BriefingForm.hhmm(0), "midnight");
        expect("23:59", BriefingForm.hhmm(1439), "last minute");
    }

    private static void uncheckedBoxesTurnOff() {
        InterestSettings current = InterestSettings.defaults(1);
        current.setVoiceOn(true);
        InterestSettings s = BriefingForm.apply(current, form("", "07:00", "", "22:00", "07:00", ""));
        check(!s.isBriefingOn() && !s.isQuietOn() && !s.isVoiceOn(), "missing checkbox = off");
        check(!BriefingForm.checked("true") && !BriefingForm.checked("ON") && !BriefingForm.checked(null),
                "only the exact value on");
        check(current.isVoiceOn(), "current settings are not mutated");
    }

    private static void rejectsBadTimes() {
        for (String bad : new String[] {"", "7:00", "24:00", "12:60", "12:00:00", "ab:cd", null}) {
            try {
                BriefingForm.apply(InterestSettings.defaults(1), form("on", bad, "on", "22:00", "07:00", ""));
                throw new AssertionError("accepted " + bad);
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("브리핑 시각"), "Korean message names the field");
            }
        }
        try {
            BriefingForm.apply(InterestSettings.defaults(1), form("on", "07:00", "on", "22:00", "22:00", ""));
            throw new AssertionError("same quiet start and end accepted");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().endsWith("요."), "해요체");
        }
        // 조용한 시간을 끄면 시작과 끝이 같아도 저장할 수 있다 (InterestSettings.validate와 같다).
        BriefingForm.apply(InterestSettings.defaults(1), form("on", "07:00", "", "22:00", "22:00", "")).validate();
    }

    private static void keepsOtherSettings() {
        InterestSettings current = InterestSettings.defaults(1);
        current.setRecommendOn(false);
        current.setUrgentInQuiet(true);
        InterestSettings s = BriefingForm.apply(current, form("on", "07:00", "on", "22:00", "07:00", ""));
        check(!s.isRecommendOn() && s.isUrgentInQuiet(), "fields outside the form are kept");
        expect(1L, s.getMemberId(), "member id comes from current settings, never from the form");
    }

    private static void savesThroughInterestService() throws Exception {
        InterestMemoryDAO dao = new InterestMemoryDAO();
        InterestService service = new InterestService(dao);
        Map<String, String> f = form("on", "06:45", "on", "23:00", "06:00", "on");
        f.put("memberId", "2");
        InterestSettings saved = service.updateSettings(1, BriefingForm.apply(service.settings(1), f));
        expect(1L, saved.getMemberId(), "saved for the session member");
        check(service.settings(1).isVoiceOn(), "voice opt-in stored");
        expect(6 * 60 + 45, service.settings(1).getBriefingMinute(), "time stored");
        check(!service.settings(2).isVoiceOn(), "other member untouched");
    }

    private static void viewJsonShape() {
        Notification n = new Notification();
        n.setNotificationId(7);
        n.setMemberId(1);
        n.setKind("NEW_MATCH");
        n.setTitle("합성 공모전");
        n.setMessage("<b>새 추천</b>");
        n.setDeadlineAt("2026-12-13");
        Map<String, Integer> counts = Map.of("NEW_MATCH", 1);
        Briefing b = new Briefing(LocalDate.of(2026, 12, 2), List.of(n), counts, BriefingService.summary(counts), false);
        Status status = new Status(false, null, kst("2026-12-03T07:00"), true);
        Map<String, Object> json = BriefingView.json(b, status, InterestSettings.defaults(1),
                List.of(new Delivery(n, Priority.CRITICAL, false)), kst("2026-12-02T08:00"));
        expect(Boolean.TRUE, json.get("ok"), "ok");
        expect(Boolean.FALSE, json.get("canSpeak"), "voice off → no play button");
        expect(BriefingSpeech.Gate.VOICE_OFF.message, json.get("speakBlocked"), "reason shown");
        expect("12월 3일 07:00", json.get("nextBriefingAt"), "Seoul time text");
        expect("07:00", json.get("briefingTime"), "briefing time");
        @SuppressWarnings("unchecked")
        Map<String, Object> briefing = (Map<String, Object>) json.get("briefing");
        expect("12월 2일", briefing.get("date"), "date");
        expect("오늘 브리핑이에요. 새 추천 1건이 있어요.", briefing.get("summary"), "summary");
        @SuppressWarnings("unchecked")
        Map<String, Object> item = ((List<Map<String, Object>>) briefing.get("items")).get(0);
        expect("<b>새 추천</b>", item.get("message"), "raw text; the page escapes or uses textContent");
        expect("12월 13일", item.get("deadline"), "deadline text");
        check(!item.containsKey("memberId") && !json.containsKey("memberId"), "no member id");
        @SuppressWarnings("unchecked")
        Map<String, Object> urgent = ((List<Map<String, Object>>) json.get("immediate")).get(0);
        expect("CRITICAL", urgent.get("priority"), "immediate priority");
    }

    private static void viewWaitingText() {
        InterestSettings on = InterestSettings.defaults(1);
        InterestSettings off = InterestSettings.defaults(1);
        off.setBriefingOn(false);
        Status status = new Status(true, kst("2026-12-03T07:00"), kst("2026-12-03T07:00"), false);
        expect("다음 브리핑은 12월 3일 07:00에 준비돼요.", BriefingView.waiting(null, on, status), "waiting");
        check(BriefingView.waiting(null, off, status).contains("꺼져 있어요"), "off");
        Map<String, Object> json = BriefingView.json(null, status, on, null, kst("2026-12-02T23:00"));
        check(json.containsKey("briefing") && json.get("briefing") == null, "briefing null before time");
        expect(Boolean.TRUE, json.get("quietNow"), "quiet");
        expect(0, ((List<?>) json.get("immediate")).size(), "no immediate");
    }
}

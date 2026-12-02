package jebris.service;

import static jebris.service.BriefingPolicyTest.check;
import static jebris.service.BriefingPolicyTest.expect;
import static jebris.service.BriefingPolicyTest.kst;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jebris.dto.InterestSettings;
import jebris.service.BriefingService.Briefing;
import jebris.service.BriefingSpeech.Gate;
import jebris.service.BriefingSpeech.Result;

/**
 * F-17 음성 브리핑: 음성 합성은 opt-in이고 조용한 시간에는 0회, 같은 브리핑은 1회만 합성한다.
 * 음성 합성은 가짜 함수로 바꿔 네트워크를 쓰지 않는다 (no Oracle, no Servlet API, no TTS).
 */
public class BriefingSpeechTest {
    private static final long A = 1;
    private static final long B = 2;
    private static final Instant MORNING = kst("2026-12-02T08:00");
    private static final Instant NIGHT = kst("2026-12-02T23:00");

    /** Records every TTS call instead of calling supertonic. */
    static final class FakeTts implements BriefingSpeech.Tts {
        final List<String> calls = new ArrayList<>();
        boolean fail;

        @Override
        public byte[] speak(String text, String voice) throws JebException {
            calls.add(voice + ":" + text);
            if (fail) throw new JebException(503, "가짜 실패");
            return new byte[] {1, 2, 3};
        }
    }

    public static void main(String[] args) throws Exception {
        voiceIsOptInAndDefaultsOff();
        quietHoursMeanNoSound();
        noBriefingNoCall();
        speaksTemplateTextOnceAndReusesIt();
        failuresAreNotCached();
        settingsOfAnotherMemberNeverSpeak();
        cacheIsBounded();
        endToEndTodayBriefingThenSpeak();
        System.out.println("BriefingSpeechTest passed");
    }

    static Briefing briefing(LocalDate date, Map<String, Integer> counts) {
        return new Briefing(date, List.of(), counts, BriefingService.summary(counts), true);
    }

    static InterestSettings voiceOn(long member) {
        InterestSettings s = InterestSettings.defaults(member);
        s.setVoiceOn(true);
        return s;
    }

    /** REQ-NOTI-014: default off → 0 TTS calls, even when a briefing exists. */
    private static void voiceIsOptInAndDefaultsOff() throws Exception {
        FakeTts tts = new FakeTts();
        BriefingSpeech speech = new BriefingSpeech(tts);
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of("NEW_MATCH", 2));
        InterestSettings defaults = InterestSettings.defaults(A);
        check(!defaults.isVoiceOn(), "voice is off by default");
        expect(Gate.VOICE_OFF, BriefingSpeech.gate(defaults, b, MORNING), "default gate");
        expect(Gate.VOICE_OFF, BriefingSpeech.gate(null, b, MORNING), "missing settings count as off");
        check(!BriefingSpeech.canSpeak(defaults, b, MORNING), "no play button");
        Result r = speech.speak(A, defaults, b, "M1", MORNING);
        expect(Gate.VOICE_OFF, r.gate(), "refused");
        check(r.audio() == null, "no audio");
        expect(0, tts.calls.size(), "no TTS call without opt-in");
    }

    /** REQ-NOTI-012: inside 22:00~07:00 no sound, even when voice is on. */
    private static void quietHoursMeanNoSound() throws Exception {
        FakeTts tts = new FakeTts();
        BriefingSpeech speech = new BriefingSpeech(tts);
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of());
        InterestSettings s = voiceOn(A);
        expect(Gate.QUIET, BriefingSpeech.gate(s, b, NIGHT), "23:00 is quiet");
        expect(Gate.QUIET, BriefingSpeech.gate(s, b, kst("2026-12-02T06:59")), "06:59 is quiet");
        expect(Gate.ALLOWED, BriefingSpeech.gate(s, b, kst("2026-12-02T07:00")), "07:00 is not");
        expect(Gate.QUIET, speech.speak(A, s, b, "F1", NIGHT).gate(), "refused at night");
        expect(0, tts.calls.size(), "no TTS call in quiet hours");
        s.setQuietOn(false);
        expect(Gate.ALLOWED, BriefingSpeech.gate(s, b, NIGHT), "quiet hours off → allowed");
    }

    private static void noBriefingNoCall() throws Exception {
        FakeTts tts = new FakeTts();
        Result r = new BriefingSpeech(tts).speak(A, voiceOn(A), null, "M1", MORNING);
        expect(Gate.NO_BRIEFING, r.gate(), "nothing to read");
        expect(0, tts.calls.size(), "no call");
    }

    /** REQ-JEB-017: opted-in member → TTS once; the text is the rule template, nothing else. */
    private static void speaksTemplateTextOnceAndReusesIt() throws Exception {
        FakeTts tts = new FakeTts();
        BriefingSpeech speech = new BriefingSpeech(tts);
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of("NEW_MATCH", 2));
        InterestSettings s = voiceOn(A);
        Result first = speech.speak(A, s, b, "F2", MORNING);
        expect(Gate.ALLOWED, first.gate(), "allowed");
        check(!first.cached() && first.audio().length == 3, "synthesised");
        expect(List.of("F2:오늘 브리핑이에요. 새 추천 2건이 있어요."), tts.calls, "template text only");
        Result again = speech.speak(A, s, b, "F2", MORNING.plusSeconds(60));
        check(again.cached(), "second play reuses audio");
        expect(1, tts.calls.size(), "TTS once per briefing");
        speech.speak(A, s, b, "M3", MORNING);
        expect(2, tts.calls.size(), "another voice is another conversion");
        speech.speak(B, voiceOn(B), b, "F2", MORNING);
        expect(3, tts.calls.size(), "audio is never shared across members");
        expect(BriefingService.summary(Map.of("NEW_MATCH", 2)), BriefingSpeech.text(b), "text is the summary");
    }

    private static void failuresAreNotCached() throws Exception {
        FakeTts tts = new FakeTts();
        tts.fail = true;
        BriefingSpeech speech = new BriefingSpeech(tts);
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of());
        try {
            speech.speak(A, voiceOn(A), b, "M1", MORNING);
            throw new AssertionError("failure propagates");
        } catch (JebException expected) {
            // 화면은 오류 토스트만 보인다.
        }
        expect(0, speech.cachedCount(), "nothing cached");
        tts.fail = false;
        check(!speech.speak(A, voiceOn(A), b, "M1", MORNING).cached(), "retried");
        expect(2, tts.calls.size(), "one failed + one successful call");
    }

    private static void settingsOfAnotherMemberNeverSpeak() throws Exception {
        FakeTts tts = new FakeTts();
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of());
        Result r = new BriefingSpeech(tts).speak(A, voiceOn(B), b, "M1", MORNING);
        check(r.gate() != Gate.ALLOWED, "B's opt-in does not apply to A");
        expect(0, tts.calls.size(), "no call");
        try {
            new BriefingSpeech(tts).speak(0, voiceOn(A), b, "M1", MORNING);
            throw new AssertionError("invalid member rejected");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    private static void cacheIsBounded() throws Exception {
        FakeTts tts = new FakeTts();
        BriefingSpeech speech = new BriefingSpeech(tts, 3);
        Briefing b = briefing(LocalDate.of(2026, 12, 2), Map.of());
        for (long m = 1; m <= 10; m++) {
            speech.speak(m, voiceOn(m), b, "M1", MORNING);
        }
        expect(3, speech.cachedCount(), "bounded");
    }

    /** BriefingService.today() makes the briefing at its time from templates; then one TTS call. */
    private static void endToEndTodayBriefingThenSpeak() throws Exception {
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        InterestMemoryDAO interests = new InterestMemoryDAO();
        BriefingServiceTest.MovableClock clock = new BriefingServiceTest.MovableClock(kst("2026-12-02T06:30"));
        BriefingService service = new BriefingService(notifications, interests, clock);
        interests.saveSettings(voiceOn(A));
        notifications.add(A, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        notifications.add(A, "OPP-2", "NEW_MATCH", "2026-12-21", null);
        notifications.add(A, "OPP-3", "DEADLINE_CHANGED", "2026-12-10", "2026-12-12");

        BriefingService.Today early = service.today(A);
        check(early.briefing() == null, "no briefing before 07:00");
        check(early.status().quietNow(), "06:30 is quiet");
        FakeTts tts = new FakeTts();
        BriefingSpeech speech = new BriefingSpeech(tts);
        expect(Gate.NO_BRIEFING, speech.speak(A, early.settings(), early.briefing(), "M1", clock.instant()).gate(),
                "nothing yet");

        clock.now = kst("2026-12-02T07:10");
        BriefingService.Today morning = service.today(A);
        check(morning.briefing() != null, "briefing made on load at its time");
        expect("오늘 브리핑이에요. 새 추천 2건이 있어요.", morning.briefing().summary(), "template summary");
        expect(1, morning.immediate().size(), "deadline change is separate (REQ-NOTI-010)");
        BriefingService.Today reload = service.today(A);
        expect(morning.briefing().summary(), reload.briefing().summary(), "same briefing on reload");
        check(reload.immediate().isEmpty(), "immediate notice claimed once");
        expect(2, reload.briefing().items().size(), "items persist");

        Result r = speech.speak(A, reload.settings(), reload.briefing(), "M1", clock.instant());
        expect(Gate.ALLOWED, r.gate(), "opted in, not quiet");
        speech.speak(A, reload.settings(), reload.briefing(), "M1", clock.instant());
        expect(1, tts.calls.size(), "TTS once");

        Map<String, Object> json = BriefingView.json(reload.briefing(), reload.status(), reload.settings(),
                reload.immediate(), clock.instant());
        expect(Boolean.TRUE, json.get("canSpeak"), "play button shown");
        check(!json.toString().contains("memberId"), "no member id in JSON");
    }
}

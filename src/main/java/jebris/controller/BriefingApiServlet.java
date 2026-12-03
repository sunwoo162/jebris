package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dao.InterestJdbcDAO;
import jebris.dao.NotificationJdbcDAO;
import jebris.dto.InterestSettings;
import jebris.dto.Member;
import jebris.service.BriefingService;
import jebris.service.BriefingSpeech;
import jebris.service.BriefingView;
import jebris.service.JebException;
import jebris.service.JebService;
import jebris.util.Web;

/**
 * 아침 브리핑 JSON API (F-17). LoginFilter(/api/*)와 CsrfFilter(POST는 X-CSRF-Token) 뒤에서만 불린다.
 *  GET  /api/briefing               → { ok, briefing{date, summary, counts, items}, immediate, quietNow, canSpeak, ... }
 *  POST /api/briefing action=speak  → { ok, audio(base64 mp3), cached } | { ok:false, gate, error }
 * 브리핑 글은 규칙 문장뿐이다(AI 0회). 음성 합성은 회원이 음성을 켰고 조용한 시간이 아닐 때만 부른다.
 * 회원 id는 항상 세션에서 꺼낸다.
 */
@WebServlet("/api/briefing")
public class BriefingApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private final BriefingService briefings =
            new BriefingService(new NotificationJdbcDAO(), new InterestJdbcDAO(), Clock.systemUTC());
    private final BriefingSpeech speech = new BriefingSpeech(new JebService()::speak);

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false, "error", "로그인이 필요해요."));
            return;
        }
        long memberId = member.getMemberId();
        try {
            BriefingService.Today today = briefings.today(memberId);
            Map<String, Object> body = new java.util.LinkedHashMap<>(BriefingView.json(today.briefing(),
                    today.status(), today.settings(), today.immediate(), briefings.now()));
            body.put("nextCheckAt", today.nextCheckAt() == null ? null : today.nextCheckAt().toString());
            Web.json(resp, 200, body);
        } catch (SQLException e) {
            e.printStackTrace();
            Web.json(resp, 500, Map.of("ok", false, "error", "브리핑을 불러오지 못했어요."));
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false, "error", "로그인이 필요해요."));
            return;
        }
        if (!"speak".equals(Web.param(req, "action"))) {
            Web.json(resp, 400, Map.of("ok", false, "error", "알 수 없는 요청이에요."));
            return;
        }
        long memberId = member.getMemberId();
        try {
            InterestSettings settings = briefings.settingsOf(memberId);
            BriefingSpeech.Result result = speech.speak(memberId, settings, briefings.todayBriefing(memberId),
                    member.getVoice(), briefings.now());
            Map<String, Object> body = new LinkedHashMap<>();
            if (result.gate() != BriefingSpeech.Gate.ALLOWED) {
                body.put("ok", false);
                body.put("gate", result.gate().name());
                body.put("error", result.gate().message);
                Web.json(resp, 409, body);
                return;
            }
            body.put("ok", true);
            body.put("audio", Base64.getEncoder().encodeToString(result.audio()));
            body.put("cached", result.cached());
            Web.json(resp, 200, body);
        } catch (SQLException e) {
            e.printStackTrace();
            Web.json(resp, 500, Map.of("ok", false, "error", "브리핑을 불러오지 못했어요."));
        } catch (JebException e) {
            Web.json(resp, 502, Map.of("ok", false, "error", e.getMessage()));
        }
    }
}

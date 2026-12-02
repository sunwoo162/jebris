package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dao.InterestJdbcDAO;
import jebris.dao.NotificationJdbcDAO;
import jebris.dto.InterestSettings;
import jebris.dto.Member;
import jebris.service.BriefingForm;
import jebris.service.BriefingService;
import jebris.service.InterestService;
import jebris.util.Web;

/**
 * 아침 브리핑 화면과 설정 (F-17)
 *  GET  /briefing                     오늘 브리핑(규칙 문장, AI 0회) + 설정 폼
 *  POST /briefing action=settings     브리핑 켜기·시각, 조용한 시간, 음성으로 읽기 저장 (CsrfFilter가 _csrf 확인)
 * 회원 id는 항상 세션에서 꺼낸다. 음성 재생은 화면의 버튼이 /api/briefing에 요청할 때만 한다.
 */
@WebServlet("/briefing")
public class BriefingServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final String[] FIELDS = {"briefingOn", "briefingTime", "quietOn", "quietStart", "quietEnd", "voiceOn"};
    private final BriefingService briefings =
            new BriefingService(new NotificationJdbcDAO(), new InterestJdbcDAO(), Clock.systemUTC());
    private final InterestService interests = new InterestService(new InterestJdbcDAO());

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        Member member = Web.member(req);
        if (member == null) {
            // LoginFilter 목록 밖의 주소라 여기서도 막는다.
            Web.flash(req, "로그인이 필요해요.", "info");
            Web.redirect(req, resp, "/login");
            return;
        }
        long memberId = member.getMemberId();
        try {
            BriefingService.Today today = briefings.today(memberId);
            req.setAttribute("today", today);
        } catch (SQLException e) {
            e.printStackTrace();
            req.setAttribute("dbError", true);
            req.setAttribute("settings", InterestSettings.defaults(memberId));
        }
        req.setAttribute("now", briefings.now());
        Web.view(req, resp, "briefing");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.flash(req, "로그인이 필요해요.", "info");
            Web.redirect(req, resp, "/login");
            return;
        }
        if (!"settings".equals(Web.param(req, "action"))) {
            Web.flash(req, "알 수 없는 요청이에요.", "error");
            Web.redirect(req, resp, "/briefing");
            return;
        }
        long memberId = member.getMemberId();
        Map<String, String> form = new HashMap<>();
        for (String field : FIELDS) {
            form.put(field, Web.param(req, field));
        }
        try {
            InterestSettings next = BriefingForm.apply(interests.settings(memberId), form);
            interests.updateSettings(memberId, next);
            Web.flash(req, "브리핑 설정을 저장했어요.", "ok");
        } catch (IllegalArgumentException e) {
            Web.flash(req, e.getMessage(), "error");
        } catch (SQLException e) {
            e.printStackTrace();
            Web.flash(req, "데이터베이스 오류로 저장하지 못했어요.", "error");
        }
        Web.redirect(req, resp, "/briefing");
    }
}

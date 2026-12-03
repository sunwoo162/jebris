package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dto.Member;
import jebris.extension.opportunity.InboxRuntime;
import jebris.extension.opportunity.InboxView;
import jebris.util.Web;

/**
 * 알림함 JSON API (P2-C2). LoginFilter(/api/*)와 CsrfFilter(POST는 X-CSRF-Token) 뒤에서만 불린다.
 *  GET  /api/inbox?view=count          → { ok, unreadCount }          (상단 메뉴 배지)
 *  GET  /api/inbox?filter=unread       → { ok, unreadCount, items, sync }
 *  POST /api/inbox action=read&id=번호 | action=readAll → { ok, changed, unreadCount }
 * 회원 id는 항상 세션에서 꺼낸다. 이 API는 백엔드 동기화를 시작하지 않는다.
 */
@WebServlet("/api/inbox")
public class InboxApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false, "error", "로그인이 필요해요."));
            return;
        }
        InboxRuntime runtime = InboxRuntime.get();
        long memberId = member.getMemberId();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("unreadCount", runtime.inbox().unreadCount(memberId));
            if (!"count".equals(Web.param(req, "view"))) {
                boolean unreadOnly = InboxView.unreadOnly(Web.param(req, "filter"));
                body.put("items", InboxView.items(runtime.inbox().list(memberId, unreadOnly, InboxView.PAGE_SIZE),
                        runtime.inbox().preparationSnapshots(memberId)));
                body.put("sync", InboxView.sync(runtime.scheduler().state(memberId), runtime.backendEnabled()));
            }
            Web.json(resp, 200, body);
        } catch (SQLException e) {
            e.printStackTrace();
            Web.json(resp, 500, Map.of("ok", false, "error", "알림을 불러오지 못했어요."));
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false, "error", "로그인이 필요해요."));
            return;
        }
        InboxRuntime runtime = InboxRuntime.get();
        long memberId = member.getMemberId();
        String action = Web.param(req, "action");
        try {
            int changed;
            if ("read".equals(action)) {
                long id = InboxView.notificationId(Web.param(req, "id"));
                if (!runtime.inbox().markRead(memberId, id)) {
                    Web.json(resp, 404, Map.of("ok", false, "error", "알림을 찾지 못했어요."));
                    return;
                }
                changed = 1;
            } else if ("readAll".equals(action)) {
                changed = runtime.inbox().markAllRead(memberId);
            } else {
                Web.json(resp, 400, Map.of("ok", false, "error", "알 수 없는 요청이에요."));
                return;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("changed", changed);
            body.put("unreadCount", runtime.inbox().unreadCount(memberId));
            Web.json(resp, 200, body);
        } catch (SQLException e) {
            e.printStackTrace();
            Web.json(resp, 500, Map.of("ok", false, "error", "데이터베이스 오류로 처리하지 못했어요."));
        }
    }
}

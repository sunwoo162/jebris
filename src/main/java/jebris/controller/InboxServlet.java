package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Collections;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dto.Member;
import jebris.extension.opportunity.InboxRuntime;
import jebris.extension.opportunity.InboxView;
import jebris.util.Web;

/**
 * 알림함 화면 (P2-C2)
 *  GET  /inbox?filter=unread
 *  POST /inbox action=read&id=번호 | action=readAll   (CsrfFilter가 _csrf를 확인한 뒤에만 들어온다)
 * 회원 id는 항상 세션에서 꺼낸다. 요청 값은 필터와 알림 번호만 쓴다.
 */
@WebServlet("/inbox")
public class InboxServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        Member member = Web.member(req);
        if (member == null) {
            // LoginFilter 목록 밖의 주소라 여기서도 막는다.
            Web.flash(req, "로그인이 필요해요.", "info");
            Web.redirect(req, resp, "/login");
            return;
        }
        InboxRuntime runtime = InboxRuntime.get();
        long memberId = member.getMemberId();
        // 10분에 한 번만, 백그라운드에서. 화면은 기다리지 않고 저장된 알림을 바로 그린다.
        runtime.scheduler().request(memberId);
        boolean unreadOnly = InboxView.unreadOnly(Web.param(req, "filter"));
        try {
            req.setAttribute("notifications", runtime.inbox().list(memberId, unreadOnly, InboxView.PAGE_SIZE));
            req.setAttribute("unreadCount", runtime.inbox().unreadCount(memberId));
            req.setAttribute("preparationSnapshots", runtime.inbox().preparationSnapshots(memberId));
        } catch (SQLException e) {
            e.printStackTrace();
            req.setAttribute("notifications", Collections.emptyList());
            req.setAttribute("unreadCount", 0);
            req.setAttribute("dbError", true);
        }
        req.setAttribute("unreadOnly", unreadOnly);
        req.setAttribute("sync", InboxView.sync(runtime.scheduler().state(memberId), runtime.backendEnabled()));
        Web.view(req, resp, "inbox");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.flash(req, "로그인이 필요해요.", "info");
            Web.redirect(req, resp, "/login");
            return;
        }
        InboxRuntime runtime = InboxRuntime.get();
        String action = Web.param(req, "action");
        try {
            if ("read".equals(action)) {
                if (!runtime.inbox().markRead(member.getMemberId(), InboxView.notificationId(Web.param(req, "id")))) {
                    Web.flash(req, "알림을 찾지 못했어요.", "error");
                }
            } else if ("readAll".equals(action)) {
                int n = runtime.inbox().markAllRead(member.getMemberId());
                Web.flash(req, n == 0 ? "읽지 않은 알림이 없어요." : "알림 " + n + "건을 모두 읽음으로 표시했어요.", "ok");
            } else {
                Web.flash(req, "알 수 없는 요청이에요.", "error");
            }
        } catch (SQLException e) {
            e.printStackTrace();
            Web.flash(req, "데이터베이스 오류로 처리하지 못했어요.", "error");
        }
        Web.redirect(req, resp, InboxView.unreadOnly(Web.param(req, "filter")) ? "/inbox?filter=unread" : "/inbox");
    }
}

package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jebris.dao.MemberDAO;
import jebris.dto.Member;
import jebris.extension.opportunity.InboxRuntime;
import jebris.util.PasswordUtil;
import jebris.util.Web;
import jebris.web.LoginAttemptLimiter;

@WebServlet("/login")
public class LoginServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private final MemberDAO memberDAO = new MemberDAO();
    /** 아이디별 5회, IP별 20회 실패 / 15분 (P2-G). 메모리에만 있어 서버를 다시 켜면 초기화된다. */
    private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(Clock.systemUTC());

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (Web.member(req) != null) {
            Web.redirect(req, resp, "/main");
            return;
        }
        Web.view(req, resp, "login");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        String loginId = Web.param(req, "loginId");
        String password = req.getParameter("password");
        req.setAttribute("loginId", loginId);

        if (loginId.isEmpty() || password == null || password.isEmpty()) {
            req.setAttribute("error", "아이디와 비밀번호를 입력해 주세요.");
            Web.view(req, resp, "login");
            return;
        }
        String clientIp = Web.clientIp(req);
        if (limiter.isBlocked(loginId, clientIp)) {
            // 아이디가 있는지 없는지 드러내지 않도록 같은 문구를 쓰고 비밀번호는 확인하지 않는다.
            resp.setStatus(429);
            req.setAttribute("error", "로그인 시도가 너무 많아요. 잠시 후 다시 시도해 주세요.");
            Web.view(req, resp, "login");
            return;
        }
        try {
            Member member = memberDAO.findByLoginId(loginId);
            if (member == null || !PasswordUtil.verify(password, member.getPassword())) {
                limiter.recordFailure(loginId, clientIp);
                req.setAttribute("error", "아이디 또는 비밀번호가 맞지 않아요.");
                Web.view(req, resp, "login");
                return;
            }
            limiter.recordSuccess(loginId);
            // 세션 고정 공격을 막기 위해 로그인할 때 세션을 새로 만든다.
            HttpSession old = req.getSession(false);
            if (old != null) {
                old.invalidate();
            }
            member.setPassword(null);
            req.getSession(true).setAttribute(Web.LOGIN_MEMBER, member);
            // 알림함 동기화 (P2-C2): 백그라운드·10분에 한 번. 예외를 던지지 않아 로그인을 늦추거나 막지 않는다.
            InboxRuntime.afterLogin(member.getMemberId());
            Web.flash(req, member.getMemberName() + "님, 다시 오신 걸 환영해요.", "ok");
            Web.redirect(req, resp, "/main");
        } catch (SQLException e) {
            e.printStackTrace();
            req.setAttribute("error", "데이터베이스에 연결하지 못했어요. Oracle이 켜져 있는지 확인해 주세요.");
            Web.view(req, resp, "login");
        }
    }
}

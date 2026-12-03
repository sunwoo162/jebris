package jebris.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dao.PushSubscriptionDAO;
import jebris.dto.Member;
import jebris.service.PushEnrollment;
import jebris.util.AppConfig;
import jebris.util.Web;

/** 로그인·CSRF 필터 뒤에서 브라우저 구독만 다룬다. */
@WebServlet("/api/inbox/push")
public class PushSubscriptionServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private final PushEnrollment enrollment = new PushEnrollment(new PushSubscriptionDAO());
    private final String publicKey = AppConfig.get("push.publicKey", "");
    private final boolean enabled = "true".equals(AppConfig.get("push.enrollmentEnabled", "false"))
            && PushEnrollment.validPublicKey(publicKey);

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false));
            return;
        }
        String account = Long.toUnsignedString(member.getMemberId(), 36);
        Web.json(resp, 200, enabled
                ? Map.of("ok", true, "enabled", true, "account", account, "publicKey", publicKey)
                : Map.of("ok", true, "enabled", false, "account", account));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            Web.json(resp, 401, Map.of("ok", false));
            return;
        }
        try {
            // 설정이 꺼졌더라도 기존 구독의 폐기는 허용한다.
            String device = Web.param(req, "deviceId");
            switch (Web.param(req, "action")) {
                case "revoke" -> enrollment.revoke(member.getMemberId(), device, enabled);
                case "register" -> {
                    if (!enabled) {
                        Web.json(resp, 503, Map.of("ok", false));
                        return;
                    }
                    if (!publicKey.equals(Web.param(req, "vapidKey"))) {
                        Web.json(resp, 409, Map.of("ok", false));
                        return;
                    }
                    if (!enrollment.register(member.getMemberId(), device, Web.param(req, "endpoint"),
                            Web.param(req, "p256dh"), Web.param(req, "auth"))) {
                        Web.json(resp, 409, Map.of("ok", false));
                        return;
                    }
                }
                default -> {
                    Web.json(resp, 400, Map.of("ok", false));
                    return;
                }
            }
            Web.json(resp, 200, Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            Web.json(resp, 400, Map.of("ok", false));
        } catch (SQLException e) {
            // 구독 주소나 키가 포함될 수 있는 예외 메시지는 남기지 않는다.
            getServletContext().log("Push subscription storage failed");
            Web.json(resp, 503, Map.of("ok", false));
        }
    }
}

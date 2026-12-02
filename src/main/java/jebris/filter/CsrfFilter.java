package jebris.filter;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jebris.util.Web;
import jebris.web.CsrfTokens;

/**
 * 상태를 바꾸는 모든 요청(POST 등)에 세션별 CSRF 토큰을 요구한다 (P2-G).
 * 토큰은 폼 숨은 필드 {@code _csrf} 또는 헤더 {@code X-CSRF-Token}으로 받고 상수 시간으로 비교한다.
 * 토큰이 없거나 틀리면 403으로 끝내고 서블릿을 부르지 않는다. 토큰은 화면을 그릴 때 head.jspf에서 만든다.
 */
@WebFilter("/*")
public class CsrfFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;

        if (!CsrfTokens.requiresToken(req.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        // 필터 실행 순서는 정해져 있지 않다. 본문을 읽기 전에 EncodingFilter와 같은 UTF-8을 지정해 한글 파라미터가 깨지지 않게 한다.
        if (req.getCharacterEncoding() == null) {
            req.setCharacterEncoding("UTF-8");
        }
        HttpSession session = req.getSession(false);
        Object stored = session == null ? null : session.getAttribute(CsrfTokens.SESSION_ATTR);
        String expected = stored instanceof String ? (String) stored : null;
        String actual = req.getHeader(CsrfTokens.HEADER);
        if (actual == null) {
            actual = req.getParameter(CsrfTokens.PARAM);
        }
        if (CsrfTokens.matches(expected, actual)) {
            chain.doFilter(request, response);
            return;
        }

        if (req.getServletPath().startsWith("/api/")) {
            if (Web.member(req) == null) {
                Web.json(resp, HttpServletResponse.SC_UNAUTHORIZED, Map.of("ok", false, "error", "로그인이 필요해요."));
            } else {
                Web.json(resp, HttpServletResponse.SC_FORBIDDEN,
                        Map.of("ok", false, "error", "보안 확인이 만료됐어요. 페이지를 새로고침한 뒤 다시 시도해 주세요."));
            }
            return;
        }
        resp.sendError(HttpServletResponse.SC_FORBIDDEN);
    }
}

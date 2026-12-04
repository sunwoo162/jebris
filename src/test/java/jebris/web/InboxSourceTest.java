package jebris.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 알림함 화면 배선 검사 (P2-C2). Tomcat 없이 JSP·JS·서블릿 원본을 읽는다.
 * CSRF, 세션 회원 id, 출력 이스케이프, 로그인 직후 비동기 동기화가 빠지지 않았는지 본다.
 */
public final class InboxSourceTest {
    private static final Path WEBAPP = Paths.get("src/main/webapp");
    private static final Path JAVA = Paths.get("src/main/java/jebris");
    private static final Pattern FORM = Pattern.compile("<form\\b((?:<%.*?%>|[^>])*)>(.*?)</form>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final String LITERAL = "\"(?:[^\"\\\\]|\\\\.)*\"";
    private static final Pattern EXPR = Pattern.compile("<%=(.*?)%>", Pattern.DOTALL);

    public static void main(String[] args) throws Exception {
        jspPostsCarryTokenAndEscapeOutput();
        scriptSendsTokenAndAvoidsHtmlInjection();
        servletsUseSessionMemberOnly();
        navShowsInboxAndBadge();
        inboxPreparationUsesTheCurrentSession();
        loginStartsSyncWithoutBlocking();
        System.out.println("InboxSourceTest passed; " + GestureCommandsTest.runNode(null, "src/test/js/inbox-preparation.cjs"));
        System.out.println(GestureCommandsTest.runNode(null, "src/test/js/inbox-push.cjs"));
        System.out.println(GestureCommandsTest.runNode(null, "src/test/js/poster-links.cjs"));
        System.out.println(GestureCommandsTest.runNode(null, "src/test/js/school-recheck.cjs"));
        System.out.println(GestureCommandsTest.runNode(null, "src/test/js/planning-kit.cjs"));
        System.out.println(GestureCommandsTest.runNode(null, "src/test/js/workspace-commands.cjs"));
    }

    private static void jspPostsCarryTokenAndEscapeOutput() throws IOException {
        String jsp = read(WEBAPP.resolve("WEB-INF/views/inbox.jsp"));
        Matcher m = FORM.matcher(jsp);
        int posts = 0;
        while (m.find()) {
            if (m.group(1).contains("id=\"inboxPreparationPlanForm\"")) {
                check(m.group(1).contains("method=\"get\""), "preparation estimate is read only");
                continue;
            }
            check(m.group(1).toLowerCase().contains("method=\"post\""), "inbox.jsp state-changing forms are POST");
            check(m.group(2).contains("name=\"_csrf\" value=\"<%= H.e(csrfToken) %>\""), "inbox form carries _csrf");
            posts++;
        }
        check(posts == 2, "read and read-all forms, found " + posts);
        // Every expression that prints stored or request text goes through H.e; the rest are numbers/booleans/fixed.
        Matcher e = EXPR.matcher(jsp);
        while (e.find()) {
            String expr = e.group(1).trim();
            boolean safe = expr.startsWith("H.e(") || expr.equals("ctx") || expr.equals("unreadCount")
                    || expr.equals("filterValue") || expr.equals("syncRunning") || expr.equals("n.getNotificationId()")
                    || expr.matches("(?s)[A-Za-z.()= 0-9!&|]+\\?\\s*" + LITERAL + "\\s*:\\s*" + LITERAL);
            check(safe, "inbox.jsp unescaped expression: <%= " + expr + " %>");
        }
        check(jsp.contains("H.e(n.getMessage())"), "message is escaped");
        check(jsp.contains("읽지 않음"), "unread is stated in text, not only colour");
    }

    private static void scriptSendsTokenAndAvoidsHtmlInjection() throws IOException {
        String js = read(WEBAPP.resolve("js/inbox.js"));
        check(js.contains("meta[name=\"csrf-token\"]"), "inbox.js reads the csrf-token meta");
        check(js.contains("'X-CSRF-Token': csrfToken"), "inbox.js POST sends X-CSRF-Token");
        check(js.contains("method: 'POST'"), "inbox.js posts state changes");
        check(!js.contains("innerHTML") && !js.contains("insertAdjacentHTML") && !js.contains("document.write"),
                "inbox.js builds DOM with textContent only");
        check(!js.contains("memberId"), "inbox.js never sends a member id");
    }

    private static void servletsUseSessionMemberOnly() throws IOException {
        for (String name : new String[] {"InboxServlet", "InboxApiServlet"}) {
            String src = read(JAVA.resolve("controller/" + name + ".java"));
            check(src.contains("Web.member(req)") && src.contains("member.getMemberId()"), name + " uses the session member");
            check(!Pattern.compile("param\\w*\\(req, \"member", Pattern.CASE_INSENSITIVE).matcher(src).find()
                    && !src.contains("getParameter(\"member"), name + " never reads a member id from the request");
            check(!src.contains("inbox().sync(") && !src.contains("inbox.sync("), name + " never runs a backend sync on the request thread");
            check(!src.contains("doGet(req, resp)") && !src.contains("doPost(req, resp)"), name + " keeps GET and POST apart");
        }
        String api = read(JAVA.resolve("controller/InboxApiServlet.java"));
        check(api.contains("@WebServlet(\"/api/inbox\")"), "API sits under /api/* (LoginFilter, CSRF JSON errors)");
        String page = read(JAVA.resolve("controller/InboxServlet.java"));
        check(page.contains("scheduler().request(memberId)"), "opening the inbox requests a throttled sync");
    }

    private static void inboxPreparationUsesTheCurrentSession() throws IOException {
        String jsp = read(WEBAPP.resolve("WEB-INF/views/inbox.jsp"));
        check(jsp.contains("/api/preparation") && jsp.contains("InboxView.preparation(n, preparationSnapshots)"), "inbox uses server-generated prepare metadata");
        check(jsp.contains("id=\"inboxPreparationStatus\" role=\"status\""), "accessible preparation status");
        String js = read(WEBAPP.resolve("js/inbox.js"));
        check(js.contains("postAction(preparationApi, { opportunityId:") && !js.contains("userRef"),
                "preparation uses shared CSRF POST and sends only opportunity data");
        String details = read(WEBAPP.resolve("js/inbox-preparation.js"));
        check(details.contains("request('checklist'") && details.contains("request('plan'")
                && !details.contains("innerHTML") && !details.contains("userRef"), "read-only backends and escaped rendering");
        String servlet = read(JAVA.resolve("controller/PreparationApiServlet.java"));
        check(servlet.contains("Web.member(req)") && servlet.contains("preparation.submit(memberId, opportunityId, revision)"),
                "server derives owner and request id");
    }

    private static void navShowsInboxAndBadge() throws IOException {
        String nav = read(WEBAPP.resolve("WEB-INF/views/common/nav.jspf"));
        check(nav.contains("<%= ctx %>/inbox\""), "nav links the inbox");
        check(nav.contains("id=\"inboxBadge\"") && nav.contains("/api/inbox?view=count"), "nav has the unread badge");
        check(nav.contains("/js/inbox.js"), "nav loads the badge script");
        check(nav.contains("method=\"post\" action=\"<%= ctx %>/logout\""), "logout stays a POST form");
    }

    private static void loginStartsSyncWithoutBlocking() throws IOException {
        String login = read(JAVA.resolve("controller/LoginServlet.java"));
        int session = login.indexOf("setAttribute(Web.LOGIN_MEMBER, member)");
        int sync = login.indexOf("InboxRuntime.afterLogin(member.getMemberId())");
        check(session > 0 && sync > session, "login requests the inbox sync after the session is set");
        String runtime = read(JAVA.resolve("extension/opportunity/InboxRuntime.java"));
        Matcher after = Pattern.compile("void afterLogin\\(long memberId\\) \\{(.*?)\\n    }", Pattern.DOTALL).matcher(runtime);
        check(after.find() && after.group(1).contains("catch (RuntimeException | LinkageError"), "afterLogin never throws");
        check(after.group(1).contains("scheduler.request("), "afterLogin only schedules");
    }

    private static String read(Path p) throws IOException {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}

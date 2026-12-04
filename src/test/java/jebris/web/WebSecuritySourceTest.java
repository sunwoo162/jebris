package jebris.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * JSP·JS·서블릿 원본을 읽어 P2-G 배선이 빠지지 않았는지 검사한다 (Tomcat 없이 도는 회귀 테스트).
 * tools/run-tests는 저장소 루트에서 실행한다.
 */
public final class WebSecuritySourceTest {
    private static final Path WEBAPP = Paths.get("src/main/webapp");
    private static final Path JAVA = Paths.get("src/main/java/jebris");
    private static final Pattern FORM = Pattern.compile("<form\\b((?:<%.*?%>|[^>])*)>(.*?)</form>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    public static void main(String[] args) throws IOException {
        int forms = everyPostFormCarriesToken();
        headExposesTokenForScripts();
        logoutIsPostOnly();
        chatFetchSendsTokenAndRequestId();
        filtersAndServletsAreWired();
        System.out.println("WebSecuritySourceTest passed (" + forms + " POST forms)");
    }

    private static int everyPostFormCarriesToken() throws IOException {
        int count = 0;
        for (Path p : files(WEBAPP, ".jsp", ".jspf")) {
            String src = read(p);
            Matcher m = FORM.matcher(src);
            while (m.find()) {
                String attrs = m.group(1).toLowerCase(Locale.ROOT);
                if (!attrs.matches("(?s).*method\\s*=\\s*\"post\".*")) {
                    continue;
                }
                count++;
                check(m.group(2).contains("name=\"_csrf\""), p + ": POST form without _csrf field: <form" + m.group(1) + ">");
            }
        }
        check(count >= 10, "expected all POST forms to be scanned, found " + count);
        return count;
    }

    private static void headExposesTokenForScripts() throws IOException {
        String head = read(WEBAPP.resolve("WEB-INF/views/common/head.jspf"));
        check(head.contains("name=\"csrf-token\""), "head.jspf must expose csrf-token meta for fetch calls");
        check(head.contains("Web.csrfToken("), "head.jspf must create the session token when rendering");
    }

    private static void logoutIsPostOnly() throws IOException {
        String logout = read(JAVA.resolve("controller/LogoutServlet.java"));
        Matcher doGet = Pattern.compile("void doGet\\([^)]*\\)[^{]*\\{(.*?)\\n    }", Pattern.DOTALL).matcher(logout);
        if (doGet.find()) {
            String body = doGet.group(1);
            check(!body.contains("doPost(") && !body.contains("invalidate("), "GET /logout must not log out");
            check(body.contains("SC_METHOD_NOT_ALLOWED"), "GET /logout must answer 405");
        }
        for (Path p : files(WEBAPP, ".jsp", ".jspf", ".js")) {
            String src = read(p);
            check(!Pattern.compile("href\\s*=\\s*\"[^\"]*/logout", Pattern.CASE_INSENSITIVE).matcher(src).find(),
                    p + ": logout must be a POST form, not a link");
            check(!src.contains("location.href = ctx + '/logout'"), p + ": logout must not be a GET navigation");
        }
    }

    private static void chatFetchSendsTokenAndRequestId() throws IOException {
        String js = read(WEBAPP.resolve("js/jarvis.js"));
        int chat = js.indexOf("'/api/chat'");
        check(chat > 0, "jarvis.js calls /api/chat");
        check(js.contains("'X-CSRF-Token'"), "jarvis.js sends X-CSRF-Token");
        check(js.contains("'X-Request-Id'"), "jarvis.js sends X-Request-Id");
        check(js.contains("meta[name=\"csrf-token\"]"), "jarvis.js reads the csrf-token meta");
        for (Path p : files(WEBAPP.resolve("js"), ".js")) {
            String src = read(p);
            Matcher m = Pattern.compile("method:\\s*'(POST|PUT|PATCH|DELETE)'").matcher(src);
            while (m.find()) {
                check(src.contains("'X-CSRF-Token'"), p + ": state-changing fetch without X-CSRF-Token");
            }
        }
    }

    private static void filtersAndServletsAreWired() throws IOException {
        String filter = read(JAVA.resolve("filter/CsrfFilter.java"));
        check(filter.contains("@WebFilter(\"/*\")"), "CsrfFilter covers every path");
        check(filter.contains("CsrfTokens.matches("), "CsrfFilter uses constant-time compare");
        check(filter.contains("SC_FORBIDDEN"), "CsrfFilter answers 403");
        String login = read(JAVA.resolve("controller/LoginServlet.java"));
        check(login.contains("isBlocked(") && login.contains("recordFailure(") && login.contains("recordSuccess("),
                "LoginServlet uses LoginAttemptLimiter");
        String chat = read(JAVA.resolve("controller/ChatApiServlet.java"));
        check(chat.contains("X-Request-Id") && chat.contains(".execute("), "ChatApiServlet uses IdempotencyCache");
        check(chat.contains("+ sessionKey") && chat.contains("wantVoice, sessionKey"), "chat confirmation and reply fingerprint bind server session");
    }

    private static List<Path> files(Path root, String... suffixes) throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> Stream.of(suffixes).anyMatch(x -> p.toString().endsWith(x)))
                    .sorted()
                    .collect(Collectors.toList());
        }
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

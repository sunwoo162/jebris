package jebris.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 아침 브리핑 배선 검사 (F-17). Tomcat 없이 원본을 읽는다.
 *  - 브리핑 경로(service/Briefing*, controller/Briefing*, briefing*.jsp, briefing*.js)는 대화 모델 클라이언트를
 *    부르지 않는다: AI 0회 (ADR-014). 음성 합성(supertonic)만 {@code JebService::speak}로 받는다.
 *  - POST는 CSRF, 회원 id는 세션, 출력은 이스케이프·textContent, 자동 재생 없음.
 */
public final class BriefingSourceTest {
    private static final Path WEBAPP = Paths.get("src/main/webapp");
    private static final Path JAVA = Paths.get("src/main/java/jebris");
    private static final Pattern FORM = Pattern.compile("<form\\b((?:<%.*?%>|[^>])*)>(.*?)</form>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern EXPR = Pattern.compile("<%=(.*?)%>", Pattern.DOTALL);
    private static final String LITERAL = "\"(?:[^\"\\\\]|\\\\.)*\"";

    /** 대화 모델(flash-next)로 가는 길. 브리핑 경로 코드에 하나라도 있으면 실패한다. */
    static final Pattern CHAT_MODEL = Pattern.compile(
            "\\.chat\\s*\\(|::chat\\b|AssistantService|PromptBuilder|chatModel|flash-next|chat/completions"
                    + "|/api/chat|jeb\\.chatModel|OpportunityExtensionClient");

    public static void main(String[] args) throws IOException {
        detectorCatchesChatCalls();
        int scanned = briefingPathNeverCallsChatModel();
        servletsUseSessionMemberAndGateSpeech();
        jspPostsCarryTokenAndEscapeOutput();
        scriptSendsTokenNeverAutoplaysAndAvoidsHtml();
        wiredIntoMainAndNav();
        System.out.println("BriefingSourceTest passed (" + scanned + " briefing files scanned)");
    }

    /** The guard itself must flag the ways the chat client could be reached. */
    private static void detectorCatchesChatCalls() {
        for (String bad : new String[] {"jeb.chat(messages, 200)", "new AssistantService()", "JebService::chat",
                "PromptBuilder.build(x)", "fetch(ctx + '/api/chat'", "\"model\", \"flash-next\""}) {
            check(CHAT_MODEL.matcher(bad).find(), "detector misses: " + bad);
        }
        check(!CHAT_MODEL.matcher(code("new JebService()::speak // 대화(.chat()) 없음")).find(),
                "comments are ignored, speak is allowed");
    }

    private static int briefingPathNeverCallsChatModel() throws IOException {
        List<Path> files = new ArrayList<>();
        files.addAll(glob(JAVA.resolve("service"), "Briefing*.java"));
        files.addAll(glob(JAVA.resolve("controller"), "Briefing*.java"));
        files.addAll(glob(WEBAPP.resolve("WEB-INF/views"), "briefing*.jsp"));
        files.addAll(glob(WEBAPP.resolve("js"), "briefing*.js"));
        check(files.size() >= 8, "expected the briefing files, found " + files);
        for (Path p : files) {
            String src = code(read(p));
            Matcher m = CHAT_MODEL.matcher(src);
            if (m.find()) {
                throw new AssertionError(p + " references the chat model client: " + m.group());
            }
            if (src.contains("JebService")) {
                String rest = src.replace("import jebris.service.JebService;", "")
                        .replace("new JebService()::speak", "");
                check(!rest.contains("JebService"), p + " may only use JebService::speak");
            }
        }
        return files.size();
    }

    private static void servletsUseSessionMemberAndGateSpeech() throws IOException {
        for (String name : new String[] {"BriefingServlet", "BriefingApiServlet"}) {
            String src = read(JAVA.resolve("controller/" + name + ".java"));
            check(src.contains("Web.member(req)") && src.contains("member.getMemberId()"), name + " uses the session member");
            check(!Pattern.compile("param\\w*\\(req, \"member", Pattern.CASE_INSENSITIVE).matcher(src).find()
                    && !src.contains("getParameter(\"member"), name + " never reads a member id from the request");
            check(!src.contains("doGet(req, resp)") && !src.contains("doPost(req, resp)"), name + " keeps GET and POST apart");
        }
        String api = read(JAVA.resolve("controller/BriefingApiServlet.java"));
        check(api.contains("@WebServlet(\"/api/briefing\")"), "API under /api/* (LoginFilter, CSRF JSON errors)");
        int post = api.indexOf("void doPost(");
        int speak = api.indexOf("speech.speak(");
        check(post > 0 && speak > post && api.indexOf("speech.speak(", speak + 1) < 0,
                "speech is synthesised only in POST (CSRF), once");
        check(api.substring(api.indexOf("void doGet("), post).indexOf("speech.") < 0, "GET never synthesises speech");
        String page = read(JAVA.resolve("controller/BriefingServlet.java"));
        check(page.contains("@WebServlet(\"/briefing\")"), "page servlet");
        check(page.contains("interests.updateSettings(memberId"), "settings saved for the session member");
        check(!page.contains("speech") && !page.contains("JebService"), "the page servlet never calls TTS");
        String speech = read(JAVA.resolve("service/BriefingSpeech.java"));
        int gate = speech.indexOf("if (gate != Gate.ALLOWED) return");
        int call = speech.indexOf("tts.speak(");
        check(gate > 0 && call > gate, "TTS is called only after the opt-in/quiet gate");
    }

    private static void jspPostsCarryTokenAndEscapeOutput() throws IOException {
        String jsp = read(WEBAPP.resolve("WEB-INF/views/briefing.jsp"));
        Matcher m = FORM.matcher(jsp);
        int posts = 0;
        while (m.find()) {
            check(m.group(1).toLowerCase().contains("method=\"post\""), "briefing.jsp forms are POST");
            check(m.group(2).contains("name=\"_csrf\" value=\"<%= H.e(csrfToken) %>\""), "form carries _csrf");
            check(!m.group(2).contains("memberId"), "form never sends a member id");
            posts++;
        }
        check(posts == 1, "one settings form, found " + posts);
        Matcher e = EXPR.matcher(jsp);
        while (e.find()) {
            String expr = e.group(1).trim();
            boolean safe = expr.startsWith("H.e(") || expr.equals("ctx") || expr.equals("canSpeak")
                    || expr.matches("(?s)[A-Za-z.()= 0-9!&|]+\\?\\s*" + LITERAL + "\\s*:\\s*" + LITERAL);
            check(safe, "briefing.jsp unescaped expression: <%= " + expr + " %>");
        }
        for (String field : new String[] {"briefingOn", "briefingTime", "quietOn", "quietStart", "quietEnd", "voiceOn"}) {
            check(jsp.contains("name=\"" + field + "\""), "settings field " + field);
        }
        check(jsp.contains("type=\"time\""), "native time inputs");
        check(jsp.contains("aria-live=\"polite\""), "summary is announced politely");
        check(!jsp.toLowerCase().contains("autoplay") && !jsp.contains("<audio"), "no audio element, no autoplay");
    }

    private static void scriptSendsTokenNeverAutoplaysAndAvoidsHtml() throws IOException {
        String js = code(read(WEBAPP.resolve("js/briefing.js")));
        check(js.contains("meta[name=\"csrf-token\"]") && js.contains("'X-CSRF-Token': csrfToken"), "POST sends X-CSRF-Token");
        check(js.contains("action: 'speak'"), "speech is a POST action");
        check(!js.contains("innerHTML") && !js.contains("insertAdjacentHTML") && !js.contains("document.write"),
                "textContent only");
        check(!js.contains("memberId"), "never sends a member id");
        check(!js.contains("autoplay") && !js.contains("speechSynthesis"), "no autoplay, no browser TTS");
        // speak()는 버튼 클릭으로만 시작한다: 정의 1곳 + 클릭 연결 1곳 말고는 부르지 않는다.
        Matcher calls = Pattern.compile("\\bspeak\\b(?!')").matcher(js);
        int refs = 0;
        while (calls.find()) refs++;
        check(refs == 2 && js.contains("addEventListener('click', speak)"), "speak only from a click, refs=" + refs);
        check(count(js, ".play()") == 1, "one play() call, inside the click path");
    }

    private static void wiredIntoMainAndNav() throws IOException {
        String main = read(WEBAPP.resolve("WEB-INF/views/main.jsp"));
        check(main.contains("/js/briefing.js") && main.contains("id=\"briefingCard\"") && main.contains("data-load=\"1\""),
                "main screen shows today's briefing card");
        String nav = read(WEBAPP.resolve("WEB-INF/views/common/nav.jspf"));
        check(nav.contains("<%= ctx %>/briefing\""), "nav links the briefing page");
    }

    // ---------- helpers ----------

    /** Drops comments (Java/JS block and line, JSP and HTML) so documentation may name what code must not call. */
    static String code(String src) {
        return src.replaceAll("(?s)<%--.*?--%>", "")
                .replaceAll("(?s)<!--.*?-->", "")
                .replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)(^|[^:'\"])//[^\\n]*", "$1");
    }

    private static List<Path> glob(Path dir, String pattern) throws IOException {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, pattern)) {
            for (Path p : ds) out.add(p);
        }
        return out;
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) n++;
        return n;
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

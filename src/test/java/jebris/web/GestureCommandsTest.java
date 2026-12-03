package jebris.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F-16 박수·제스처 → 명령 연결 회귀 테스트 (브라우저·카메라·마이크 없이).
 * 1) 원본 검사: main.jsp 로딩 순서, jarvis.js 연결, 저장소 try/catch, 기존 제스처 유지.
 * 2) 로직 검사: commands-core.js 를 Node로 실행해 디바운스·확인·취소·되돌리기를 가짜 시계로 확인.
 *    Node가 없으면 2)는 건너뛴다 (JEBRIS_REQUIRE_NODE=1 이면 실패로 본다).
 * tools/run-tests는 저장소 루트에서 실행한다.
 */
public final class GestureCommandsTest {
    private static final Path WEBAPP = Paths.get("src/main/webapp");
    private static final Path CORE = WEBAPP.resolve("js/commands-core.js");

    public static void main(String[] args) throws Exception {
        mainPageLoadsCommandsBeforeJarvis();
        jarvisRoutesInputsThroughCommands();
        commandsModuleIsSafe();
        existingGesturesAreKept();
        String logic = coreLogicUnderNode();
        String comparison = runNode(null, "src/test/js/comparison-input.cjs");
        System.out.println("GestureCommandsTest passed (" + logic + "; " + comparison + ")");
    }

    private static void mainPageLoadsCommandsBeforeJarvis() throws IOException {
        String jsp = read(WEBAPP.resolve("WEB-INF/views/main.jsp"));
        int core = jsp.indexOf("/js/commands-core.js\" defer");
        int cmds = jsp.indexOf("/js/commands.js\" defer");
        int jarvis = jsp.indexOf("/js/jarvis.js\" defer");
        check(core > 0 && cmds > 0 && jarvis > 0, "main.jsp loads commands-core.js, commands.js and jarvis.js with defer");
        check(core < cmds && cmds < jarvis, "main.jsp order: commands-core.js < commands.js < jarvis.js");
        for (String js : new String[] {"clap.js", "gestures.js", "holo.js", "vision.js"}) {
            check(jsp.contains("/js/" + js + "\""), "main.jsp still loads " + js);
        }
    }

    private static void jarvisRoutesInputsThroughCommands() throws IOException {
        String js = read(WEBAPP.resolve("js/jarvis.js"));
        check(js.contains("JebrisCommands.input('clap:double'"), "clap sound double → JebrisCommands");
        check(js.contains("cmds.input('gesture:' + d.id"), "gesture events → JebrisCommands");
        check(js.contains("d.id === 'double_clap' && !triggerUses('motion')"), "motion clap still follows 호출 방식");
        for (String name : new String[] {"summon", "stop", "cancel"}) {
            check(js.contains("cmds.handle('" + name + "'"), "jarvis.js handles command " + name);
        }
        check(js.contains("var GESTURE_ACTIONS"), "GESTURE_ACTIONS fallback kept");
        check(js.contains("else summon('sound')"), "clap works without commands.js");
    }

    private static void commandsModuleIsSafe() throws IOException {
        String wrapper = read(WEBAPP.resolve("js/commands.js"));
        String core = read(CORE);
        check(wrapper.contains("new CustomEvent('jebris:command'"), "commands.js dispatches jebris:command");
        check(wrapper.contains("e.key === 'Escape'"), "Esc cancels");
        check(wrapper.contains("'aria-live', 'polite'"), "recognition indicator is announced");
        int uses = count(wrapper, "localStorage.");
        int guarded = 0;
        for (Matcher g = Pattern.compile("try \\{[^}\\n]*localStorage\\.").matcher(wrapper); g.find(); ) {
            guarded++;
        }
        check(uses == 2 && guarded == uses, "every localStorage call in commands.js is inside try/catch");
        for (String src : new String[] {wrapper, core}) {
            check(!src.contains("getUserMedia") && !src.contains("fetch("), "commands*.js must not open devices or network");
            check(!Pattern.compile("https?://").matcher(src).find(), "commands*.js must not load external URLs");
            check(!src.toLowerCase().contains("approve"), "no gesture command may approve (REQ-JEB-023)");
        }
        check(!core.contains("document.") && !core.contains("window.addEventListener"), "commands-core.js stays DOM-free");
    }

    private static void existingGesturesAreKept() throws IOException {
        String g = read(WEBAPP.resolve("js/gestures.js"));
        String[] ids = {"double_clap", "wave", "both_hands_up", "hand_up", "hands_together",
            "open_palm", "fist", "v_sign", "point", "thumbs_up"};
        for (String id : ids) {
            check(Pattern.compile("register\\(\\{\\s*id: '" + id + "',").matcher(g).find(), "gestures.js keeps gesture " + id);
        }
        String core = read(CORE);
        for (String id : new String[] {"double_clap", "wave", "open_palm", "both_hands_up", "point", "thumbs_up", "v_sign"}) {
            check(core.contains("'gesture:" + id + "':"), "commands-core.js maps gesture " + id);
        }
        check(Pattern.compile("id: 'both_hands_up'[^\\n]*hold: \\d+").matcher(g).find()
                && Pattern.compile("id: 'point'[^\\n]*hold: \\d+").matcher(g).find(),
                "card navigation gestures fire hold events");
        String clap = read(WEBAPP.resolve("js/clap.js"));
        check(clap.contains("window.JebrisClap = JebrisClap"), "clap.js still exports JebrisClap");
    }

    private static String coreLogicUnderNode() throws Exception {
        String path = CORE.toAbsolutePath().toString().replace("\\", "\\\\").replace("'", "\\'");
        // 브라우저처럼 window 하나만 있는 빈 환경에서 실행한다 (DOM·장치 없음)
        String script = "const sb = {}; sb.window = sb;\n"
                + "require('vm').runInNewContext(require('fs').readFileSync('" + path + "', 'utf8'), sb);\n"
                + "const C = sb.JebrisCommandsCore;\n" + NODE_TEST;
        return runNode(script, "-");
    }

    private static String runNode(String script, String file) throws Exception {
        Process p;
        try {
            p = new ProcessBuilder("node", file).redirectErrorStream(true).start();
        } catch (IOException e) {
            check(!"1".equals(System.getenv("JEBRIS_REQUIRE_NODE")), "node is required but not found");
            System.out.println("[GestureCommandsTest] node not found, skipping commands-core.js logic test");
            return "logic skipped: no node";
        }
        try (OutputStream in = p.getOutputStream()) {
            if (script != null) in.write(script.getBytes(StandardCharsets.UTF_8));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream s = p.getInputStream()) {
            s.transferTo(out);
        }
        check(p.waitFor(60, TimeUnit.SECONDS), "node test timed out");
        String text = out.toString(StandardCharsets.UTF_8).trim();
        check(p.exitValue() == 0 && text.startsWith("ok "), "Node logic test failed:\n" + text);
        return "logic " + text;
    }

    private static final String NODE_TEST = """
        const assert = require('assert');
        let t = 10000;
        const clock = () => t;
        const mk = (o) => C.createDispatcher(Object.assign({ now: clock }, o || {}));
        let n = 0;
        const eq = (a, b, m) => { n++; assert.deepStrictEqual(a, b, m); };

        // 기본 표: 박수 → 호출, 흔들기·Esc → 취소, 엄지척 → 카드 선택, 브이 → 카드 닫기(확인 필요)
        let d = mk();
        eq(d.binding('clap:double'), 'summon', 'clap default');
        eq(d.binding('gesture:double_clap'), 'summon', 'motion clap default');
        eq(d.binding('gesture:wave'), 'cancel', 'wave cancels');
        eq(d.binding('key:Escape'), 'cancel', 'esc cancels');
        eq(C.COMMANDS['card.dismiss'].destructive, true, 'dismiss is destructive');
        let r = d.input('clap:double', { source: 'sound' });
        eq([r.type, r.name, r.source], ['execute', 'summon', 'sound'], 'clap executes summon');

        // 디바운스: 같은 입력 1.5초 안 → 무시, 다른 입력 0.6초 안 → 무시
        t += 500; eq(d.input('clap:double').reason, 'debounce', 'same input debounced');
        t += 1100; r = d.input('clap:double'); eq(r.type, 'execute', 'after debounce ok');
        t += 2000; d.input('gesture:thumbs_up');
        t += 300; eq(d.input('gesture:both_hands_up').reason, 'too-close', 'global gap');
        t += 2000; eq(d.input('gesture:point', { confidence: 0.3 }).reason, 'low-confidence', 'low confidence');
        eq(d.input('gesture:unknown').reason, 'unknown', 'unknown input');

        // 되돌리기: 실행 뒤 4초 안 취소 → undo, 그 뒤엔 일반 취소
        d = mk(); t += 10000;
        r = d.input('gesture:both_hands_up'); eq([r.type, r.name], ['execute', 'card.next'], 'card.next');
        t += 1000; r = d.input('key:Escape'); eq([r.type, r.target], ['undo', 'card.next'], 'esc undoes');
        t += 1000; r = d.input('key:Escape'); eq([r.type, r.name], ['execute', 'cancel'], 'nothing to undo → cancel');
        t += 2000; d.input('gesture:thumbs_up');
        t += 4001; r = d.input('gesture:wave'); eq([r.type, r.name], ['execute', 'cancel'], 'undo window closed');
        t += 2000; d.input('gesture:open_palm');
        t += 500; eq(d.input('key:Escape').type, 'execute', 'stop is not undoable');
        t += 2000; d.input('clap:double'); d.forgetLast();
        t += 500; eq(d.input('key:Escape').type, 'execute', 'forgetLast drops undo');

        // 확인 창: 브이 → 대기, 다른 입력 무시, 같은 입력 다시 → 실행
        d = mk(); t += 10000;
        r = d.input('gesture:v_sign'); eq([r.type, r.name], ['pending', 'card.dismiss'], 'dismiss waits');
        t += 800; eq(d.input('gesture:thumbs_up').reason, 'pending', 'others ignored while pending');
        t += 800; r = d.input('gesture:v_sign'); eq([r.type, r.name], ['confirmed', 'card.dismiss'], 'repeat confirms');
        // 확인 없이 시간이 지나면 만료
        t += 5000; d.input('gesture:v_sign');
        t += 2999; eq(d.tick(), null, 'still pending');
        t += 2; r = d.tick(); eq([r.type, r.name], ['expired', 'card.dismiss'], 'expires');
        eq(d.pending(), null, 'nothing pending after expiry');
        // Esc·흔들기로 대기 취소, [실행] 버튼으로 확정
        t += 5000; d.input('gesture:v_sign');
        t += 500; r = d.input('gesture:wave'); eq([r.type, r.target], ['cancelled', 'card.dismiss'], 'wave cancels pending');
        t += 5000; d.input('gesture:v_sign');
        r = d.confirm(); eq([r.type, r.name, r.source], ['confirmed', 'card.dismiss', 'button'], 'button confirms');
        eq(d.confirm().reason, 'nothing-pending', 'confirm without pending');

        // 끄기: 박수 끄면 박수 무시, 제스처 끄면 대기 중 제스처 명령도 사라짐, Esc는 늘 동작
        d = mk({ enabled: { clap: false } }); t += 10000;
        eq(d.input('clap:double').reason, 'disabled', 'clap disabled');
        eq(d.input('gesture:double_clap').reason, 'disabled', 'motion clap disabled too');
        d.input('gesture:v_sign');
        d.setEnabled('gesture', false);
        eq(d.pending(), null, 'disabling gestures drops pending');
        t += 2000; eq(d.input('gesture:wave').reason, 'disabled', 'gesture disabled');
        eq(d.input('key:Escape').type, 'execute', 'esc always works');
        eq(d.setEnabled('key', false), false, 'key cannot be disabled');

        // 바인딩: 박수 명령은 바꿀 수 있고 Esc 취소는 못 바꿈, 저장값은 검증
        d = mk({ bindings: C.parseBindings('{"clap:double":"stop","key:Escape":"summon","x":"summon","gesture:wave":"rm -rf"}') });
        eq(d.binding('clap:double'), 'stop', 'stored clap binding applied');
        eq(d.binding('key:Escape'), 'cancel', 'esc locked');
        eq(d.binding('gesture:wave'), 'cancel', 'invalid command dropped');
        eq(d.bind('key:Escape', 'summon'), false, 'cannot rebind esc');
        eq(d.bind('gesture:fist', 'summon'), false, 'unknown input');
        eq(d.bind('clap:double', 'none'), true, 'clap can be turned to none');
        t += 10000; eq(d.input('clap:double').reason, 'unbound', 'none = ignored');
        eq(JSON.stringify(C.parseBindings('not json')), '{}', 'garbage storage');
        eq(JSON.stringify(C.parseBindings('null')), '{}', 'null storage');
        console.log('ok ' + n + ' assertions');
        """;

    private static int count(String s, String needle) {
        int c = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + 1)) {
            c++;
        }
        return c;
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

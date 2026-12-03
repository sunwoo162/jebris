package jebris.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jebris.dto.ChatLog;
import jebris.dto.Schedule;

/** P2-F: AI Hub로 나가는 개인 필드를 입력별로 고정한다. 합성 데이터만 쓴다. */
public final class PromptBuilderTest {

    private static final String NAME = "김테스트";
    private static final String TITLE_1 = "합성일정-축구연습";
    private static final String TITLE_2 = "합성일정-치과";
    private static final String MEMO = "합성메모-비밀번호적어둠";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);

    public static void main(String[] args) {
        scheduleRules();
        smallTalkSendsNoPersonalField();
        scheduleQuerySendsTitlesAndTimesOnly();
        scheduleAddStillGetsInstructions();
        memoFlagIsOffAndGatesMemo();
        historyNameIsMasked();
        unrelatedFollowUpKeepsOrdinaryContext();
        placeholderSubstitution();
        System.out.println("PromptBuilderTest passed");
    }

    private static void scheduleRules() {
        String[] positive = {
            "금요일 7시에 축구 추가해줘", "오늘 일정 알려줘", "내일 뭐 있어?", "모레 약속 있나", "이번 주 스케줄 보여줘",
            "이번주 금요일에 뭐 해?", "다음 주 월요일 시험이야", "다음주에 회의 잡아줘", "몇 시에 만나기로 했지?",
            "몇시였지", "치과 언제였지?", "저녁 일곱 시에 운동 등록해줘", "19:30에 알림", "12월 5일에 뭐 있어",
            "15일에 마감이야", "3일 뒤에 발표 기억해줘", "축구 시간 바꿔줘", "치과 예약 취소해줘", "그 일정 삭제해",
            "토요일 계획", "주말에 뭐하지", "오후 3시", "Schedule check"
        };
        for (String s : positive) {
            check(PromptBuilder.isScheduleRelated(s), "should be schedule-related: " + s);
        }
        String[] negative = {
            "안녕, 제브리스", "농담 하나 해줘", "자바 공부 어떻게 해?", "고마워", "다시 말해줘", "1시간만 쉬고 싶어",
            "열심히 할게", "점심 뭐 먹지", "시작해 볼까", "너는 누구야?", "", "   ", null
        };
        for (String s : negative) {
            check(!PromptBuilder.isScheduleRelated(s), "should NOT be schedule-related: " + s);
        }
    }

    private static void smallTalkSendsNoPersonalField() {
        String sent = sentText("안녕, 제브리스");
        check(!sent.contains(NAME), "small talk: real name leaked");
        check(!sent.contains(TITLE_1) && !sent.contains(TITLE_2), "small talk: schedule title leaked");
        check(!sent.contains(MEMO), "small talk: memo leaked");
        check(!sent.contains("2026-12-02(수) 18:00"), "small talk: schedule time leaked");
        check(sent.contains("이번 요청에는 포함하지 않음"), "small talk: model should know schedules are omitted");
        check(sent.contains(PromptBuilder.NAME_TOKEN), "small talk: placeholder instruction missing");
    }

    private static void scheduleQuerySendsTitlesAndTimesOnly() {
        String sent = sentText("내일 일정 뭐 있어?");
        check(sent.contains(TITLE_1) && sent.contains(TITLE_2), "query: titles missing");
        check(sent.contains("2026-12-02(수) 18:00"), "query: time missing");
        check(sent.contains("[완료]") && sent.contains("[예정]"), "query: status missing");
        check(!sent.contains(MEMO) && !sent.contains("메모:"), "query: memo leaked");
        check(!sent.contains(NAME), "query: real name leaked");

        String empty = systemOf(PromptBuilder.buildMessages(NAME, NOW, "내일 일정 뭐 있어?", List.of(), List.of()));
        check(empty.contains("등록된 일정 없음"), "query with no schedules: should say none");
    }

    private static void scheduleAddStillGetsInstructions() {
        List<Map<String, Object>> msgs = PromptBuilder.buildMessages(NAME, NOW, "금요일 7시에 축구 추가해줘",
                List.of(), schedules());
        String system = systemOf(msgs);
        check(system.contains("add_schedule") && system.contains("start_at"), "add: JSON format missing");
        check(system.contains("2026-12-01(화) 10:00"), "add: current time missing");
        check(msgs.size() == 2, "add: system + user expected");
        check("금요일 7시에 축구 추가해줘".equals(msgs.get(1).get("content")), "add: user text must be sent as-is");
        // 일정과 무관해도 JSON 형식·현재 시각은 항상 들어간다 (일정 등록은 목록 없이도 동작).
        String chat = systemOf(PromptBuilder.buildMessages(NAME, NOW, "안녕", List.of(), schedules()));
        check(chat.contains("add_schedule") && chat.contains("2026-12-01(화) 10:00"), "chat: format/time missing");
    }

    private static void memoFlagIsOffAndGatesMemo() {
        check(!PromptBuilder.INCLUDE_SCHEDULE_MEMO, "memo flag must default to false");
        String withMemo = PromptBuilder.systemPrompt(NOW, schedules(), true);
        check(withMemo.contains(MEMO), "memo flag on: memo expected");
        String withoutMemo = PromptBuilder.systemPrompt(NOW, schedules(), false);
        check(!withoutMemo.contains(MEMO), "memo flag off: memo leaked");
    }

    private static void historyNameIsMasked() {
        ChatLog log = new ChatLog();
        log.setIntent("chat");
        log.setQuestion("안녕");
        log.setAnswer("안녕하세요, " + NAME + "님. 무엇을 도와드릴까요?");
        List<Map<String, Object>> msgs = PromptBuilder.buildMessages(NAME, NOW, "고마워", List.of(log), schedules());
        check(msgs.size() == 4, "history: 4 messages expected");
        String all = joined(msgs);
        check(!all.contains(NAME), "history: real name leaked");
        check(("안녕하세요, " + PromptBuilder.NAME_TOKEN + "님. 무엇을 도와드릴까요?").equals(msgs.get(2).get("content")),
                "history: name should become placeholder");
        // 한 글자 이름은 '이름+님'만 가린다.
        check(("{{NAME}}님, 윤기 나는 구두").equals(PromptBuilder.maskName("윤님, 윤기 나는 구두", "윤")), "mask 1-char exact");
    }

    private static void unrelatedFollowUpKeepsOrdinaryContext() {
        ChatLog first = historyTurn(null, "고양이는 왜 자주 자?", "활동에 필요한 에너지를 아껴요.");
        ChatLog schedule = historyTurn("query_schedule", "오늘 일정 알려줘", "합성 이전 제목 A");
        ChatLog labeledChat = historyTurn("chat", "내일 일정도 알려줘", "합성 이전 제목 B");
        ChatLog last = historyTurn("chat", "그럼 잠과 사냥이 관련 있어?", "쉴 때 힘을 비축해요.");
        List<ChatLog> history = List.of(first, schedule, labeledChat, last);
        String followUp = "그거 다시 설명해줘";

        List<Map<String, Object>> messages = PromptBuilder.buildMessages(NAME, NOW, followUp, history, schedules());
        check(messages.subList(1, messages.size()).equals(List.of(
                Map.of("role", "user", "content", first.getQuestion()),
                Map.of("role", "assistant", "content", first.getAnswer()),
                Map.of("role", "user", "content", last.getQuestion()),
                Map.of("role", "assistant", "content", last.getAnswer()),
                Map.of("role", "user", "content", followUp))),
                "follow-up should keep the ordinary turns in order without either schedule pair");
        check(!systemOf(messages).contains(TITLE_1), "follow-up: current schedule title leaked");

        String query = joined(PromptBuilder.buildMessages(NAME, NOW, "내일 일정 뭐 있어?", history, schedules()));
        check(query.contains(TITLE_1) && query.contains("합성 이전 제목 A") && query.contains("합성 이전 제목 B"),
                "query: schedule context lost");
        check(!query.contains(MEMO), "query: schedule memo leaked");
    }

    private static ChatLog historyTurn(String intent, String question, String answer) {
        ChatLog log = new ChatLog();
        log.setIntent(intent);
        log.setQuestion(question);
        log.setAnswer(answer);
        return log;
    }

    private static void placeholderSubstitution() {
        check((NAME + "님, 안녕하세요.").equals(PromptBuilder.fillName("{{NAME}}님, 안녕하세요.", NAME)), "fill basic");
        check((NAME + "님 " + NAME + "님").equals(PromptBuilder.fillName("{{NAME}}님 {{NAME}}님", NAME)), "fill twice");
        // 정확한 토큰만 바꾼다.
        String near = "{{ NAME }} {{name}} {NAME} {{NAME} $1 \\";
        check(near.equals(PromptBuilder.fillName(near, NAME)), "fill must only replace exact token");
        // 이름에 정규식 특수문자·토큰이 들어 있어도 문자 그대로, 한 번만 치환한다.
        check("$1\\{{NAME}}님".equals(PromptBuilder.fillName("{{NAME}}님", "$1\\{{NAME}}")), "fill literal/single pass");
        check("사용자님".equals(PromptBuilder.fillName("{{NAME}}님", null)), "fill fallback null");
        check("사용자님".equals(PromptBuilder.fillName("{{NAME}}님", "  ")), "fill fallback blank");
        check(PromptBuilder.fillName(null, NAME) == null, "fill null answer");
    }

    private static List<Schedule> schedules() {
        Schedule a = new Schedule();
        a.setTitle(TITLE_1);
        a.setStartAt(LocalDateTime.of(2026, 12, 2, 18, 0));
        a.setMemo(MEMO);
        a.setStatus("PLANNED");
        Schedule b = new Schedule();
        b.setTitle(TITLE_2);
        b.setStartAt(LocalDateTime.of(2026, 12, 1, 9, 0));
        b.setStatus("DONE");
        return List.of(a, b);
    }

    private static String sentText(String text) {
        ChatLog log = new ChatLog();
        log.setIntent("chat");
        log.setQuestion("이전 질문");
        log.setAnswer(NAME + "님, 반가워요.");
        return joined(PromptBuilder.buildMessages(NAME, NOW, text, List.of(log), schedules()));
    }

    private static String systemOf(List<Map<String, Object>> msgs) {
        check("system".equals(msgs.get(0).get("role")), "first message must be system");
        return (String) msgs.get(0).get("content");
    }

    private static String joined(List<Map<String, Object>> msgs) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> m : msgs) {
            sb.append(m.get("content")).append('\n');
        }
        return sb.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

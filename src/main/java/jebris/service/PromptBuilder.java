package jebris.service;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import jebris.dto.ChatLog;
import jebris.dto.Schedule;

/**
 * flash-next(학교 AI Hub, 외부)로 보내는 메시지를 만든다. DB·네트워크를 쓰지 않는 순수 클래스다.
 *
 * 개인정보 최소화 원칙 (P2-F):
 * - 회원 실명은 보내지 않는다. 모델은 {@link #NAME_TOKEN}으로 호칭하고, 서버가 답변에서 실명으로 바꾼다.
 * - 일정 목록은 사용자 발화가 일정 관련일 때만 보낸다 ({@link #isScheduleRelated}).
 * - 일정 무관 요청에는 과거 질문이 일정 관련인 대화 턴을 보내지 않는다.
 * - 일정 메모는 보내지 않는다 ({@link #INCLUDE_SCHEDULE_MEMO}).
 * AI Hub의 데이터 보관·학습 정책이 확인되지 않았기 때문이다.
 */
public final class PromptBuilder {

    /** 모델이 사용자를 부를 때 쓰는 자리표시자. 서버는 이 문자열과 정확히 같은 부분만 실명으로 바꾼다. */
    public static final String NAME_TOKEN = "{{NAME}}";

    /**
     * 일정 메모를 프롬프트에 넣을지 여부. 아직 사용자 동의 설정이 없으므로 false로 둔다.
     * 사용자별 "메모도 AI에 보내기" 설정이 생기면 그 값으로 바꾼다.
     */
    public static final boolean INCLUDE_SCHEDULE_MEMO = false;

    /**
     * 일정 조회 범위(오늘부터 N일). "다음 주 금요일"처럼 최대 13일 뒤를 가리키는 표현을 그대로 처리하려면
     * 14일이 필요하다. 표현마다 범위를 좁히는 규칙은 오분류 시 일정이 없다고 잘못 답할 위험이 커서 두지 않는다.
     */
    public static final int SCHEDULE_DAYS = 14;

    static final DateTimeFormatter PROMPT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd(E) HH:mm", Locale.KOREAN);

    /** 실명이 비었을 때 호칭 대체어 */
    static final String NAME_FALLBACK = "사용자";

    /**
     * 일정 관련 발화 판단 규칙. 이 목록 하나만 고친다.
     * 공백이 들어간 낱말은 띄어쓰기 유무와 상관없이 맞는다 ("이번 주" = "이번주").
     * 오탐(잡담인데 일정을 보냄)은 기능에는 안전하고, 미탐(일정 질문인데 안 보냄)은 오답을 낳으므로 넓게 잡는다.
     */
    static final List<String> SCHEDULE_KEYWORDS = List.of(
            // 명사
            "일정", "약속", "스케줄", "schedule", "계획", "예약", "미팅", "회의", "수업", "시험", "마감",
            "캘린더", "달력", "할 일", "할일",
            // 날짜 표현
            "오늘", "내일", "모레", "글피", "어제", "이번 주", "다음 주", "지난 주", "다다음 주", "주말", "평일",
            "이번 달", "다음 달", "요일",
            // 시각 표현
            "몇 시", "언제", "오전", "오후", "정오", "자정",
            // 동작
            "추가", "등록", "잡아", "기억해", "바꿔", "변경", "옮겨", "미뤄", "당겨", "취소", "삭제", "지워");

    /** 낱말로 잡기 어려운 숫자·시각 표현 */
    static final List<String> SCHEDULE_REGEXES = List.of(
            "\\d{1,2}\\s*시(?!간)",                                         // 7시, 19 시 (1시간 제외)
            "(한|두|세|네|다섯|여섯|일곱|여덟|아홉|열|열한|열두)\\s*시(?![간작])", // 일곱 시 (다시·시작 제외)
            "\\d{1,2}\\s*:\\s*\\d{2}",                                       // 19:30
            "\\d{1,2}\\s*월\\s*\\d{1,2}\\s*일",                              // 12월 5일
            "\\d{1,2}\\s*일\\s*(에|날|엔|까지|부터)",                         // 15일에
            "\\d+\\s*(일|주일?|달|개월)\\s*(뒤|후|전)");                       // 3일 뒤

    private static final List<Pattern> SCHEDULE_RULES = compileRules();

    private PromptBuilder() {
    }

    private static List<Pattern> compileRules() {
        List<Pattern> rules = new ArrayList<>();
        for (String k : SCHEDULE_KEYWORDS) {
            String[] parts = k.split(" ");
            StringBuilder re = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    re.append("\\s*");
                }
                re.append(Pattern.quote(parts[i]));
            }
            rules.add(Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE));
        }
        for (String r : SCHEDULE_REGEXES) {
            rules.add(Pattern.compile(r));
        }
        return Collections.unmodifiableList(rules);
    }

    /** 사용자 발화에 일정 목록이 필요한지 규칙으로 판단한다. */
    public static boolean isScheduleRelated(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern p : SCHEDULE_RULES) {
            if (p.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * flash-next로 보낼 메시지 전체를 만든다.
     * schedules는 일정 관련 발화일 때만 프롬프트에 들어간다. 호출자가 실수로 넘겨도 여기서 한 번 더 거른다.
     * 일정 무관 발화는 과거 질문도 같은 규칙으로 분류해 일정 관련 질문과 답변을 함께 제외한다.
     * memberName은 보내지 않고, 이전 답변에 들어간 실명을 자리표시자로 되돌리는 데만 쓴다.
     */
    public static List<Map<String, Object>> buildMessages(String memberName, LocalDateTime now, String text,
            List<ChatLog> history, List<Schedule> schedules) {
        return buildMessages(memberName, now, text, history, schedules, List.of());
    }

    static List<Map<String, Object>> buildMessages(String memberName, LocalDateTime now, String text,
            List<ChatLog> history, List<Schedule> schedules, List<String> localTitles) {
        List<Schedule> included = isScheduleRelated(text) ? (schedules == null ? List.of() : schedules) : null;
        List<String> titleMatches = included == null ? localTitles.stream()
                .filter(title -> title != null && !title.isBlank())
                .map(title -> normalized(title.strip()))
                .distinct()
                .toList() : List.of();
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(message("system", systemPrompt(now, included, INCLUDE_SCHEDULE_MEMO)));
        if (history != null) {
            for (ChatLog c : history) {
                if (included == null && (isScheduleRelated(c.getQuestion()) || containsTitle(c.getAnswer(), titleMatches))) {
                    continue;
                }
                messages.add(message("user", maskName(c.getQuestion(), memberName)));
                messages.add(message("assistant", maskName(c.getAnswer(), memberName)));
            }
        }
        messages.add(message("user", text));
        return messages;
    }

    private static boolean containsTitle(String answer, List<String> titles) {
        if (answer == null || titles.isEmpty()) {
            return false;
        }
        String normalizedAnswer = normalized(answer);
        return titles.stream().anyMatch(normalizedAnswer::contains);
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /**
     * 시스템 프롬프트. 회원 정보를 인자로 받지 않으므로 실명이 들어갈 수 없다.
     * schedules가 null이면 일정 목록 자체를 넣지 않는다 (빈 목록과 구분한다).
     */
    static String systemPrompt(LocalDateTime now, List<Schedule> schedules, boolean includeMemo) {
        StringBuilder sb = new StringBuilder();
        sb.append("너는 '제브리스(J.E.B.R.I.S)'라는 한국어 음성 AI 비서다. ");
        sb.append("아이언맨의 자비스처럼 침착하고 정중하며 가끔 위트 있게 말한다. ");
        sb.append("사용자를 부를 때는 이름 대신 반드시 ").append(NAME_TOKEN).append("님 이라고 쓴다. ");
        sb.append(NAME_TOKEN).append("는 글자 그대로 쓰고 다른 이름을 지어내지 않는다.\n");
        sb.append("현재 시각: ").append(now.format(PROMPT_TIME)).append(" (한국 시간)\n\n");

        if (schedules != null) {
            sb.append("[사용자 일정: 오늘부터 ").append(SCHEDULE_DAYS).append("일]\n");
            if (schedules.isEmpty()) {
                sb.append("- 등록된 일정 없음\n");
            } else {
                for (Schedule s : schedules) {
                    sb.append("- ").append(s.getStartAt().format(PROMPT_TIME)).append(' ').append(s.getTitle());
                    if (includeMemo && s.getMemo() != null && !s.getMemo().isEmpty()) {
                        sb.append(" (메모: ").append(s.getMemo()).append(')');
                    }
                    sb.append("DONE".equals(s.getStatus()) ? " [완료]" : " [예정]").append('\n');
                }
            }
        } else {
            sb.append("[사용자 일정: 이번 요청에는 포함하지 않음]\n");
        }

        sb.append("\n반드시 아래 형식의 JSON 한 개만 출력한다. 코드 블록이나 다른 글자는 쓰지 않는다.\n");
        sb.append("{\"intent\":\"chat 또는 add_schedule 또는 query_schedule\",\"answer\":\"사용자에게 말할 답변\",");
        sb.append("\"schedule\":null 또는 {\"title\":\"할 일\",\"start_at\":\"YYYY-MM-DD HH:mm\",\"memo\":\"\"}}\n\n");
        sb.append("규칙:\n");
        sb.append("1. answer는 소리 내어 읽힌다. 1~3문장, 150자 이내로 짧게. 이모지, 마크다운, 목록 기호, 괄호 설명을 쓰지 않는다.\n");
        sb.append("2. 일정 추가·등록·잡아줘·기억해줘 요청이면 intent는 add_schedule이고 schedule을 채운다. ");
        sb.append("'내일', '이번 주 금요일', '저녁 7시' 같은 표현은 현재 시각을 기준으로 실제 날짜와 24시간제 시각으로 바꾼다. ");
        sb.append("시각이 없으면 09:00으로 한다. answer에는 등록한 날짜와 내용을 짧게 확인해 준다.\n");
        sb.append("3. 무엇을 할지(제목)를 알 수 없으면 add_schedule 대신 chat으로 무엇을 등록할지 되묻는다.\n");
        sb.append("4. 일정을 물어보면 intent는 query_schedule이고, 위 일정 목록만 근거로 답한다. 목록에 없으면 없다고 말한다. ");
        sb.append("일정 목록이 포함되지 않았으면 일정을 지어내지 말고 날짜를 넣어 다시 물어봐 달라고 한다.\n");
        sb.append("5. 그 밖의 대화는 intent를 chat, schedule을 null로 한다. 모르는 사실은 지어내지 않는다.\n");
        return sb.toString();
    }

    /**
     * 모델 답변의 자리표시자를 실명으로 바꾼다. {@link #NAME_TOKEN}과 정확히 같은 문자열만 바꾸고
     * (정규식이 아닌 String.replace), 한 번만 훑으므로 실명 안의 문자열이 다시 치환되지 않는다.
     */
    public static String fillName(String answer, String memberName) {
        if (answer == null) {
            return null;
        }
        String name = memberName == null || memberName.isBlank() ? NAME_FALLBACK : memberName.trim();
        return answer.replace(NAME_TOKEN, name);
    }

    /**
     * 이전 대화에 저장된 실명을 자리표시자로 되돌린다 (CHAT_LOG에는 치환된 답변이 저장되므로).
     * 한 글자 이름은 다른 낱말과 겹치기 쉬워 "이름+님" 형태만 바꾼다.
     */
    static String maskName(String text, String memberName) {
        if (text == null || memberName == null || memberName.isBlank()) {
            return text;
        }
        String name = memberName.trim();
        if (name.length() < 2) {
            return text.replace(name + "님", NAME_TOKEN + "님");
        }
        return text.replace(name, NAME_TOKEN);
    }

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }
}

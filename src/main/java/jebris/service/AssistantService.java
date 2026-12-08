package jebris.service;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import jebris.dao.ChatLogDAO;
import jebris.dao.ScheduleDAO;
import jebris.dto.ChatLog;
import jebris.dto.Member;
import jebris.dto.Schedule;
import jebris.extension.ExtensionRouter;
import jebris.extension.WorkspaceCommandGateway;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.MobileOperationsCommands;
import jebris.util.Json;

/**
 * 제브리스의 두뇌.
 * 1) 명시된 확장 의도나 키워드가 맞으면 확장 답변을 반환한다.
 * 2) 현재 시각, (일정 관련 발화면) 사용자 일정, 최근 대화를 넣어 flash-next에 묻는다.
 *    실명·일정 메모는 보내지 않는다. 프롬프트 구성은 PromptBuilder가 맡는다.
 * 3) LLM은 {"intent","answer","schedule"} JSON으로 답한다.
 * 4) 일정 등록 요청이면 검증 후 SCHEDULE에 저장한다.
 * 5) 대화를 CHAT_LOG에 저장하고, 원하면 supertonic으로 음성을 만든다.
 */
public class AssistantService {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private static final DateTimeFormatter LLM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final int HISTORY_COUNT = 6;

    private final jebris.extension.portfolio.PortfolioCommands portfolio;
    private final ExtensionRouter extensions;
    private final WorkspaceCommands workspace;
    private final MobileOperationsCommands mobileOperations;
    private final JebService jeb;
    private final ScheduleDAO scheduleDAO;
    private final ChatLogDAO chatLogDAO;

    public AssistantService() {
        this(ExtensionRouter.configured(), new JebService(), new ScheduleDAO(), new ChatLogDAO(), WorkspaceCommandGateway.configured(), jebris.extension.portfolio.PortfolioCommands.configured(), MobileOperationsCommands.configured());
    }

    AssistantService(ExtensionRouter extensions, JebService jeb, ScheduleDAO scheduleDAO, ChatLogDAO chatLogDAO) {
        this(extensions,jeb,scheduleDAO,chatLogDAO,WorkspaceCommands.disabled());
    }

    AssistantService(ExtensionRouter extensions,JebService jeb,ScheduleDAO scheduleDAO,ChatLogDAO chatLogDAO,WorkspaceCommands workspace){
        this(extensions,jeb,scheduleDAO,chatLogDAO,workspace,jebris.extension.portfolio.PortfolioCommands.disabled(),MobileOperationsCommands.disabled());
    }

    AssistantService(ExtensionRouter extensions,JebService jeb,ScheduleDAO scheduleDAO,ChatLogDAO chatLogDAO,WorkspaceCommands workspace,jebris.extension.portfolio.PortfolioCommands portfolio){
        this(extensions,jeb,scheduleDAO,chatLogDAO,workspace,portfolio,MobileOperationsCommands.disabled());
    }

    AssistantService(ExtensionRouter extensions,JebService jeb,ScheduleDAO scheduleDAO,ChatLogDAO chatLogDAO,WorkspaceCommands workspace,jebris.extension.portfolio.PortfolioCommands portfolio,MobileOperationsCommands mobileOperations){
        this.portfolio=portfolio;
        this.workspace=workspace;
        this.mobileOperations=mobileOperations;
        this.extensions = extensions;
        this.jeb = jeb;
        this.scheduleDAO = scheduleDAO;
        this.chatLogDAO = chatLogDAO;
    }

    public AssistantReply handle(Member member, String text, boolean wantVoice) {
        return handle(member,text,wantVoice,null);
    }

    public AssistantReply handle(Member member,String text,boolean wantVoice,String serverSessionId){
        var portfolioAnswer=portfolio.answer(text,member.getMemberId(),serverSessionId);
        if(portfolioAnswer.isPresent()){AssistantReply reply=new AssistantReply();reply.setAnswer(portfolioAnswer.get());return reply;}
        var mobileAnswer=mobileOperations.answer(text,member.getMemberId());
        if(mobileAnswer.isPresent()){AssistantReply reply=new AssistantReply();reply.setAnswer(mobileAnswer.get().speech());reply.setWorkspaceCard(mobileAnswer.get().card());return reply;}
        var commandAnswer=workspace.answerDetailed(text,member.getMemberId(),serverSessionId);
        if(commandAnswer.isPresent()){AssistantReply reply=new AssistantReply();reply.setAnswer(commandAnswer.get().speech());reply.setWorkspaceCard(commandAnswer.get().card());return reply;}
        var extensionAnswer = extensions.answer(text, member.getMemberId());
        if (extensionAnswer.isPresent()) {
            // 확장 답변을 외부 음성 합성이나 이후 LLM 대화 기록으로 보내지 않는다.
            AssistantReply reply = new AssistantReply();
            reply.setAnswer(extensionAnswer.get());
            return reply;
        }
        LocalDateTime now = LocalDateTime.now(ZONE);
        boolean scheduleRelated = PromptBuilder.isScheduleRelated(text);
        List<Schedule> schedules;
        List<ChatLog> history;
        List<String> localTitles;
        try {
            schedules = scheduleRelated
                    ? scheduleDAO.findBetween(member.getMemberId(), now.toLocalDate().atStartOfDay(),
                            now.toLocalDate().plusDays(PromptBuilder.SCHEDULE_DAYS + 1L).atStartOfDay())
                    : List.of();
            history = chatLogDAO.findRecent(member.getMemberId(), HISTORY_COUNT);
            // 무관 요청에서는 기록을 거르는 데 필요한 제목만 로컬 조회한다.
            localTitles = !scheduleRelated && !history.isEmpty()
                    ? scheduleDAO.findCurrentTitles(member.getMemberId())
                    : List.of();
        } catch (SQLException e) {
            e.printStackTrace();
            return AssistantReply.fail("데이터베이스에 연결하지 못했어요. Oracle이 켜져 있는지 확인해 주세요.");
        }

        // 1) LLM 호출
        // 실명은 보내지 않는다. 모델은 PromptBuilder.NAME_TOKEN으로 부르고 아래에서 실명으로 바꾼다.
        List<Map<String, Object>> messages = PromptBuilder.buildMessages(member.getMemberName(), now, text,
                history, schedules, localTitles);

        String content;
        try {
            content = jeb.chat(messages, 600);
        } catch (JebException e) {
            return AssistantReply.fail(e.getMessage());
        }

        // 2) 응답 해석
        AssistantReply reply = new AssistantReply();
        Map<String, Object> parsed = extractJson(content);
        if (parsed == null) {
            reply.setIntent("chat");
            reply.setAnswer(PromptBuilder.fillName(cleanForSpeech(content), member.getMemberName()));
        } else {
            String intent = Json.str(parsed, "intent");
            String answer = Json.str(parsed, "answer");
            reply.setIntent(intent == null ? "chat" : intent);
            reply.setAnswer(PromptBuilder.fillName(cleanForSpeech(answer == null ? "" : answer), member.getMemberName()));

            // 3) 일정 등록
            if ("add_schedule".equals(reply.getIntent())) {
                Schedule s = toSchedule(member.getMemberId(), Json.asMap(parsed.get("schedule")));
                if (s == null) {
                    reply.setIntent("chat");
                    reply.setAnswer("일정 내용을 정확히 알아듣지 못했어요. 날짜, 시간, 할 일을 다시 말씀해 주세요.");
                } else {
                    try {
                        scheduleDAO.insert(s);
                        reply.setScheduleChanged(true);
                    } catch (SQLException e) {
                        e.printStackTrace();
                        reply.setIntent("chat");
                        reply.setAnswer("일정을 저장하는 중에 문제가 생겼어요. 잠시 후 다시 시도해 주세요.");
                    }
                }
            } else if (!"query_schedule".equals(reply.getIntent())) {
                reply.setIntent("chat");
            }
        }
        if (reply.getAnswer().isEmpty()) {
            reply.setAnswer("죄송해요, 다시 한 번 말씀해 주시겠어요?");
        }

        // 4) 대화 저장
        try {
            ChatLog log = new ChatLog();
            log.setMemberId(member.getMemberId());
            log.setQuestion(limit(text, 1000));
            log.setAnswer(limit(reply.getAnswer(), 1300));
            log.setIntent(reply.getIntent());
            chatLogDAO.insert(log);
        } catch (SQLException e) {
            e.printStackTrace(); // 기록 저장 실패는 답변을 막지 않는다.
        }

        // 5) 음성 합성
        if (wantVoice) {
            try {
                byte[] mp3 = jeb.speak(reply.getAnswer(), member.getVoice());
                reply.setAudioBase64(Base64.getEncoder().encodeToString(mp3));
            } catch (JebException e) {
                reply.setTtsError(e.getMessage());
            }
        }
        return reply;
    }

    /** LLM이 앞뒤에 다른 글자나 코드 블록을 붙여도 첫 { ~ 마지막 } 만 읽는다. */
    private Map<String, Object> extractJson(String content) {
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return Json.asMap(Json.parse(content.substring(start, end + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** LLM이 준 일정 정보를 검증해서 Schedule로 만든다. 잘못되면 null. */
    private Schedule toSchedule(long memberId, Map<String, Object> data) {
        if (data == null) {
            return null;
        }
        String title = Json.str(data, "title");
        String startAt = Json.str(data, "start_at");
        String memo = Json.str(data, "memo");
        if (title == null || title.isBlank() || title.length() > 100 || startAt == null) {
            return null;
        }
        LocalDateTime when = parseDateTime(startAt);
        if (when == null) {
            return null;
        }
        Schedule s = new Schedule();
        s.setMemberId(memberId);
        s.setTitle(title.trim());
        s.setStartAt(when);
        s.setMemo(memo == null || memo.isBlank() ? null : limit(memo.trim(), 500));
        s.setStatus("PLANNED");
        return s;
    }

    static LocalDateTime parseDateTime(String value) {
        String v = value.trim().replace('T', ' ');
        try {
            if (v.length() == 10) {
                return LocalDate.parse(v).atTime(9, 0);
            }
            if (v.length() > 16) {
                v = v.substring(0, 16);
            }
            return LocalDateTime.parse(v, LLM_TIME);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String cleanForSpeech(String s) {
        return s.replaceAll("[*#`_>]", "").replaceAll("\\s+", " ").trim();
    }

    private static String limit(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}

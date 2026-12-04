package jebris.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import jebris.dao.ChatLogDAO;
import jebris.dao.ScheduleDAO;
import jebris.dto.ChatLog;
import jebris.dto.Member;
import jebris.dto.Schedule;
import jebris.extension.ExtensionRouter;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.opportunity.OpportunityExtensionClient;
import jebris.extension.opportunity.OpportunityInbox;
import jebris.extension.opportunity.OpportunityPreferences;

/** Test-only bridge to existing package-private service injection seams. */
public final class StandaloneCoreFixture {
    public static final long MEMBER = 7, OTHER = 8;
    public static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneOffset.UTC);
    public final OpportunityInbox inbox;
    public final AssistantService assistant;
    public final Member member = new Member();
    private final AtomicInteger scheduleReads = new AtomicInteger();
    public final AtomicInteger modelCalls = new AtomicInteger(), speechCalls = new AtomicInteger();
    private final List<Schedule> schedules = new CopyOnWriteArrayList<>();
    private final List<ChatLog> history = new CopyOnWriteArrayList<>();
    private final BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
    private final InterestMemoryDAO interests = new InterestMemoryDAO();
    private final BriefingService briefing = new BriefingService(notifications, interests, CLOCK, (id, day) -> false);
    private volatile String modelReply = "{\"intent\":\"chat\",\"answer\":\"합성 대화 답변이에요.\"}";
    private final long ownNotice, otherNotice;

    public StandaloneCoreFixture(WorkspaceCommands commands, ExtensionRouter legacy, OpportunityExtensionClient client) {
        member.setMemberId(MEMBER);
        member.setMemberName("fixture-private-name");
        member.setLoginId("fixture-private@example.invalid");
        Schedule initial = new Schedule();
        initial.setMemberId(MEMBER); initial.setTitle("fixture-private-schedule");
        initial.setStartAt(LocalDateTime.of(2026, 12, 4, 12, 0)); schedules.add(initial);
        ownNotice = notifications.add(MEMBER, "OPP-stored", "NEW_MATCH", null, null);
        otherNotice = notifications.add(OTHER, "OPP-other", "NEW_MATCH", null, null);
        inbox = new OpportunityInbox(notifications, client, OpportunityPreferences.NONE);
        JebService model = new JebService() {
            @Override public String chat(List<Map<String,Object>> messages, int maxTokens) {
                modelCalls.incrementAndGet(); return modelReply;
            }
            @Override public byte[] speak(String text, String voice) {
                speechCalls.incrementAndGet(); return new byte[]{1};
            }
        };
        ScheduleDAO scheduleDAO = new ScheduleDAO() {
            @Override public List<Schedule> findBetween(long id, LocalDateTime from, LocalDateTime to) {
                scheduleReads.incrementAndGet(); check(id == MEMBER, "schedule owner"); return List.copyOf(schedules);
            }
            @Override public List<String> findCurrentTitles(long id) {
                check(id == MEMBER, "local title owner"); return schedules.stream().map(Schedule::getTitle).toList();
            }
            @Override public long insert(Schedule schedule) {
                check(schedule.getMemberId() == MEMBER, "insert owner"); schedules.add(schedule); return schedules.size();
            }
        };
        ChatLogDAO chatDAO = new ChatLogDAO() {
            @Override public List<ChatLog> findRecent(long id, int count) {
                check(id == MEMBER, "history owner"); return List.copyOf(history);
            }
            @Override public long insert(ChatLog log) {
                check(log.getMemberId() == MEMBER, "history write owner"); history.add(log); return history.size();
            }
        };
        assistant = new AssistantService(legacy, model, scheduleDAO, chatDAO, commands);
    }

    public AssistantReply workspace(String text) {
        return assistant.handle(member, text, true, "synthetic-server-session");
    }

    public void verifyPersonalFlows() throws Exception {
        int before = modelCalls.get(), stored = history.size(), scheduleBefore = scheduleReads.get();
        modelReply = "{\"intent\":\"query_schedule\",\"answer\":\"개인 일정이에요.\"}";
        AssistantReply query = assistant.handle(member, "오늘 일정 알려줘", false, "synthetic-server-session");
        check(query.isOk() && "query_schedule".equals(query.getIntent()), "schedule query survives");
        check(scheduleReads.get() == scheduleBefore + 1, "query reads local schedules");
        modelReply = "{\"intent\":\"add_schedule\",\"answer\":\"일정을 저장했어요.\",\"schedule\":{\"title\":\"합성 새 일정\",\"start_at\":\"2026-12-05T10:00:00\"}}";
        AssistantReply add = assistant.handle(member, "일정 등록해줘", false, "synthetic-server-session");
        check(Boolean.TRUE.equals(add.toMap().get("scheduleChanged")) && schedules.size() == 2, "personal schedule write survives");
        modelReply = "{\"intent\":\"chat\",\"answer\":\"합성 대화 답변이에요.\"}";
        AssistantReply chat = assistant.handle(member, "광합성이 뭐야?", true, "synthetic-server-session");
        check(chat.isOk() && "chat".equals(chat.getIntent()) && chat.toMap().get("audio") != null, "conversation and synthetic speech survive");
        check(modelCalls.get() == before + 3 && history.size() == stored + 3, "personal history remains usable");
        verifyStoredInboxAndBriefing();
    }

    public void verifyStoredInboxAndBriefing() throws Exception {
        check(inbox.list(MEMBER, false, 10).size() == 1 && inbox.unreadCount(MEMBER) == 1, "stored inbox readable during outage");
        check(inbox.list(MEMBER, false, 10).get(0).getOpportunityId().equals("OPP-stored"), "no foreign notice disclosure");
        check(!inbox.markRead(MEMBER, otherNotice), "cannot mark another member notice");
        BriefingService.Today first = briefing.today(MEMBER);
        check(first.briefing() != null && first.briefing().items().size() == 1, "stored notice produces rule briefing");
        check(first.briefing().summary().contains("새 추천 1건"), "briefing uses stored count");
        briefing.today(MEMBER);
        check(interests.briefings.size() == 1 && interests.deliveries.size() == 1, "once-only local briefing and delivery");
        check(inbox.markRead(MEMBER, ownNotice) && inbox.unreadCount(MEMBER) == 0, "local read action survives");
        check(inbox.unreadCount(OTHER) == 1, "other member unaffected");
    }

    public void checkNoPersonalCalls() {
        check(modelCalls.get() == 0 && speechCalls.get() == 0 && history.isEmpty(), "matched command never touches model, speech or history");
    }
    public static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}

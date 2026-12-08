package jebris.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import jebris.dao.ChatLogDAO;
import jebris.dao.ScheduleDAO;
import jebris.dto.ChatLog;
import jebris.dto.Member;
import jebris.dto.Schedule;
import jebris.extension.ExtensionRouter;
import jebris.extension.MobileOperationsCommands;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.portfolio.PortfolioCommands;

public final class MobileOperationsAssistantTest {
    public static void main(String[] args) {
        int[] modelCalls = {0};
        JebService model = new JebService() {
            @Override public String chat(List<Map<String, Object>> messages, int maxTokens) {
                modelCalls[0]++;
                throw new AssertionError("rule-routed mobile command must not call AI");
            }
        };
        ScheduleDAO schedules = new ScheduleDAO() {
            @Override public List<Schedule> findBetween(long memberId, java.time.LocalDateTime from, java.time.LocalDateTime to) {
                throw new AssertionError("remote command must not read personal schedule data");
            }
        };
        ChatLogDAO history = new ChatLogDAO() {
            @Override public List<ChatLog> findRecent(long memberId, int count) {
                throw new AssertionError("remote command must not read conversation history");
            }
        };
        MobileOperationsCommands.Port port = new MobileOperationsCommands.Port() {
            @Override public CompletableFuture<Map<String, Object>> submit(Map<String, Object> request) {
                return CompletableFuture.completedFuture(Map.of("schemaVersion", 1,
                        "requestId", request.get("requestId"), "commandId", "remote-42",
                        "command", "factory.status", "status", "queued", "catalogVersion", 1,
                        "requiresConfirmation", false));
            }
            @Override public CompletableFuture<Map<String, Object>> get(String commandId) {
                return CompletableFuture.failedFuture(new AssertionError("status lookup was not requested"));
            }
        };
        MobileOperationsCommands mobile = new MobileOperationsCommands(Set.of(42L), port,
                Clock.fixed(Instant.ofEpochMilli(10_000), ZoneOffset.UTC), () -> "request-0001");
        AssistantService service = new AssistantService(new ExtensionRouter(List.of(), id -> null,
                (target, body) -> CompletableFuture.failedFuture(new AssertionError("legacy extension not used"))),
                model, schedules, history, WorkspaceCommands.disabled(), PortfolioCommands.disabled(), mobile);
        Member member = new Member();
        member.setMemberId(42L);
        var reply = service.handle(member, "factory.status", false);
        check(reply.isOk() && reply.getAnswer().contains("remote-42"), "assistant routes mobile command and returns its receipt");
        check(modelCalls[0] == 0, "rule-based mobile command uses no AI call");
        System.out.println("MobileOperationsAssistantTest passed (entry wired before personal-data and model paths)");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}

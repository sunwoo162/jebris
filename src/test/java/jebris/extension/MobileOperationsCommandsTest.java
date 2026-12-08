package jebris.extension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

public final class MobileOperationsCommandsTest {
    public static void main(String[] args) {
        AtomicInteger calls = new AtomicInteger();
        Map<String, Object> submitted = new HashMap<>();
        MobileOperationsCommands.Port port = new MobileOperationsCommands.Port() {
            @Override public CompletableFuture<Map<String, Object>> submit(Map<String, Object> request) {
                calls.incrementAndGet(); submitted.putAll(request);
                return CompletableFuture.completedFuture(Map.of(
                        "schemaVersion", 1, "requestId", request.get("requestId"), "commandId", "remote-1",
                        "command", request.get("command"), "status", "awaiting_confirmation", "catalogVersion", 1,
                        "requiresConfirmation", true));
            }
            @Override public CompletableFuture<Map<String, Object>> get(String commandId) {
                calls.incrementAndGet();
                return CompletableFuture.completedFuture(Map.of("id", commandId, "status", "completed",
                        "command", "task.resume", "payload", Map.of("private", "must-not-display")));
            }
        };
        var commands = new MobileOperationsCommands(Set.of(42L), port,
                Clock.fixed(Instant.ofEpochMilli(10_000), ZoneOffset.UTC), () -> "request-0001");

        var blocked = commands.answer("factory.status", 99).orElseThrow();
        check(blocked.speech().contains("권한"), "non-allowlisted member is rejected");
        check(calls.get() == 0, "unauthorized request is not sent");

        var queued = commands.answer("작업 이어하기 TASK-123 버전 4", 42).orElseThrow();
        check(queued.speech().contains("Discord 또는 포털"), "write action waits for owner confirmation elsewhere");
        check("task.resume".equals(submitted.get("command")), "Korean rule selects canonical command");
        check(Map.of("taskId", "TASK-123", "version", 4L).equals(submitted.get("payload")), "target ID and version are preserved");
        check("request-0001".equals(submitted.get("idempotencyKey")), "request ID is used as retry-safe idempotency key");
        check(!submitted.containsKey("memberId"), "personal member ID is not sent to workspace");
        check(commands.answer("작업 이어하기 TASK-123", 42).orElseThrow().speech().contains("어떤 명령도 보내지 않았어요"),
                "malformed command stays in deterministic guidance instead of falling through to a model");

        var status = commands.answer("작업 상태 remote-1", 42).orElseThrow();
        check(status.speech().contains("completed"), "status displays a safe normalized state");
        check(!status.speech().contains("must-not-display") && !status.card().containsKey("payload"), "status never returns raw command payload");

        Map<String, Object> pauseResponse = Map.of("schemaVersion", 1, "requestId", "request-0001",
                "commandId", "remote-2", "command", "factory.pause", "status", "awaiting_confirmation",
                "catalogVersion", 1, "requiresConfirmation", true);
        var pauseCommands = new MobileOperationsCommands(Set.of(42L), new MobileOperationsCommands.Port() {
            @Override public CompletableFuture<Map<String, Object>> submit(Map<String, Object> request) {
                check("factory.pause".equals(request.get("command")), "pause maps to canonical command");
                return CompletableFuture.completedFuture(pauseResponse);
            }
            @Override public CompletableFuture<Map<String, Object>> get(String commandId) { throw new AssertionError("unexpected lookup"); }
        }, Clock.fixed(Instant.ofEpochMilli(10_000), ZoneOffset.UTC), () -> "request-0001");
        check(pauseCommands.answer("공장 일시정지", 42).orElseThrow().speech().contains("오너 승인"), "factory change waits for owner approval");
        check(pauseCommands.answer("공장 켜기", 42).orElseThrow().speech().contains("직접 켜거나 끄지 않아요"), "unsupported control never reaches worker");

        var offline = MobileOperationsCommands.disabled().answer("공장 상태", 42).orElseThrow();
        check(offline.speech().contains("꺼져"), "disabled integration returns a local offline answer");
        check(calls.get() == 2, "disabled integration makes no network call");
        var approval = commands.answer("공장 명령 승인", 42).orElseThrow();
        check(approval.speech().contains("승인은 제브리스에서 처리하지 않아요"), "Jebris cannot approve queued effects");
        Map<String, Map<String, Object>> readRequests = new HashMap<>();
        AtomicInteger readIds = new AtomicInteger();
        var reads = new MobileOperationsCommands(Set.of(42L), new MobileOperationsCommands.Port() {
            @Override public CompletableFuture<Map<String, Object>> submit(Map<String, Object> request) {
                readRequests.put((String) request.get("command"), Map.copyOf(request));
                return CompletableFuture.completedFuture(Map.of("schemaVersion", 1, "requestId", request.get("requestId"),
                        "commandId", "read-" + readIds.incrementAndGet(), "command", request.get("command"),
                        "status", "queued", "catalogVersion", 1, "requiresConfirmation", false));
            }
            @Override public CompletableFuture<Map<String, Object>> get(String commandId) { throw new AssertionError("unexpected status lookup"); }
        }, Clock.fixed(Instant.ofEpochMilli(10_000), ZoneOffset.UTC), () -> "request-read-" + (readIds.get() + 1));
        check(reads.answer("company.status", 42).orElseThrow().speech().contains("접수"), "company.status alias submits through the common entry");
        check(reads.answer("공고 검색", 42).orElseThrow().speech().contains("접수"), "opportunity.search alias submits through the common entry");
        check(readRequests.keySet().equals(Set.of("company.status", "opportunity.search")), "both parity commands use canonical names");
        for (Map<String, Object> request : readRequests.values()) {
            check(Map.of().equals(request.get("payload")), "read command uses the shared empty input object");
            check(!request.containsKey("memberId"), "member identity remains local to the Jebris allowlist");
        }
        check(reads.answer("opportunity.search arbitrary", 42).orElseThrow().speech().contains("어떤 명령도 보내지 않았어요"),
                "malformed catalog read does not fall through to another command");
        check(MobileOperationsCommands.configured(key -> "").answer("factory.status", 42).orElseThrow().speech().contains("꺼져"),
                "missing runtime flag stays disabled");
        Map<String, String> unownedConfiguration = Map.of(
                "JEBRIS_MOBILE_COMMANDS_ENABLED", "true", "JEBRIS_MOBILE_COMMAND_API", "https://workspace.invalid/v1",
                "MOBILE_OPS_JEBRIS_API_TOKEN", "synthetic-mobile-token-000000000000");
        check(MobileOperationsCommands.configured(unownedConfiguration::get).answer("factory.status", 42)
                .orElseThrow().speech().contains("꺼져"), "missing owner member mapping keeps commands disabled");
        Map<String, String> ownedConfiguration = Map.of(
                "JEBRIS_MOBILE_COMMANDS_ENABLED", "true", "JEBRIS_MOBILE_COMMAND_OWNER_MEMBER_IDS", "42",
                "JEBRIS_MOBILE_COMMAND_API", "https://workspace.invalid/v1",
                "MOBILE_OPS_JEBRIS_API_TOKEN", "synthetic-mobile-token-000000000000");
        check(MobileOperationsCommands.configured(ownedConfiguration::get).answer("factory.status", 99)
                .orElseThrow().speech().contains("권한"), "configured owner allowlist rejects other Jebris members before HTTP");
        System.out.println("MobileOperationsCommandsTest passed (auth, canonical command, idempotency, owner approval, safe status)");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}

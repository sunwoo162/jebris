package jebris.extension;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jebris.util.Json;

/** Rule-only Jebris entry for the shared mobile operation command ledger. */
public final class MobileOperationsCommands {
    public record Answer(String speech, Map<String, Object> card) {}

    public interface Port {
        CompletableFuture<Map<String, Object>> submit(Map<String, Object> request);
        CompletableFuture<Map<String, Object>> get(String commandId);
    }

    private record Intent(String command, Map<String, Object> payload, String statusId, String invalidMessage) {}

    private static final Pattern RESUME = Pattern.compile("^(?:task\\.resume|작업\\s*(?:이어하기|재개))\\s+([A-Za-z0-9][A-Za-z0-9._:@-]{0,119})\\s+(?:버전\\s*)?([0-9]{1,10})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STOP = Pattern.compile("^(?:task\\.stop|작업\\s*중지)\\s+([A-Za-z0-9][A-Za-z0-9._:@-]{0,119})\\s+(?:버전\\s*)?([0-9]{1,10})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern REVIEW = Pattern.compile("^(?:review\\.results|검수\\s*결과)\\s+([A-Za-z0-9][A-Za-z0-9._:@-]{0,119})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEAM_TASKS = Pattern.compile("^(?:team\\.tasks|작업\\s*목록)\\s+([A-Za-z0-9_-]{1,80})$", Pattern.CASE_INSENSITIVE);
    private static final Pattern OPPORTUNITY_SEARCH = Pattern.compile("^(?:opportunity\\.search|공고\\s*검색)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMAND_STATUS = Pattern.compile("^(?:작업\\s*상태|명령\\s*상태)\\s+([A-Za-z0-9][A-Za-z0-9._:-]{0,119})$", Pattern.CASE_INSENSITIVE);
    private final Set<Long> allowedMembers;
    private final Port port;
    private final Clock clock;
    private final Supplier<String> requestIds;
    private final boolean recognize;

    public MobileOperationsCommands(Set<Long> allowedMembers, Port port, Clock clock, Supplier<String> requestIds) {
        this(allowedMembers, port, clock, requestIds, true);
    }

    private MobileOperationsCommands(Set<Long> allowedMembers, Port port, Clock clock, Supplier<String> requestIds, boolean recognize) {
        this.allowedMembers = Set.copyOf(allowedMembers);
        this.port = port;
        this.clock = clock;
        this.requestIds = requestIds;
        this.recognize = recognize;
    }

    public static MobileOperationsCommands disabled() {
        return new MobileOperationsCommands(Set.of(), null, Clock.systemUTC(), () -> UUID.randomUUID().toString(), true);
    }

    public static MobileOperationsCommands configured() {
        return configured(System::getenv);
    }

    static MobileOperationsCommands configured(Function<String, String> env) {
        if (!"true".equals(env.apply("JEBRIS_MOBILE_COMMANDS_ENABLED"))) return disabled();
        try {
            Set<Long> members = parseMembers(env.apply("JEBRIS_MOBILE_COMMAND_OWNER_MEMBER_IDS"));
            String api = env.apply("JEBRIS_MOBILE_COMMAND_API"), token = env.apply("MOBILE_OPS_JEBRIS_API_TOKEN");
            if (members.isEmpty() || ExtensionTransport.backendUri(api) == null
                    || token == null || !token.matches("[A-Za-z0-9_-]{16,256}")) return disabled();
            return new MobileOperationsCommands(members,
                    new MobileCommandClient(api, () -> env.apply("MOBILE_OPS_JEBRIS_API_TOKEN"), ExtensionTransport::sendRequest),
                    Clock.systemUTC(), () -> UUID.randomUUID().toString());
        } catch (RuntimeException e) {
            System.getLogger(MobileOperationsCommands.class.getName()).log(System.Logger.Level.WARNING,
                    "모바일 워크스페이스 연결을 사용할 수 없어 명령을 끕니다.");
            return disabled();
        }
    }

    public Optional<Answer> answer(String raw, long memberId) {
        if (!recognize || raw == null) return Optional.empty();
        String text = raw.strip();
        Intent intent = select(text);
        if (intent == null) {
            if (List.of("공장 명령 승인", "원격 명령 승인").contains(text)) {
                return Optional.of(answer("승인은 제브리스에서 처리하지 않아요. Discord 또는 포털에서 요청 ID와 버전을 확인해 주세요."));
            }
            if (text.matches("(?i)^(작업\\s*(이어하기|재개|중지)|task\\.(resume|stop))$")) {
                return Optional.of(answer("작업 ID와 현재 버전을 함께 말해 주세요. 예: 작업 이어하기 TASK-123 버전 4"));
            }
            return Optional.empty();
        }
        if (intent.invalidMessage() != null) return Optional.of(answer(intent.invalidMessage()));
        if (port == null) return Optional.of(answer("모바일 워크스페이스 연결이 꺼져 있어요. 제브리스의 일정·대화 기능은 계속 사용할 수 있어요."));
        if (!allowedMembers.contains(memberId)) return Optional.of(answer("이 계정에는 모바일 워크스페이스 명령 권한이 없어요."));
        try {
            if (intent.statusId() != null) return Optional.of(status(intent.statusId()));
            String id = requestIds.get();
            if (id == null || !id.matches("[A-Za-z0-9._:-]{8,160}")) return Optional.of(answer("요청 ID를 만들지 못해 명령을 보내지 않았어요."));
            Map<String, Object> request = Map.of(
                    "schemaVersion", 1, "requestId", id, "idempotencyKey", id,
                    "command", intent.command(), "payload", intent.payload(), "issuedAt", clock.millis(), "ttlMs", 120_000);
            Map<String, Object> result = port.submit(request).get(5500, TimeUnit.MILLISECONDS);
            if (result == null || result.containsKey("error")) return Optional.of(answer("워크스페이스가 요청을 받지 못했어요. 설정과 연결 상태를 확인해 주세요."));
            String commandId = Json.str(result, "commandId"), status = Json.str(result, "status");
            String command = Json.str(result, "command");
            if (commandId == null || !intent.command().equals(command) || status == null) return Optional.of(answer("워크스페이스 응답 형식을 확인하지 못했어요."));
            boolean confirmation = Boolean.TRUE.equals(result.get("requiresConfirmation"));
            String message = confirmation
                    ? "요청을 기록했어요. 오너 승인이 필요합니다. Discord 또는 포털에서 버전을 확인해 주세요. 요청 ID: " + commandId
                    : "요청을 접수했어요. 처리 상태는 요청 ID로 다시 확인할 수 있어요: " + commandId;
            return Optional.of(new Answer(message, Map.of("type", "mobile-command", "commandId", commandId,
                    "command", command, "status", status, "requiresConfirmation", confirmation)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of(answer("워크스페이스 응답을 기다리다 중단됐어요. 상태를 확인한 뒤 다시 요청해 주세요."));
        } catch (Exception e) {
            return Optional.of(answer("워크스페이스 연결이 응답하지 않았어요. 명령을 다시 보내기 전에 최근 작업 상태를 확인해 주세요."));
        }
    }

    private Answer status(String commandId) throws Exception {
        Map<String, Object> result = port.get(commandId).get(5500, TimeUnit.MILLISECONDS);
        if (result == null) return answer("요청 상태를 확인하지 못했어요.");
        return new Answer("요청 " + commandId + " 상태: " + safeStatus(Json.str(result, "status")),
                Map.of("type", "mobile-command-status", "commandId", commandId,
                        "status", safeStatus(Json.str(result, "status")), "command", safeStatus(Json.str(result, "command"))));
    }

    private static Intent select(String text) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("factory.status") || text.matches("^(?:/공장\\s+상태|공장\\s*상태)$")) {
            return new Intent("factory.status", Map.of(), null, null);
        }
        if (lower.equals("factory.pause") || text.matches("^(?:/공장\\s+일시정지|공장\\s*일시\\s*정지)$")) {
            return new Intent("factory.pause", Map.of(), null, null);
        }
        if (lower.equals("company.status") || text.matches("^(?:/진행상황|회사\\s*현황)$")) {
            return new Intent("company.status", Map.of(), null, null);
        }
        if (OPPORTUNITY_SEARCH.matcher(text).matches()) {
            return new Intent("opportunity.search", Map.of(), null, null);
        }
        if (text.matches("^(?:/공장\\s+(?:켜기|끄기)|공장\\s*(?:켜기|끄기))$")) {
            return new Intent(null, Map.of(), null, "이 입구에서는 공장을 직접 켜거나 끄지 않아요. 지원되는 명령과 승인 상태를 확인해 주세요.");
        }
        Matcher review = REVIEW.matcher(text);
        if (review.matches()) return new Intent("review.results", Map.of("taskId", review.group(1)), null, null);
        Matcher tasks = TEAM_TASKS.matcher(text);
        if (tasks.matches()) return new Intent("team.tasks", Map.of("projectId", tasks.group(1), "limit", 20), null, null);
        Matcher resume = RESUME.matcher(text);
        if (resume.matches()) return task("task.resume", resume);
        Matcher stop = STOP.matcher(text);
        if (stop.matches()) return task("task.stop", stop);
        Matcher status = COMMAND_STATUS.matcher(text);
        if (status.matches()) return new Intent(null, Map.of(), status.group(1), null);
        if (text.matches("(?i)^(?:company\\.status.*|opportunity\\.search.*|factory\\..*|team\\.tasks.*|review\\.results.*|task\\.(?:resume|stop).*|/?진행상황.*|회사\\s*현황.*|공고\\s*검색.*|/?공장\\s*(?:상태|일시\\s*정지|켜기|끄기).*|작업\\s*(?:이어하기|재개|중지|목록|상태).*|검수\\s*결과.*)$")) {
            return new Intent(null, Map.of(), null, "요청 형식을 확인해 주세요. 작업 변경은 작업 ID와 현재 버전이 필요하며, 이 응답만으로는 어떤 명령도 보내지 않았어요.");
        }
        return null;
    }

    private static Intent task(String command, Matcher matcher) {
        try {
            long version = Long.parseLong(matcher.group(2));
            return new Intent(command, Map.of("taskId", matcher.group(1), "version", version), null, null);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Answer answer(String message) { return new Answer(message, Map.of()); }
    private static String safeStatus(String value) {
        return value != null && value.matches("[a-z_]{1,40}") ? value : "unknown";
    }

    private static Set<Long> parseMembers(String csv) {
        Set<Long> result = new HashSet<>();
        if (csv == null || csv.isBlank()) return result;
        for (String item : csv.split(",")) {
            String value = item.strip();
            if (!value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
            result.add(Long.parseLong(value));
        }
        return result;
    }
}

package jebris.standalone;

import static jebris.service.StandaloneCoreFixture.check;
import java.net.ConnectException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import jebris.extension.ExtensionManifest;
import jebris.extension.ExtensionRouter;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.opportunity.InboxSyncScheduler;
import jebris.extension.opportunity.OpportunityExtensionClient;
import jebris.service.StandaloneCoreFixture;
import jebris.util.Json;

/** Real service composition with synthetic boundary failures; no network, Oracle or AI calls. */
public final class StandaloneIsolationTest {
    enum Failure { DISABLED, OFFLINE, ERROR, SLOW }
    static final class Faults {
        final Failure failure;
        final AtomicInteger commands = new AtomicInteger(), devlogs = new AtomicInteger(), inboxes = new AtomicInteger();
        final CountDownLatch commandEntered = new CountDownLatch(1), inboxEntered = new CountDownLatch(1);
        final CompletableFuture<Map<String,Object>> command = new CompletableFuture<>();
        final CompletableFuture<String> devlog = new CompletableFuture<>(), inbox = new CompletableFuture<>();
        Faults(Failure failure) { this.failure = failure; }
        WorkspaceCommands workspace() {
            if (failure == Failure.DISABLED) return WorkspaceCommands.unavailable();
            WorkspaceCatalog catalog = WorkspaceCatalog.load(Path.of(jebris.testutil.TestContracts.root().toString(), "commands", "catalog.json"));
            return new WorkspaceCommands(catalog, (name, member, input) -> {
                commands.incrementAndGet(); check(member == 7 && input.isEmpty(), "only selected command, no personal input");
                commandEntered.countDown();
                return switch (failure) {
                    case OFFLINE -> CompletableFuture.failedFuture(new ConnectException("fixture-secret"));
                    case ERROR -> CompletableFuture.completedFuture(Map.of("unexpected", "fixture-secret"));
                    case SLOW -> command;
                    default -> throw new AssertionError();
                };
            }, StandaloneCoreFixture.CLOCK);
        }
        ExtensionRouter legacy() throws Exception {
            if (failure == Failure.DISABLED) return new ExtensionRouter(List.of(), id -> null, (target, body) -> { throw new AssertionError("disabled transport"); });
            ExtensionManifest manifest = ExtensionManifest.parse("devlog.json", Files.readString(Path.of("extensions/devlog.json")));
            return new ExtensionRouter(List.of(manifest), id -> failure == Failure.DISABLED ? null : "usr_synthetic-seven", (target, body) -> {
                devlogs.incrementAndGet(); minimumPayload(body); return response(devlog);
            });
        }
        OpportunityExtensionClient inboxClient() throws Exception {
            if (failure == Failure.DISABLED) return OpportunityExtensionClient.disabled();
            Map<String,Object> fields = Json.asMap(Json.parse(Files.readString(Path.of("extensions/devlog.json"))));
            fields.put("id", "opportunity"); fields.put("intents", List.of("opportunity.list", "opportunity.get"));
            fields.put("endpoint", "${CAREERON_API}/ext/opportunity"); fields.put("timeoutMs", 3000);
            ExtensionManifest manifest = ExtensionManifest.parse("opportunity.json", Json.stringify(fields));
            return new OpportunityExtensionClient(manifest, id -> "usr_synthetic-seven", (target, body) -> {
                inboxes.incrementAndGet(); minimumPayload(body); inboxEntered.countDown(); return response(inbox);
            });
        }
        CompletableFuture<String> response(CompletableFuture<String> slow) {
            return switch (failure) {
                case OFFLINE -> CompletableFuture.failedFuture(new ConnectException("fixture-secret"));
                case ERROR -> CompletableFuture.completedFuture("malformed fixture-secret");
                case SLOW -> slow;
                default -> throw new AssertionError("disabled boundary must not run");
            };
        }
        void minimumPayload(String body) {
            Map<String,Object> value = Json.asMap(Json.parse(body));
            check(value.keySet().equals(java.util.Set.of("schemaVersion", "intent", "userRef", "slots", "locale", "outputs")), "minimal protocol only");
            check(value.get("slots").equals(Map.of()) && "usr_synthetic-seven".equals(value.get("userRef")), "no raw or personal slots");
            check(!body.contains("fixture-private") && !body.contains("광합성"), "no personal context to workspace");
        }
    }
    public static void main(String[] args) throws Exception {
        for (Failure failure : Failure.values()) run(failure);
        System.out.println("StandaloneIsolationTest passed (4 failure modes; schedule read/write, chat/speech, stored inbox, briefing; concurrent timeout isolation)");
    }
    static void unavailable(String answer) {
        check(answer.contains("못") || answer.contains("없어요"), "local unavailable explanation");
        check(answer.contains("같은 명령을 다시 요청"), "failure guidance offers explicit manual retry");
        check(!answer.contains("fixture-secret"), "backend details not echoed");
    }
    static void run(Failure failure) throws Exception {
        Faults faults = new Faults(failure);
        StandaloneCoreFixture fixture = new StandaloneCoreFixture(faults.workspace(), faults.legacy(), faults.inboxClient());
        var executor = Executors.newFixedThreadPool(3);
        try {
            var scheduler = new InboxSyncScheduler(fixture.inbox::sync, executor, StandaloneCoreFixture.CLOCK, Duration.ofMinutes(10), 10);
            check(scheduler.request(7), "refresh submitted");
            if (failure == Failure.SLOW) check(faults.inboxEntered.await(2, TimeUnit.SECONDS), "background inbox refresh started");
            var command = executor.submit(() -> fixture.workspace("공고 찾아줘").getAnswer());
            if (failure == Failure.SLOW) {
                check(faults.commandEntered.await(2, TimeUnit.SECONDS), "workspace command is pending");
                check(scheduler.state(7).status() == InboxSyncScheduler.Status.RUNNING && !faults.inbox.isDone(), "refresh pending before personal flows");
                var personal = executor.submit(() -> { fixture.verifyPersonalFlows(); return true; });
                check(personal.get(2, TimeUnit.SECONDS), "personal flows finish before workspace timeout");
                check(!command.isDone(), "workspace still pending while personal flows finished");
                check(scheduler.state(7).status() == InboxSyncScheduler.Status.RUNNING && !faults.inbox.isDone(), "refresh still pending after personal flows");
            }
            unavailable(command.get(8, TimeUnit.SECONDS));
            if (failure != Failure.SLOW) fixture.checkNoPersonalCalls();
            unavailable(fixture.workspace("최근 PR").getAnswer());
            if (failure != Failure.SLOW) {
                fixture.checkNoPersonalCalls(); fixture.verifyPersonalFlows();
            } else {
                check(faults.command.isCancelled() && faults.devlog.isCancelled() && faults.inbox.isCancelled(), "pending boundaries cancelled on timeout");
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (scheduler.state(7).status() == InboxSyncScheduler.Status.RUNNING && System.nanoTime() < deadline) Thread.sleep(1);
            check(scheduler.state(7).status() == InboxSyncScheduler.Status.UNAVAILABLE, "refresh failure remains local");
            check(!scheduler.request(7), "failed refresh remains interval-throttled");
            check(faults.commands.get() == (failure == Failure.DISABLED ? 0 : 1), "no automatic command retry");
            check(faults.devlogs.get() == (failure == Failure.DISABLED ? 0 : 1), "no automatic devlog retry");
            check(faults.inboxes.get() == (failure == Failure.DISABLED ? 0 : 1), "no automatic inbox retry");
            check(fixture.inbox.list(7, false, 10).size() == 1 && fixture.inbox.unreadCount(7) == 0 && fixture.inbox.unreadCount(8) == 1, "failed refresh preserves stored rows and read state");
            check(fixture.modelCalls.get() == 3 && fixture.speechCalls.get() == 1, "only personal flow reaches model/speech boundary");
        } finally { executor.shutdownNow(); check(executor.awaitTermination(2, TimeUnit.SECONDS), "no stuck test workers"); }
    }
}

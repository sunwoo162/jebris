package jebris.extension.opportunity;

import java.time.Clock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jebris.dao.NotificationJdbcDAO;

/**
 * Process-wide inbox wiring for the web layer (P2-C2): one {@link OpportunityInbox} on Oracle, the
 * environment-configured extension client (disabled by default) and a small background sync pool.
 *
 * <p>Built lazily on first use so loading this class never touches the database or the network.
 * {@link #afterLogin} and {@link #shutdown} never throw, so login cannot fail or wait because of the inbox.
 */
public final class InboxRuntime {
    private static final System.Logger LOG = System.getLogger(InboxRuntime.class.getName());
    private static final int THREADS = 2;
    private static final int QUEUE = 64;
    private static InboxRuntime instance;

    private final OpportunityInbox inbox;
    private final InboxSyncScheduler scheduler;
    private final ThreadPoolExecutor pool;
    private final boolean backendEnabled;

    private InboxRuntime(OpportunityExtensionClient client) {
        this.backendEnabled = client.enabled();
        this.inbox = new OpportunityInbox(new NotificationJdbcDAO(), client, OpportunityPreferences.NONE);
        AtomicInteger counter = new AtomicInteger();
        this.pool = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
                task -> {
                    Thread thread = new Thread(task, "jebris-inbox-sync-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
        this.pool.allowCoreThreadTimeOut(true);
        this.scheduler = new InboxSyncScheduler(inbox::sync, pool, Clock.systemUTC(),
                InboxSyncScheduler.DEFAULT_INTERVAL, InboxSyncScheduler.DEFAULT_MAX_MEMBERS);
    }

    public static synchronized InboxRuntime get() {
        if (instance == null) {
            instance = new InboxRuntime(OpportunityExtensionClient.fromEnvironment());
        }
        return instance;
    }

    /** Starts a throttled background sync for the member who just signed in. Never throws or blocks. */
    public static void afterLogin(long memberId) {
        try {
            get().scheduler.request(memberId);
        } catch (RuntimeException | LinkageError e) {
            LOG.log(System.Logger.Level.WARNING, "로그인 후 알림함 동기화를 시작하지 못했어요: {0}",
                    e.getClass().getSimpleName());
        }
    }

    /** Stops the sync threads when the web application stops. Safe to call more than once. */
    public static void shutdown() {
        InboxRuntime current;
        synchronized (InboxRuntime.class) {
            current = instance;
            instance = null;
        }
        if (current != null) {
            current.pool.shutdownNow();
        }
    }

    public OpportunityInbox inbox() {
        return inbox;
    }

    public InboxSyncScheduler scheduler() {
        return scheduler;
    }

    /** false while JEBRIS_OPPORTUNITY_INBOX_ENABLED or the manifest is missing: only stored notices exist. */
    public boolean backendEnabled() {
        return backendEnabled;
    }
}

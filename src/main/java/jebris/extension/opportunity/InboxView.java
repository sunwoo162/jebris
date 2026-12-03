package jebris.extension.opportunity;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;
import jebris.extension.PreparationClient;

/**
 * Servlet-free presentation rules for the inbox screen and its JSON API (P2-C2).
 *
 * <p>Request values are only parsed here (filter, notification id); the member id always comes from the
 * session. Text is returned raw: the JSP escapes it with {@code H.e} and the script sets {@code textContent}.
 */
public final class InboxView {
    public static final int PAGE_SIZE = 50;
    private static final DateTimeFormatter CREATED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private InboxView() {
    }

    /** Only the exact value "unread" filters; anything else shows everything. */
    public static boolean unreadOnly(String filter) {
        return "unread".equals(filter);
    }

    /** A positive notification id, or 0 for anything missing, malformed or out of range. */
    public static long notificationId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,17}")) {
            return 0;
        }
        return Long.parseLong(value);
    }

    public static String kindLabel(String kind) {
        if (kind == null) {
            return "알림";
        }
        return switch (kind) {
            case "NEW_MATCH" -> "새 추천";
            case "DEADLINE_CHANGED" -> "마감 변경";
            case "DEADLINE_APPROACHING" -> "마감 임박";
            case "NEEDS_REVIEW" -> "확인 중";
            case "CANCELLED" -> "취소";
            case "RECONFIRMED" -> "다시 확인됨";
            default -> "알림";
        };
    }

    /** CSS-safe kind token for a class name: one of the known kinds or "OTHER". */
    public static String kindClass(String kind) {
        return "알림".equals(kindLabel(kind)) ? "OTHER" : kind;
    }

    /** Cancellation and deadline moves are announced with role="alert"; the rest politely. */
    public static boolean important(String kind) {
        return "CANCELLED".equals(kind) || "DEADLINE_CHANGED".equals(kind);
    }

    public static String created(Notification n) {
        return n.getCreatedAt() == null ? "" : n.getCreatedAt().format(CREATED);
    }

    /** "2026-12-13T23:59" → "12월 13일 23:59"; malformed values are shown as they are. */
    public static String deadline(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (!value.matches("\\d{4}-\\d{2}-\\d{2}(T\\d{2}:\\d{2})?")) {
            return value;
        }
        String text = Integer.parseInt(value.substring(5, 7)) + "월 " + Integer.parseInt(value.substring(8, 10)) + "일";
        return value.length() > 10 ? text + " " + value.substring(11) : text;
    }

    public static Map<String, Object> preparation(Notification n, Map<String, NotificationSnapshot> snapshots) {
        String kind = kindClass(n.getKind());
        String id = n.getOpportunityId();
        NotificationSnapshot latest = id == null ? null : snapshots.get(id);
        if (latest == null || latest.getMemberId() != n.getMemberId() || !id.equals(latest.getOpportunityId())
                || !"OPEN".equals(latest.getState()) || latest.getRevision() < n.getOpportunityRevision()) {
            return Map.of();
        }
        long revision = latest.getRevision();
        if (("NEW_MATCH".equals(kind) || "DEADLINE_CHANGED".equals(kind)
                || "DEADLINE_APPROACHING".equals(kind) || "RECONFIRMED".equals(kind))
                && PreparationClient.validOpportunity(id, revision)) {
            return Map.of("opportunityId", id, "revision", revision);
        }
        return Map.of();
    }

    public static Map<String, Object> item(Notification n) {
        return item(n, Map.of());
    }

    private static Map<String, Object> item(Notification n, Map<String, NotificationSnapshot> snapshots) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", n.getNotificationId());
        item.put("kind", kindClass(n.getKind()));
        item.put("kindLabel", kindLabel(n.getKind()));
        item.put("important", important(n.getKind()));
        item.put("title", n.getTitle());
        item.put("message", n.getMessage());
        item.put("deadline", deadline(n.getDeadlineAt()));
        item.put("createdAt", created(n));
        item.put("read", n.isRead());
        var preparation = preparation(n, snapshots);
        if (!preparation.isEmpty()) item.put("preparation", preparation);
        return item;
    }

    public static List<Map<String, Object>> items(List<Notification> rows) {
        return items(rows, Map.of());
    }

    public static List<Map<String, Object>> items(List<Notification> rows, Map<String, NotificationSnapshot> snapshots) {
        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Notification n : rows) {
            items.add(item(n, snapshots));
        }
        return items;
    }

    /**
     * Freshness line under the list. pending: a sync is running (the page may refresh once);
     * unavailable/failed: stored notices only, said gently; disabled: backend connection is off.
     */
    public static Map<String, Object> sync(InboxSyncScheduler.State state, boolean backendEnabled) {
        String code;
        String message;
        if (!backendEnabled) {
            code = "disabled";
            message = "공고 서버 연결이 아직 꺼져 있어요. 저장된 알림과 마감 알림만 보여 드려요.";
        } else {
            switch (state.status()) {
                case RUNNING -> {
                    code = "pending";
                    message = "새 알림을 확인하고 있어요.";
                }
                case AVAILABLE -> {
                    code = "ok";
                    message = "";
                }
                case UNAVAILABLE, FAILED -> {
                    code = "unavailable";
                    message = "지금은 새 알림을 확인하지 못했어요. 저장된 알림을 보여 드려요.";
                }
                default -> {
                    code = "never";
                    message = "";
                }
            }
        }
        Map<String, Object> sync = new LinkedHashMap<>();
        sync.put("state", code);
        sync.put("message", message);
        sync.put("running", state.status() == InboxSyncScheduler.Status.RUNNING);
        return sync;
    }
}

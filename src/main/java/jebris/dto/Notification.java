package jebris.dto;

import java.time.LocalDateTime;

/**
 * NOTIFICATION 테이블 한 행 (회원별 알림함).
 * noticeKey는 OpportunityBrief.Notice#key 그대로이며 (member_id, notice_key)는 유일하다.
 * kind: NEW_MATCH, DEADLINE_CHANGED, NEEDS_REVIEW, CANCELLED, DEADLINE_APPROACHING, RECONFIRMED
 */
public class Notification {

    private long notificationId;
    private long memberId;
    private String noticeKey;
    private String opportunityId;
    private long opportunityRevision;
    private String kind;
    private String title;
    private String message;
    /** 서울 기준 "yyyy-MM-dd" 또는 "yyyy-MM-ddTHH:mm". 없으면 null */
    private String deadlineAt;
    private String previousDeadlineAt;
    private LocalDateTime createdAt;
    private LocalDateTime readAt;

    public long getNotificationId() { return notificationId; }
    public void setNotificationId(long notificationId) { this.notificationId = notificationId; }

    public long getMemberId() { return memberId; }
    public void setMemberId(long memberId) { this.memberId = memberId; }

    public String getNoticeKey() { return noticeKey; }
    public void setNoticeKey(String noticeKey) { this.noticeKey = noticeKey; }

    public String getOpportunityId() { return opportunityId; }
    public void setOpportunityId(String opportunityId) { this.opportunityId = opportunityId; }

    public long getOpportunityRevision() { return opportunityRevision; }
    public void setOpportunityRevision(long opportunityRevision) { this.opportunityRevision = opportunityRevision; }

    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public String getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(String deadlineAt) { this.deadlineAt = deadlineAt; }

    public String getPreviousDeadlineAt() { return previousDeadlineAt; }
    public void setPreviousDeadlineAt(String previousDeadlineAt) { this.previousDeadlineAt = previousDeadlineAt; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getReadAt() { return readAt; }
    public void setReadAt(LocalDateTime readAt) { this.readAt = readAt; }

    public boolean isRead() {
        return readAt != null;
    }
}

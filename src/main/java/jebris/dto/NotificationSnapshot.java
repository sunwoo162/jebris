package jebris.dto;

import java.time.LocalDateTime;

/**
 * NOTIFICATION_OPPORTUNITY 테이블 한 행: 회원이 마지막으로 받은 기회 revision.
 * OpportunityBrief.change의 prior와 lastOpen을 복원하는 데 쓴다. 회원마다 따로 둔다.
 * deadlines는 서비스가 만든 JSON 배열이다 (빈 배열은 "[]").
 */
public class NotificationSnapshot {

    private long memberId;
    private String opportunityId;
    private long revision;
    /** OPEN, NEEDS_REVIEW, CANCELLED */
    private String state;
    private String title;
    private String deadlines;
    /** 마지막 OPEN revision. 없으면 0 */
    private long lastOpenRevision;
    private String lastOpenDeadlines;
    private LocalDateTime updatedAt;

    public long getMemberId() { return memberId; }
    public void setMemberId(long memberId) { this.memberId = memberId; }

    public String getOpportunityId() { return opportunityId; }
    public void setOpportunityId(String opportunityId) { this.opportunityId = opportunityId; }

    public long getRevision() { return revision; }
    public void setRevision(long revision) { this.revision = revision; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDeadlines() { return deadlines; }
    public void setDeadlines(String deadlines) { this.deadlines = deadlines; }

    public long getLastOpenRevision() { return lastOpenRevision; }
    public void setLastOpenRevision(long lastOpenRevision) { this.lastOpenRevision = lastOpenRevision; }

    public String getLastOpenDeadlines() { return lastOpenDeadlines; }
    public void setLastOpenDeadlines(String lastOpenDeadlines) { this.lastOpenDeadlines = lastOpenDeadlines; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}

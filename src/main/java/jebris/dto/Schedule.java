package jebris.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** SCHEDULE 테이블 한 행. status: PLANNED(예정), DONE(완료), CANCELED(취소) */
public class Schedule {

    /**
     * 시간 미정 표시. 스키마를 바꾸지 않으려고 그날 23:59:59를 '시간 미정'으로 쓴다.
     * 화면 입력(datetime-local)은 분 단위라 이 값과 겹치지 않고, 하루가 끝나야 '시간 지남'이 된다.
     */
    public static final LocalTime TIME_UNSET = LocalTime.of(23, 59, 59);

    private long scheduleId;
    private long memberId;
    private String title;
    private LocalDateTime startAt;
    private String memo;
    private String status;
    private LocalDateTime createdAt;

    public long getScheduleId() { return scheduleId; }
    public void setScheduleId(long scheduleId) { this.scheduleId = scheduleId; }

    public long getMemberId() { return memberId; }
    public void setMemberId(long memberId) { this.memberId = memberId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public LocalDateTime getStartAt() { return startAt; }
    public void setStartAt(LocalDateTime startAt) { this.startAt = startAt; }

    public String getMemo() { return memo; }
    public void setMemo(String memo) { this.memo = memo; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** 시간 미정 일정의 시작 시각 */
    public static LocalDateTime unsetOn(LocalDate day) {
        return day.atTime(TIME_UNSET);
    }

    public static boolean isTimeUnset(LocalDateTime t) {
        return t != null && t.toLocalTime().equals(TIME_UNSET);
    }

    public boolean isTimeUnset() {
        return isTimeUnset(startAt);
    }

    /** 예정 상태인데 시간이 지난 일정 */
    public boolean isOverdue() {
        return "PLANNED".equals(status) && startAt != null && startAt.isBefore(LocalDateTime.now());
    }
}

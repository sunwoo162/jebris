package jebris.dto;

import java.time.LocalTime;

/**
 * INTEREST_SETTING 테이블 한 행: 회원별 추천·브리핑·조용한 시간 설정 (서울 시각, 분 단위 0~1439).
 * 행이 없으면 {@link #defaults(long)}를 쓴다. 개인 설정이므로 백엔드로 보내지 않는다.
 */
public class InterestSettings {

    public static final int DEFAULT_BRIEFING_MINUTE = 7 * 60;
    public static final int DEFAULT_QUIET_START_MINUTE = 22 * 60;
    public static final int DEFAULT_QUIET_END_MINUTE = 7 * 60;

    private long memberId;
    /** 백엔드가 이 회원에게 준 기회를 새 추천(NEW_MATCH)으로 받을지 */
    private boolean recommendOn = true;
    private boolean briefingOn = true;
    private int briefingMinute = DEFAULT_BRIEFING_MINUTE;
    private boolean quietOn = true;
    private int quietStartMinute = DEFAULT_QUIET_START_MINUTE;
    private int quietEndMinute = DEFAULT_QUIET_END_MINUTE;
    /** 음성으로 읽기 (REQ-NOTI-014: 기본 꺼짐) */
    private boolean voiceOn;
    /** CRITICAL 알림만 조용한 시간에도 바로 보낼지 (기본 꺼짐, REQ-NOTI-012) */
    private boolean urgentInQuiet;

    public static InterestSettings defaults(long memberId) {
        InterestSettings s = new InterestSettings();
        s.memberId = memberId;
        return s;
    }

    /** 잘못된 값이면 IllegalArgumentException */
    public void validate() {
        if (memberId <= 0) {
            throw new IllegalArgumentException("Invalid member");
        }
        requireMinute(briefingMinute, "briefing");
        requireMinute(quietStartMinute, "quiet start");
        requireMinute(quietEndMinute, "quiet end");
        if (quietOn && quietStartMinute == quietEndMinute) {
            throw new IllegalArgumentException("Quiet hours need different start and end");
        }
    }

    private static void requireMinute(int minute, String name) {
        if (minute < 0 || minute >= 24 * 60) {
            throw new IllegalArgumentException("Invalid " + name + " time");
        }
    }

    public InterestSettings copy() {
        InterestSettings c = new InterestSettings();
        c.memberId = memberId;
        c.recommendOn = recommendOn;
        c.briefingOn = briefingOn;
        c.briefingMinute = briefingMinute;
        c.quietOn = quietOn;
        c.quietStartMinute = quietStartMinute;
        c.quietEndMinute = quietEndMinute;
        c.voiceOn = voiceOn;
        c.urgentInQuiet = urgentInQuiet;
        return c;
    }

    public LocalTime briefingTime() { return LocalTime.of(briefingMinute / 60, briefingMinute % 60); }
    public LocalTime quietStart() { return LocalTime.of(quietStartMinute / 60, quietStartMinute % 60); }
    public LocalTime quietEnd() { return LocalTime.of(quietEndMinute / 60, quietEndMinute % 60); }

    public long getMemberId() { return memberId; }
    public void setMemberId(long memberId) { this.memberId = memberId; }

    public boolean isRecommendOn() { return recommendOn; }
    public void setRecommendOn(boolean recommendOn) { this.recommendOn = recommendOn; }

    public boolean isBriefingOn() { return briefingOn; }
    public void setBriefingOn(boolean briefingOn) { this.briefingOn = briefingOn; }

    public int getBriefingMinute() { return briefingMinute; }
    public void setBriefingMinute(int briefingMinute) { this.briefingMinute = briefingMinute; }

    public boolean isQuietOn() { return quietOn; }
    public void setQuietOn(boolean quietOn) { this.quietOn = quietOn; }

    public int getQuietStartMinute() { return quietStartMinute; }
    public void setQuietStartMinute(int quietStartMinute) { this.quietStartMinute = quietStartMinute; }

    public int getQuietEndMinute() { return quietEndMinute; }
    public void setQuietEndMinute(int quietEndMinute) { this.quietEndMinute = quietEndMinute; }

    public boolean isVoiceOn() { return voiceOn; }
    public void setVoiceOn(boolean voiceOn) { this.voiceOn = voiceOn; }

    public boolean isUrgentInQuiet() { return urgentInQuiet; }
    public void setUrgentInQuiet(boolean urgentInQuiet) { this.urgentInQuiet = urgentInQuiet; }
}

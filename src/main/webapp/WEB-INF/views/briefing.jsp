<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="jebris.util.H, jebris.dto.Notification, jebris.dto.InterestSettings, jebris.service.BriefingService, jebris.service.BriefingSpeech, jebris.service.BriefingView, jebris.service.BriefingForm, jebris.extension.opportunity.InboxView, java.time.Instant, java.util.List" %>
<%
    String ctx = request.getContextPath();
    String pageTitle = "아침 브리핑";
    String activeMenu = "briefing";
    BriefingService.Today today = (BriefingService.Today) request.getAttribute("today");
    boolean dbError = request.getAttribute("dbError") != null;
    Instant now = (Instant) request.getAttribute("now");
    if (now == null) now = Instant.now();
    InterestSettings settings = today != null ? today.settings() : (InterestSettings) request.getAttribute("settings");
    if (settings == null) settings = InterestSettings.defaults(1);
    BriefingService.Briefing briefing = today == null ? null : today.briefing();
    BriefingService.Status status = today == null ? null : today.status();
    List<BriefingService.Delivery> immediate = today == null ? List.of() : today.immediate();
    boolean canSpeak = BriefingSpeech.canSpeak(settings, briefing, now);
    String speakBlocked = BriefingSpeech.gate(settings, briefing, now).message;
    String waiting = BriefingView.waiting(briefing, settings, status);
    boolean quietNow = status != null && status.quietNow();
    String quietEnds = status == null ? null : BriefingView.time(status.quietEndsAt());
    String headingDate = briefing == null ? "" : " · " + BriefingView.date(briefing.date());
    String quietUntil = quietEnds == null ? "" : " (" + quietEnds + "까지)";
%>
<!DOCTYPE html>
<html lang="ko">
<head>
<%@ include file="/WEB-INF/views/common/head.jspf" %>
<script src="<%= ctx %>/js/briefing.js" defer></script>
<style>
    .briefing-summary { font-size: 18px; line-height: 1.6; margin: 0 0 12px; }
    .briefing-note { color: var(--muted); font-size: 13px; margin: 8px 0 0; }
    .briefing-note:empty { display: none; }
    .briefing-items { list-style: none; padding: 0; margin: 12px 0 0; display: grid; gap: 8px; }
    .briefing-items li { border: 1px solid var(--line); border-radius: 10px; padding: 10px 12px; }
    .briefing-items .b-deadline { color: var(--muted); font-size: 13px; }
    .briefing-quiet { color: var(--warn); font-size: 13px; margin: 0 0 12px; }
    .briefing-settings .row { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; margin-bottom: 12px; }
    .briefing-settings input[type="time"] { padding: 6px 8px; border-radius: 8px; border: 1px solid var(--line-2); background: transparent; color: inherit; }
</style>
</head>
<body class="app-page">
<%@ include file="/WEB-INF/views/common/nav.jspf" %>

<main class="page page-narrow">
    <div class="page-head">
        <div>
            <p class="eyebrow">BRIEFING</p>
            <h1>아침 브리핑</h1>
            <p class="page-sub">정해 둔 시각에 새 추천·다가오는 마감을 한 번에 모아 드려요. 브리핑 문장은 규칙으로 만들어요.</p>
        </div>
    </div>

    <% if (dbError) { %>
        <div class="alert alert-error">데이터베이스에 연결하지 못했어요.</div>
    <% } %>

    <section class="panel card-section" id="briefingCard" data-api="<%= H.e(ctx) %>/api/briefing"
             data-can-speak="<%= canSpeak %>" data-load="1" aria-labelledby="briefingHeading">
        <h2 id="briefingHeading">오늘 브리핑<%= H.e(headingDate) %></h2>
        <% if (quietNow) { %>
            <p class="briefing-quiet">지금은 조용한 시간이에요<%= H.e(quietUntil) %>. 소리를 내지 않아요.</p>
        <% } %>
        <p class="briefing-summary" id="briefingSummary" aria-live="polite"><%= H.e(briefing == null ? waiting : briefing.summary()) %></p>
        <button type="button" class="btn btn-primary btn-sm" id="briefingPlay"<%= canSpeak ? "" : " hidden" %>>▶ 브리핑 읽어 주기</button>
        <p class="briefing-note" id="briefingNote"><%= H.e(briefing != null && !canSpeak ? speakBlocked : "") %></p>
        <% if (briefing != null && !briefing.items().isEmpty()) { %>
            <ul class="briefing-items" id="briefingItems">
                <% for (Notification n : briefing.items()) {
                       String deadline = InboxView.deadline(n.getDeadlineAt()); %>
                    <li>
                        <span class="badge"><%= H.e(InboxView.kindLabel(n.getKind())) %></span>
                        <span><%= H.e(n.getMessage()) %></span>
                        <% if (!deadline.isEmpty()) { %><div class="b-deadline">마감 <%= H.e(deadline) %></div><% } %>
                    </li>
                <% } %>
            </ul>
        <% } %>
    </section>

    <% if (!immediate.isEmpty()) { %>
        <section class="panel card-section" aria-labelledby="immediateHeading">
            <h2 id="immediateHeading">따로 알려 드릴 중요한 알림</h2>
            <ul class="briefing-items">
                <% for (BriefingService.Delivery d : immediate) { %>
                    <li role="alert">
                        <span class="badge"><%= H.e(InboxView.kindLabel(d.notification().getKind())) %></span>
                        <span><%= H.e(d.notification().getMessage()) %></span>
                    </li>
                <% } %>
            </ul>
            <p class="briefing-note"><a href="<%= ctx %>/inbox">알림함에서 모두 보기</a></p>
        </section>
    <% } %>

    <section class="panel card-section briefing-settings" id="settings" aria-labelledby="settingsHeading">
        <h2 id="settingsHeading">브리핑 설정</h2>
        <form method="post" action="<%= ctx %>/briefing" class="form">
            <input type="hidden" name="_csrf" value="<%= H.e(csrfToken) %>">
            <input type="hidden" name="action" value="settings">
            <div class="row">
                <label class="check"><input type="checkbox" name="briefingOn" value="on"<%= settings.isBriefingOn() ? " checked" : "" %>> 아침 브리핑 받기</label>
                <label for="briefingTime">시각</label>
                <input type="time" id="briefingTime" name="briefingTime" required value="<%= H.e(BriefingForm.hhmm(settings.getBriefingMinute())) %>">
            </div>
            <div class="row">
                <label class="check"><input type="checkbox" name="quietOn" value="on"<%= settings.isQuietOn() ? " checked" : "" %>> 조용한 시간</label>
                <label for="quietStart">시작</label>
                <input type="time" id="quietStart" name="quietStart" required value="<%= H.e(BriefingForm.hhmm(settings.getQuietStartMinute())) %>">
                <label for="quietEnd">끝</label>
                <input type="time" id="quietEnd" name="quietEnd" required value="<%= H.e(BriefingForm.hhmm(settings.getQuietEndMinute())) %>">
            </div>
            <div class="row">
                <label class="check"><input type="checkbox" name="voiceOn" value="on"<%= settings.isVoiceOn() ? " checked" : "" %>> 음성으로 읽기 (기본 꺼짐)</label>
            </div>
            <p class="briefing-note">음성으로 읽기를 켜면 "읽어 주기" 버튼을 눌렀을 때만 브리핑 문장을 음성으로 바꿔요. 조용한 시간에는 소리를 내지 않아요. 브리핑을 꺼도 알림은 알림함에 계속 쌓여요.</p>
            <div class="form-actions">
                <button type="submit" class="btn btn-primary">저장</button>
            </div>
        </form>
    </section>
</main>
</body>
</html>

<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="jebris.util.H, jebris.dto.Notification, jebris.dto.NotificationSnapshot, jebris.extension.opportunity.InboxView, java.util.List, java.util.Map" %>
<%
    String ctx = request.getContextPath();
    String pageTitle = "알림함";
    String activeMenu = "inbox";
    @SuppressWarnings("unchecked")
    List<Notification> notifications = (List<Notification>) request.getAttribute("notifications");
    @SuppressWarnings("unchecked")
    Map<String, Object> sync = (Map<String, Object>) request.getAttribute("sync");
    @SuppressWarnings("unchecked")
    Map<String, NotificationSnapshot> preparationSnapshots =
            (Map<String, NotificationSnapshot>) request.getAttribute("preparationSnapshots");
    if (preparationSnapshots == null) preparationSnapshots = Map.of();
    Object unreadAttr = request.getAttribute("unreadCount");
    int unreadCount = unreadAttr instanceof Integer ? (Integer) unreadAttr : 0;
    boolean unreadOnly = Boolean.TRUE.equals(request.getAttribute("unreadOnly"));
    boolean dbError = request.getAttribute("dbError") != null;
    String syncState = sync == null ? "never" : String.valueOf(sync.get("state"));
    String syncMessage = sync == null ? "" : String.valueOf(sync.get("message"));
    boolean syncRunning = sync != null && Boolean.TRUE.equals(sync.get("running"));
    String filterValue = unreadOnly ? "unread" : "all";
%>
<!DOCTYPE html>
<html lang="ko">
<head>
<%@ include file="/WEB-INF/views/common/head.jspf" %>
<script src="<%= H.e(ctx) %>/js/gestures.js" defer></script>
<script src="<%= H.e(ctx) %>/js/comparison-input.js" defer></script>
<script src="<%= H.e(ctx) %>/js/inbox-preparation.js" defer></script>
<script src="<%= H.e(ctx) %>/js/planning-kit.js" defer></script>
<script src="<%= H.e(ctx) %>/js/inbox-push.js" defer></script>
<script src="<%= H.e(ctx) %>/js/poster-links.js" defer></script>
<script src="<%= H.e(ctx) %>/js/vision.js" type="module"></script>
<style>
    .inbox-comparison { padding: 16px; margin-bottom: 14px; }
    #inboxPreparationPlanForm[hidden] { display: none; }
    #inboxPreparationPlanForm input { width: 7em; }
    .inbox-comparison-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 160px), 1fr)); gap: 12px; }
    .inbox-comparison-grid article { padding: 12px; border: 1px solid var(--line); border-radius: 10px; overflow-wrap: anywhere; }
    .inbox-comparison-grid article h3 { margin-top: 0; }
    .inbox-comparison-controls, .inbox-comparison-step-nav:not([hidden]) { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .inbox-comparison-preview { position: relative; max-width: 240px; margin-bottom: 10px; }
    .inbox-comparison-preview video { display: block; width: 100%; border-radius: 8px; }
    .inbox-comparison-preview canvas { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; }
    .inbox-comparison-controls { margin-bottom: 12px; }
    .inbox-comparison-grid ol { padding-inline-start: 1.3em; }
    .inbox-tabs { display: flex; gap: 6px; margin-bottom: 14px; }
    .inbox-tabs a { padding: 6px 14px; border-radius: 10px; color: var(--muted); text-decoration: none; border: 1px solid var(--line); }
    .inbox-tabs a.active { color: var(--accent); background: var(--accent-soft); border-color: transparent; }
    .inbox-sync { color: var(--muted); font-size: 13px; margin: 0 0 14px; }
    .inbox-sync:empty:not([role="status"]) { display: none; }
    .inbox-sync[role="status"]:empty { margin: 0; }
    .inbox-sync[data-state="unavailable"] { color: var(--warn); }
    .inbox-item.unread { border-color: var(--line-2); }
    .inbox-item:not(.unread) { opacity: 0.72; }
    .inbox-unread { font-size: 12px; font-weight: 700; color: var(--accent); }
    .inbox-item .h-head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
    .inbox-item .h-head time { color: var(--dim); font-size: 12px; margin-right: auto; }
    .inbox-message { margin: 0; line-height: 1.6; }
    .inbox-deadline { margin: 0; color: var(--muted); font-size: 13px; }
    .inbox-kind-CANCELLED { color: var(--danger); border-color: rgba(255, 122, 133, 0.45); }
    .inbox-kind-DEADLINE_CHANGED, .inbox-kind-DEADLINE_APPROACHING { color: var(--warn); border-color: rgba(251, 191, 119, 0.45); }
    .inbox-kind-NEW_MATCH, .inbox-kind-RECONFIRMED { color: var(--accent); border-color: rgba(95, 212, 234, 0.4); }
    .inbox-kind-NEEDS_REVIEW, .inbox-kind-OTHER { color: var(--muted); border-color: var(--line-2); }
</style>
</head>
<body class="app-page">
<%@ include file="/WEB-INF/views/common/nav.jspf" %>

<main class="page page-narrow" id="inboxPage" data-api="<%= H.e(ctx) %>/api/inbox"
      data-preparation-api="<%= H.e(ctx) %>/api/preparation" data-filter="<%= filterValue %>" data-running="<%= syncRunning %>">
    <div class="page-head">
        <div>
            <p class="eyebrow">INBOX</p>
            <h1>알림함</h1>
            <p class="page-sub">공고 변경·마감 알림이 최신순으로 저장돼요. 읽지 않은 알림 <b id="inboxUnreadCount"><%= unreadCount %></b>건</p>
        </div>
        <form method="post" action="<%= ctx %>/inbox" id="inboxReadAllForm"<%= unreadCount == 0 ? " hidden" : "" %>>
            <input type="hidden" name="_csrf" value="<%= H.e(csrfToken) %>">
            <input type="hidden" name="action" value="readAll">
            <input type="hidden" name="filter" value="<%= filterValue %>">
            <button type="submit" class="btn btn-ghost">모두 읽음</button>
        </form>
    </div>

    <% if (dbError) { %>
        <div class="alert alert-error">데이터베이스에 연결하지 못했어요.</div>
    <% } %>

    <p class="inbox-sync" id="inboxSync" data-state="<%= H.e(syncState) %>" aria-live="polite"><%= H.e(syncMessage) %></p>

    <p class="inbox-sync" id="inboxPreparationStatus" role="status"></p>
    <section id="posterIntake" data-api="<%= H.e(ctx) %>/api/inbox/poster" aria-label="포스터 공고 후보">
        <h2>포스터에서 공고 찾기</h2>
        <label>포스터 사진 <input type="file" id="posterImage" accept="image/png,image/jpeg"></label>
        <p>사진은 이 기기에서 처리해요. 주소 인식을 지원하지 않는 기기에서는 직접 입력해 주세요.</p>
        <label>인쇄된 HTTPS 주소 <input type="url" id="posterPrintedUrl" maxlength="1500"></label>
        <label>접수할 주소 <select id="posterLinks"></select></label>
        <button type="button" id="posterSubmit" class="btn btn-ghost" disabled>공고 후보 접수</button>
        <p id="posterStatus" role="status"></p>
    </section>

    <section id="inboxPush" data-api="<%= H.e(ctx) %>/api/inbox/push"
             data-worker="<%= H.e(ctx) %>/sw.js" aria-label="기기 알림" hidden>
        <button type="button" id="inboxPushConnect" class="btn btn-ghost btn-sm" disabled>이 기기 알림 연결</button>
        <button type="button" id="inboxPushDisconnect" class="btn btn-ghost btn-sm" disabled>이 기기 알림 해제</button>
        <p id="inboxPushStatus" role="status"></p>
    </section>

    <section class="panel inbox-comparison" id="inboxComparison" aria-labelledby="inboxComparisonTitle" hidden>
        <h2 id="inboxComparisonTitle" tabindex="-1">기획안 비교</h2>
        <p>이 체험은 시뮬레이션입니다. 실제 사용자 검증은 별도로 필요해요.</p>
        <div class="inbox-comparison-controls">
            <button type="button" class="btn btn-ghost btn-sm" id="inboxComparisonCamera" aria-pressed="false">제스처 켜기</button>
            <button type="button" class="btn btn-ghost btn-sm" id="inboxComparisonVoice">음성 명령</button>
        </div>
        <p class="inbox-sync" id="inboxComparisonInputStatus" role="status"></p>
        <div class="inbox-comparison-preview" id="inboxComparisonPreview" aria-hidden="true" hidden>
            <video id="camVideo" muted playsinline></video>
            <canvas id="camCanvas"></canvas>
        </div>
        <div id="inboxComparisonContent"></div>
    </section>

    <section class="panel inbox-comparison" id="inboxPreparationDetails" aria-labelledby="inboxPreparationTitle" hidden>
        <h2 id="inboxPreparationTitle" tabindex="-1">준비 일정·서류</h2>
        <button type="button" class="btn btn-ghost btn-sm" data-close-preparation>닫기</button>
        <h3>서류 체크리스트</h3>
        <div data-checklist aria-live="polite"></div>
        <h3>준비 일정</h3>
        <form id="inboxPreparationPlanForm" class="inbox-comparison-controls" method="get" hidden>
            <label>기준 마감 <select name="deadlineId" required></select></label>
            <label>공고 확인(분) <input name="requirementsMinutes" type="number" min="1" max="525600" required></label>
            <label>서류 준비(분) <input name="documentsMinutes" type="number" min="1" max="525600" required></label>
            <label>최종 확인(분) <input name="reviewMinutes" type="number" min="1" max="525600" required></label>
            <button class="btn btn-ghost btn-sm" type="submit">일정 계산</button>
        </form>
        <div data-schedule aria-live="polite"></div>
    </section>

    <nav class="inbox-tabs" aria-label="알림 필터">
        <a href="<%= ctx %>/inbox" class="<%= unreadOnly ? "" : "active" %>"<%= unreadOnly ? "" : " aria-current=\"page\"" %>>전체</a>
        <a href="<%= ctx %>/inbox?filter=unread" class="<%= unreadOnly ? "active" : "" %>"<%= unreadOnly ? " aria-current=\"page\"" : "" %>>읽지 않음</a>
    </nav>

    <div class="empty-state panel" id="inboxEmpty"<%= notifications == null || notifications.isEmpty() ? "" : " hidden" %>>
        <div class="empty-ring" aria-hidden="true"></div>
        <p><%= unreadOnly ? "읽지 않은 알림이 없어요." : "새 알림이 없어요." %></p>
    </div>

    <ul class="history-list" id="inboxList" aria-live="polite">
        <% if (notifications != null) { for (Notification n : notifications) {
               boolean read = n.isRead();
               String deadline = InboxView.deadline(n.getDeadlineAt());
               Map<String, Object> preparation = InboxView.preparation(n, preparationSnapshots); %>
            <li class="panel history-item inbox-item<%= read ? "" : " unread" %>" data-id="<%= n.getNotificationId() %>"<%= !read && InboxView.important(n.getKind()) ? " role=\"alert\"" : "" %>>
                <div class="h-head">
                    <span class="badge inbox-kind-<%= H.e(InboxView.kindClass(n.getKind())) %>"><%= H.e(InboxView.kindLabel(n.getKind())) %></span>
                    <% if (!read) { %><span class="inbox-unread">읽지 않음</span><% } %>
                    <time><%= H.e(InboxView.created(n)) %></time>
                    <% if (!read) { %>
                        <form method="post" action="<%= ctx %>/inbox" class="inbox-read-form">
                            <input type="hidden" name="_csrf" value="<%= H.e(csrfToken) %>">
                            <input type="hidden" name="action" value="read">
                            <input type="hidden" name="id" value="<%= n.getNotificationId() %>">
                            <input type="hidden" name="filter" value="<%= filterValue %>">
                            <button type="submit" class="btn btn-ghost btn-sm">읽음</button>
                        </form>
                    <% } %>
                    <% if (!preparation.isEmpty()) { %>
                        <button type="button" class="btn btn-ghost btn-sm inbox-prepare" hidden
                                data-opportunity="<%= H.e((String) preparation.get("opportunityId")) %>"
                                data-revision="<%= H.e(String.valueOf(preparation.get("revision"))) %>">기획안 열기</button>
                        <button type="button" class="btn btn-ghost btn-sm inbox-preparation-details" hidden
                                data-opportunity="<%= H.e((String) preparation.get("opportunityId")) %>"
                                data-revision="<%= H.e(String.valueOf(preparation.get("revision"))) %>">준비 일정·서류</button>
                    <% } %>
                </div>
                <p class="inbox-message"><%= H.e(n.getMessage()) %></p>
                <% if (!deadline.isEmpty()) { %><p class="inbox-deadline">마감 <%= H.e(deadline) %></p><% } %>
            </li>
        <% } } %>
    </ul>
</main>
</body>
</html>

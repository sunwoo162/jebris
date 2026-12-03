/*
 * 알림함 (P2-C2)
 *  1) 모든 화면: 상단 메뉴 '알림함' 배지에 읽지 않은 수를 보여 준다 (GET /api/inbox?view=count).
 *  2) 알림함 화면: 읽음·모두 읽음을 새로고침 없이 처리한다 (POST /api/inbox, X-CSRF-Token 헤더).
 *     스크립트가 꺼져 있으면 같은 폼이 _csrf 필드와 함께 /inbox로 제출된다.
 *  3) 백그라운드 동기화가 도는 중이면 잠시 뒤 목록을 한두 번 다시 읽는다.
 * 서버에서 온 글자는 모두 textContent로만 넣는다 (XSS 방지).
 */
(function () {
    'use strict';

    var MAX_REFRESH = 3;
    var REFRESH_MS = 3000;
    var csrfMeta = document.querySelector('meta[name="csrf-token"]');
    var csrfToken = csrfMeta ? csrfMeta.getAttribute('content') : '';

    function toast(msg, type) {
        if (window.jebrisToast) window.jebrisToast(msg, type);
    }

    function setBadge(count) {
        var badge = document.getElementById('inboxBadge');
        if (!badge) return;
        var n = Number(count) || 0;
        badge.textContent = n > 99 ? '99+' : String(n);
        badge.hidden = n <= 0;
        badge.setAttribute('aria-label', '읽지 않은 알림 ' + n + '건');
    }

    function getJson(url) {
        return fetch(url, { headers: { 'Accept': 'application/json' }, credentials: 'same-origin' })
            .then(function (res) {
                return res.json().then(function (body) {
                    if (!res.ok || !body.ok) throw new Error(body.error || '알림을 불러오지 못했어요.');
                    return body;
                });
            });
    }

    function postAction(api, params) {
        return fetch(api, {
            method: 'POST',
            credentials: 'same-origin',
            headers: {
                'Accept': 'application/json',
                'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
                'X-CSRF-Token': csrfToken
            },
            body: new URLSearchParams(params).toString()
        }).then(function (res) {
            return res.json().catch(function () { return {}; }).then(function (body) {
                if (!res.ok || !body.ok) throw new Error(body.error || '처리하지 못했어요.');
                return body;
            });
        });
    }

    function loadBadge() {
        var badge = document.getElementById('inboxBadge');
        if (!badge) return;
        var src = badge.getAttribute('data-src');
        if (!src) return;
        // 배지는 보조 정보라 실패해도 조용히 둔다.
        getJson(src).then(function (body) { setBadge(body.unreadCount); }).catch(function () {});
    }

    // ---------- 알림함 화면 ----------

    function initPage(page) {
        var api = page.getAttribute('data-api');
        var unreadOnly = page.getAttribute('data-filter') === 'unread';
        var list = document.getElementById('inboxList');
        var empty = document.getElementById('inboxEmpty');
        var countEl = document.getElementById('inboxUnreadCount');
        var readAllForm = document.getElementById('inboxReadAllForm');
        var syncEl = document.getElementById('inboxSync');

        var preparationApi = page.getAttribute('data-preparation-api');
        var preparationStatus = document.getElementById('inboxPreparationStatus');
        var preparationStates = new Map();

        function preparationKey(button) {
            return JSON.stringify([button.dataset.opportunity, button.dataset.revision]);
        }

        function updatePreparationButtons() {
            list.querySelectorAll('.inbox-prepare').forEach(function (button) {
                var state = preparationStates.get(preparationKey(button));
                button.hidden = !preparationApi;
                button.disabled = Boolean(state);
                button.textContent = state === 'ready' ? '준비 요청 완료' : state === 'pending' ? '요청 중…' : '준비 요청';
            });
        }

        list.addEventListener('click', function (event) {
            var button = event.target.closest ? event.target.closest('.inbox-prepare') : null;
            if (!button || !preparationApi) return;
            var key = preparationKey(button);
            if (preparationStates.has(key)) return;
            preparationStates.set(key, 'pending');
            updatePreparationButtons();
            if (preparationStatus) preparationStatus.textContent = '기획안 준비를 요청하고 있어요.';
            postAction(preparationApi, { opportunityId: button.dataset.opportunity, revision: button.dataset.revision })
                .then(function (body) {
                    if (body.state !== 'proposal_ready') throw new Error('준비 상태를 확인하지 못했어요.');
                    preparationStates.set(key, 'ready');
                    if (preparationStatus) preparationStatus.textContent = '준비 요청을 완료했어요.';
                })
                .catch(function (err) {
                    preparationStates.delete(key);
                    if (preparationStatus) preparationStatus.textContent = err.message;
                })
                .finally(updatePreparationButtons);
        });
        updatePreparationButtons();

        function setCount(count) {
            var n = Number(count) || 0;
            if (countEl) countEl.textContent = String(n);
            if (readAllForm) readAllForm.hidden = n <= 0;
            setBadge(n);
        }

        function refreshEmpty() {
            if (empty) empty.hidden = list.children.length > 0;
        }

        function markItemRead(li) {
            if (unreadOnly) {
                li.remove();
            } else {
                li.classList.remove('unread');
                li.removeAttribute('role');
                var marker = li.querySelector('.inbox-unread');
                if (marker) marker.remove();
                var form = li.querySelector('.inbox-read-form, .inbox-read-btn');
                if (form) form.remove();
            }
            refreshEmpty();
        }

        function readOne(li) {
            var id = li.getAttribute('data-id');
            return postAction(api, { action: 'read', id: id }).then(function (body) {
                markItemRead(li);
                setCount(body.unreadCount);
            }).catch(function (err) { toast(err.message, 'error'); });
        }

        function readAll() {
            return postAction(api, { action: 'readAll' }).then(function (body) {
                Array.prototype.slice.call(list.querySelectorAll('.inbox-item.unread')).forEach(markItemRead);
                setCount(body.unreadCount);
                toast(body.changed > 0 ? '알림 ' + body.changed + '건을 모두 읽음으로 표시했어요.' : '읽지 않은 알림이 없어요.', 'ok');
            }).catch(function (err) { toast(err.message, 'error'); });
        }

        list.addEventListener('submit', function (e) {
            var form = e.target;
            if (!form.classList || !form.classList.contains('inbox-read-form')) return;
            e.preventDefault();
            readOne(form.closest('.inbox-item'));
        });
        list.addEventListener('click', function (e) {
            var btn = e.target.closest ? e.target.closest('.inbox-read-btn') : null;
            if (!btn) return;
            readOne(btn.closest('.inbox-item'));
        });
        if (readAllForm) {
            readAllForm.addEventListener('submit', function (e) {
                e.preventDefault();
                readAll();
            });
        }

        function el(tag, className, text) {
            var node = document.createElement(tag);
            if (className) node.className = className;
            if (text !== undefined && text !== null) node.textContent = String(text);
            return node;
        }

        function renderItem(item) {
            var li = el('li', 'panel history-item inbox-item' + (item.read ? '' : ' unread'));
            li.setAttribute('data-id', String(item.id));
            if (!item.read && item.important) li.setAttribute('role', 'alert');
            var head = el('div', 'h-head');
            head.appendChild(el('span', 'badge inbox-kind-' + String(item.kind).replace(/[^A-Z_]/g, ''), item.kindLabel));
            if (!item.read) head.appendChild(el('span', 'inbox-unread', '읽지 않음'));
            head.appendChild(el('time', '', item.createdAt));
            if (!item.read) {
                var btn = el('button', 'btn btn-ghost btn-sm inbox-read-btn', '읽음');
                btn.type = 'button';
                head.appendChild(btn);
            }
            if (item.preparation) {
                var prepare = el('button', 'btn btn-ghost btn-sm inbox-prepare', '준비 요청');
                prepare.type = 'button';
                prepare.dataset.opportunity = item.preparation.opportunityId;
                prepare.dataset.revision = String(item.preparation.revision);
                head.appendChild(prepare);
            }
            li.appendChild(head);
            li.appendChild(el('p', 'inbox-message', item.message));
            if (item.deadline) li.appendChild(el('p', 'inbox-deadline', '마감 ' + item.deadline));
            return li;
        }

        function showSync(sync) {
            if (!syncEl || !sync) return;
            syncEl.setAttribute('data-state', sync.state || '');
            syncEl.textContent = sync.message || '';
        }

        // 동기화가 끝나면 새로 저장된 알림을 보여 준다. 실패해도 지금 보이는 목록은 그대로 둔다.
        function refresh(attempt) {
            setTimeout(function () {
                getJson(api + (unreadOnly ? '?filter=unread' : '')).then(function (body) {
                    list.textContent = '';
                    (body.items || []).forEach(function (item) { list.appendChild(renderItem(item)); });
                    updatePreparationButtons();
                    refreshEmpty();
                    setCount(body.unreadCount);
                    showSync(body.sync);
                    if (body.sync && body.sync.running && attempt + 1 < MAX_REFRESH) refresh(attempt + 1);
                }).catch(function () {
                    showSync({ state: 'unavailable', message: '지금은 새 알림을 확인하지 못했어요. 저장된 알림을 보여 드려요.' });
                });
            }, REFRESH_MS);
        }

        if (page.getAttribute('data-running') === 'true') refresh(0);
    }

    document.addEventListener('DOMContentLoaded', function () {
        var page = document.getElementById('inboxPage');
        if (page) {
            // 알림함 화면은 서버가 그린 수를 그대로 쓰고 배지 요청을 따로 보내지 않는다.
            var countEl = document.getElementById('inboxUnreadCount');
            setBadge(countEl ? countEl.textContent : 0);
            initPage(page);
        } else {
            loadBadge();
        }
    });
})();

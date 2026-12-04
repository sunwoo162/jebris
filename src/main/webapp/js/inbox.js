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
                    if (!res.ok || !body.ok) {
                        var error = new Error(body.error || '알림을 불러오지 못했어요.');
                        error.status = res.status;
                        throw error;
                    }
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
        var preparationPanel = document.getElementById('inboxPreparationDetails');
        var preparationDetails = preparationPanel && preparationApi && window.JebrisInboxPreparation
            && window.JebrisInboxPreparation.attach(preparationPanel, preparationApi, getJson, hasPreparationButton);

        function openPreparationDetails(ref, opener) {
            if (preparationDetails) preparationDetails.open({
                id: ref.dataset.opportunity, revision: ref.dataset.revision, key: preparationKey(ref)
            }, opener);
        }
        var comparison = document.getElementById('inboxComparison');
        var comparisonContent = document.getElementById('inboxComparisonContent');
        var comparisonTitle = document.getElementById('inboxComparisonTitle');
        var comparisonRequest = 0;
        var activeComparisonKey = null;
        var comparisonInput = window.JebrisComparisonInput && window.JebrisComparisonInput.attach({
            camera: document.getElementById('inboxComparisonCamera'),
            voice: document.getElementById('inboxComparisonVoice'),
            status: document.getElementById('inboxComparisonInputStatus'),
            preview: document.getElementById('inboxComparisonPreview')
        });

        function showComparison(receipt, button) {
            var revision = button.dataset.revision;
            activeComparisonKey = preparationKey(button);
            if (preparationDetails) preparationDetails.dismissOther(activeComparisonKey);
            var request = ++comparisonRequest;
            comparison.hidden = true;
            if (comparisonInput) comparisonInput.reset();
            preparationStatus.textContent = '기획안을 불러오고 있어요.';
            var query = new URLSearchParams({ view: 'compare', requestId: receipt.requestId });
            getJson(preparationApi + '?' + query).then(function (body) {
                if (request !== comparisonRequest) return;
                if (body.requestId !== receipt.requestId || String(body.revision) !== revision
                        || !Array.isArray(body.proposals) || body.proposals.length < 2) {
                    throw new Error('공고 버전이 달라요. 알림함을 새로고침해 주세요.');
                }
                comparisonContent.replaceChildren(el('p', '', body.role + ' · ' + body.goal));
                if (preparationDetails) {
                    var details = el('button', 'btn btn-ghost btn-sm', '준비 일정·서류');
                    details.type = 'button';
                    details.addEventListener('click', function () { openPreparationDetails(button, details); });
                    comparisonContent.appendChild(details);
                }
                var columns = el('div', 'inbox-comparison-grid');
                var current = el('article');
                current.appendChild(el('h3', '', '현재 방식'));
                current.appendChild(el('p', '', body.currentApproach));
                columns.appendChild(current);
                var trialSteps = body.proposals.map(function (proposal) {
                    var column = el('article');
                    column.appendChild(el('h3', '', proposal.title));
                    column.appendChild(el('p', '', proposal.tradeoffs));
                    var steps = el('ol');
                    var items = proposal.steps.map(function (step) {
                        var item = el('li', '', step);
                        steps.appendChild(item);
                        return item;
                    });
                    var finished = el('p', '', '이 대안은 앞 단계에서 끝났어요.');
                    finished.hidden = true;
                    column.appendChild(steps);
                    column.appendChild(finished);
                    appendComparisonNotes(column, '근거', proposal.evidence.map(function (item) {
                        return item.claim + ' · ' + item.evidenceRefs.join(', ');
                    }));
                    appendComparisonNotes(column, '가정 · 확인 필요', proposal.assumptions);
                    if (proposal.planningKit) {
                        if (!window.JebrisPlanningKit) throw new Error('개발 계획 표시를 불러오지 못했어요. 다시 시도해 주세요.');
                        window.JebrisPlanningKit.render(column, proposal.planningKit);
                    }
                    addProposalDecision(column, proposal, activeComparisonKey);
                    columns.appendChild(column);
                    return { list: steps, items: items, finished: finished };
                });
                addComparisonSteps(trialSteps);
                comparisonContent.appendChild(columns);
                comparison.hidden = false;
                preparationStatus.textContent = '';
                comparisonTitle.focus();
            }).catch(function (error) {
                if (request !== comparisonRequest) return;
                preparationStatus.textContent = error.message || '기획안을 불러오지 못했어요.';
            });
        }

        function addProposalDecision(column, proposal, key) {
            var choices = el('select');
            var actions = [['approve', '승인'], ['rework', '보완 요청'], ['reject', '거절'], ['defer', '보류']];
            var prompt = el('option', '', '결정 선택');
            prompt.value = '';
            choices.setAttribute('aria-label', proposal.title + ' 결정');
            choices.appendChild(prompt);
            actions.forEach(function (action) {
                var option = el('option', '', action[1]);
                option.value = action[0];
                choices.appendChild(option);
            });
            var submit = el('button', 'btn btn-ghost btn-sm', '결정 제출');
            submit.type = 'button';
            submit.disabled = true;
            var note = el('p', 'inbox-sync');
            note.setAttribute('role', 'status');
            choices.addEventListener('change', function () { submit.disabled = !choices.value; });
            submit.addEventListener('click', function () {
                if (comparison.hidden || activeComparisonKey !== key || !hasPreparationButton(key)) return;
                var decision = actions.find(function (action) { return action[0] === choices.value; });
                var consent = decision && decision[0] === 'approve' && window.JebrisPlanningKit
                    ? window.JebrisPlanningKit.approvalNote(proposal.planningKit) : '';
                if (!decision || !window.confirm(proposal.title + ' · ' + decision[1] + ' 결정을 제출할까요?' + (consent ? '\n' + consent : ''))) return;
                choices.disabled = submit.disabled = true;
                note.textContent = '결정을 기록하고 있어요.';
                postAction(preparationApi, { view: 'decision', proposalId: proposal.proposalId,
                    version: proposal.version, digest: proposal.digest, decision: decision[0] })
                    .then(function (body) {
                        if (body.createdTaskIds && body.createdTaskIds.length === 1) {
                            note.textContent = '결정이 기록됐어요. 개발 업무가 생성됐어요.';
                        } else if (body.pendingWorkIntentId) {
                            note.textContent = '결정이 기록됐어요. 개발 업무 생성이 대기 중이에요.';
                        } else {
                            note.textContent = '결정이 기록됐어요.';
                        }
                        if (decision[0] === 'defer') {
                            choices.value = '';
                            choices.disabled = false;
                        }
                    }).catch(function (error) {
                        note.textContent = error.message || '결정을 기록하지 못했어요.';
                        choices.disabled = submit.disabled = false;
                    });
            });
            var controls = el('div', 'inbox-comparison-controls');
            controls.appendChild(choices);
            controls.appendChild(submit);
            column.appendChild(controls);
            column.appendChild(note);
        }

        function addComparisonSteps(trials) {
            var count = Math.max.apply(null, trials.map(function (trial) { return trial.items.length; }));
            var step = 0;
            var guided = false;
            var controls = el('div', 'inbox-comparison-controls');
            var toggle = el('button', 'btn btn-ghost btn-sm');
            var navigation = el('div', 'inbox-comparison-step-nav');
            var previous = el('button', 'btn btn-ghost btn-sm', '이전 단계');
            var next = el('button', 'btn btn-ghost btn-sm', '다음 단계');
            var progress = el('span');
            toggle.type = previous.type = next.type = 'button';
            progress.setAttribute('role', 'status');
            navigation.appendChild(previous);
            navigation.appendChild(progress);
            navigation.appendChild(next);
            controls.appendChild(toggle);
            controls.appendChild(navigation);
            comparisonContent.appendChild(controls);

            function update() {
                toggle.textContent = guided ? '전체 보기' : '단계별 보기';
                navigation.hidden = !guided;
                previous.disabled = step === 0;
                next.disabled = step === count - 1;
                progress.textContent = (step + 1) + ' / ' + count + ' 단계';
                trials.forEach(function (trial) {
                    trial.list.hidden = guided && step >= trial.items.length;
                    trial.finished.hidden = !trial.list.hidden;
                    trial.list.start = guided ? step + 1 : 1;
                    trial.items.forEach(function (item, index) {
                        item.hidden = guided && index !== step;
                    });
                });
            }

            function navigate(action) {
                if (action === 'all' || action === 'guided') {
                    guided = action === 'guided';
                    step = 0;
                } else if (guided) {
                    var offset = action === 'next' ? 1 : -1;
                    step = Math.max(0, Math.min(count - 1, step + offset));
                } else if (action === 'next') {
                    guided = true;
                    step = 0;
                }
                update();
            }

            toggle.addEventListener('click', function () { navigate(guided ? 'all' : 'guided'); });
            previous.addEventListener('click', function () { navigate('previous'); });
            next.addEventListener('click', function () { navigate('next'); });
            if (comparisonInput) comparisonInput.activate(navigate);
            update();
        }

        function appendComparisonNotes(column, label, notes) {
            if (!notes.length) return;
            column.appendChild(el('h4', '', label));
            var items = el('ul');
            notes.forEach(function (note) { items.appendChild(el('li', '', note)); });
            column.appendChild(items);
        }

        function preparationReceipt(body) {
            if (body.state !== 'proposal_ready' || typeof body.requestId !== 'string') {
                throw new Error('준비 요청을 확인하지 못했어요.');
            }
            return { requestId: body.requestId };
        }

        function preparationKey(button) {
            return JSON.stringify([button.dataset.opportunity, button.dataset.revision]);
        }

        function hasPreparationButton(key) {
            return Array.prototype.some.call(list.querySelectorAll('.inbox-prepare'), function (button) {
                return preparationKey(button) === key;
            });
        }

        function updatePreparationButtons() {
            list.querySelectorAll('.inbox-preparation-details').forEach(function (button) {
                button.hidden = !preparationDetails;
            });
            if (preparationDetails) preparationDetails.refresh();
            list.querySelectorAll('.inbox-prepare').forEach(function (button) {
                var state = preparationStates.get(preparationKey(button));
                button.hidden = !preparationApi;
                button.disabled = state === 'pending';
                button.textContent = state === 'pending' ? '요청 중…' : state ? '기획안 비교' : '기획안 열기';
            });
        }

        list.addEventListener('click', function (event) {
            var details = event.target.closest ? event.target.closest('.inbox-preparation-details') : null;
            if (details) {
                openPreparationDetails(details, details);
                return;
            }
            var button = event.target.closest ? event.target.closest('.inbox-prepare') : null;
            if (!button || !preparationApi) return;
            var key = preparationKey(button);
            var state = preparationStates.get(key);
            if (state === 'pending') return;
            if (state) {
                showComparison(state, button);
                return;
            }
            preparationStates.set(key, 'pending');
            updatePreparationButtons();
            preparationStatus.textContent = '저장된 기획안을 확인하고 있어요.';
            var params = { opportunityId: button.dataset.opportunity, revision: button.dataset.revision };
            var query = new URLSearchParams({ view: 'lookup', opportunityId: params.opportunityId, revision: params.revision });
            getJson(preparationApi + '?' + query)
                .catch(function (error) {
                    if (error.status !== 404) throw error;
                    return null;
                })
                .then(function (receipt) {
                    if (!hasPreparationButton(key)) {
                        preparationStates.delete(key);
                        preparationStatus.textContent = '공고가 바뀌었어요. 최신 알림에서 다시 확인해 주세요.';
                        return;
                    }
                    if (receipt) {
                        var ready = preparationReceipt(receipt);
                        preparationStates.set(key, ready);
                        showComparison(ready, button);
                        return;
                    }
                    preparationStatus.textContent = '기획안 준비를 요청하고 있어요.';
                    return postAction(preparationApi, { opportunityId: params.opportunityId, revision: params.revision })
                        .then(function (body) {
                            preparationStates.set(key, preparationReceipt(body));
                            preparationStatus.textContent = '준비 요청을 완료했어요.';
                        });
                })
                .catch(function (err) {
                    preparationStates.delete(key);
                    preparationStatus.textContent = err.message;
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
            if (preparationDetails) preparationDetails.refresh();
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
                var prepare = el('button', 'btn btn-ghost btn-sm inbox-prepare', '기획안 열기');
                prepare.type = 'button';
                prepare.dataset.opportunity = item.preparation.opportunityId;
                prepare.dataset.revision = String(item.preparation.revision);
                head.appendChild(prepare);
                var details = el('button', 'btn btn-ghost btn-sm inbox-preparation-details', '준비 일정·서류');
                details.type = 'button';
                details.dataset.opportunity = prepare.dataset.opportunity;
                details.dataset.revision = prepare.dataset.revision;
                head.appendChild(details);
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
                    if (activeComparisonKey && !hasPreparationButton(activeComparisonKey)) {
                        comparisonRequest++;
                        activeComparisonKey = null;
                        comparison.hidden = true;
                        if (comparisonInput) comparisonInput.reset();
                        comparisonContent.replaceChildren();
                        preparationStatus.textContent = '공고가 바뀌었어요. 최신 알림에서 기획안을 다시 확인해 주세요.';
                    }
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

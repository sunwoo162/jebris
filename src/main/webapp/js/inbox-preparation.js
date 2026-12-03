(function () {
    'use strict';

    var documents = { recommendation_letter: '추천서', consent_form: '동의서', certificate: '증명서' };
    var statuses = { required: '필요해요', not_required: '필요 없어요', unknown: '확인이 필요해요' };
    var deadlineTypes = {
        application: '접수 마감', school_nomination: '학교 추천 마감',
        guardian_consent: '보호자 동의 마감', document_submission: '서류 제출 마감'
    };
    var stages = { requirements: '공고 확인', documents: '서류 준비', review: '최종 확인' };
    var seoulTime = new Intl.DateTimeFormat('ko-KR', {
        dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Seoul'
    });

    function node(tag, text) {
        var element = document.createElement(tag);
        if (text !== undefined) element.textContent = text;
        return element;
    }

    function dateTime(value) {
        return seoulTime.format(new Date(value));
    }

    function deadlineText(deadline) {
        if (deadline.state === 'unknown') return '확인이 필요해요';
        return deadline.precision === 'date' ? deadline.date + ' (시각 미확인)' : dateTime(deadline.datetime);
    }

    function checklistRows(body) {
        var list = node('ul');
        body.items.forEach(function (item) {
            var dates = item.relatedDeadlines.map(deadlineText);
            var text = documents[item.type] + ' · ' + statuses[item.status];
            if (item.status === 'required' && dates.length) text += ' · ' + dates.join(', ');
            if (item.evidenceRefs.length) text += ' · 근거 ' + item.evidenceRefs.join(', ');
            list.appendChild(node('li', text));
        });
        var nominations = body.schoolNominationDeadlines.map(deadlineText);
        return [list, node('p', '학교 추천 마감 · ' + nominations.join(', '))];
    }

    function scheduleRows(body) {
        var list = node('ol');
        body.stages.forEach(function (stage) {
            list.appendChild(node('li', stages[stage.id] + ' · ' + dateTime(stage.startsAt) + ' → ' + dateTime(stage.endsAt)));
        });
        return [
            node('p', '준비 마감 · ' + dateTime(body.planningCutoffAt) + ' (한국 시간)'),
            node('p', body.cutoffBasis === 'start_of_deadline_date'
                ? '공식 마감 시각이 없어 마감일 00:00부터 거꾸로 계산했어요. 개인 일정은 반영하지 않았어요.'
                : '입력한 시간으로 계산한 예상 일정이에요. 개인 일정은 반영하지 않았어요.'),
            list
        ];
    }

    function attach(panel, api, getJson, isCurrent) {
        var form = panel.querySelector('form');
        var deadline = form.elements.deadlineId;
        var checklist = panel.querySelector('[data-checklist]');
        var schedule = panel.querySelector('[data-schedule]');
        var calculate = form.querySelector('button');
        var title = panel.querySelector('h2');
        var active = null;
        var opener = null;
        var planRequest = 0;

        function request(view, opportunity, fields) {
            var query = new URLSearchParams({ view: view, opportunityId: opportunity.id, revision: opportunity.revision });
            Object.keys(fields || {}).forEach(function (key) { query.set(key, fields[key]); });
            return getJson(api + '?' + query).then(function (body) {
                if (body.opportunityId !== opportunity.id || String(body.revision) !== opportunity.revision) {
                    var error = new Error('공고가 바뀌었어요. 최신 알림에서 다시 확인해 주세요.');
                    error.status = 409;
                    throw error;
                }
                return body;
            });
        }

        function current(opportunity) {
            return active === opportunity && isCurrent(opportunity.key);
        }

        function close(restoreFocus) {
            active = null;
            panel.hidden = true;
            if (restoreFocus && opener && opener.isConnected) opener.focus();
            opener = null;
        }

        function failed(error, opportunity, region) {
            if (!current(opportunity)) return;
            if (error.status === 409) {
                active = null;
                form.hidden = true;
                checklist.textContent = '';
                schedule.textContent = error.message;
            } else {
                region.textContent = error.message;
            }
        }

        function open(opportunity, button) {
            active = opportunity;
            opener = button;
            form.reset();
            form.hidden = true;
            calculate.disabled = false;
            deadline.replaceChildren();
            panel.hidden = false;
            title.textContent = '준비 일정·서류 · ' + opportunity.id;
            title.focus();
            checklist.textContent = '서류를 확인하고 있어요.';
            schedule.textContent = '확정된 마감을 확인하고 있어요.';

            request('checklist', opportunity).then(function (body) {
                if (current(opportunity)) checklist.replaceChildren.apply(checklist, checklistRows(body));
            }).catch(function (error) {
                failed(error, opportunity, checklist);
            });
            request('deadlines', opportunity).then(function (body) {
                if (!current(opportunity)) return;
                if (body.title) title.textContent = '준비 일정·서류 · ' + body.title;
                body.deadlines.forEach(function (item) {
                    var option = node('option', (deadlineTypes[item.type] || '공고 마감') + ' · ' + deadlineText(item));
                    option.value = item.deadlineId;
                    deadline.appendChild(option);
                });
                form.hidden = body.deadlines.length === 0;
                schedule.textContent = form.hidden ? '일정을 계산할 확정 마감이 없어요.' : '';
            }).catch(function (error) {
                failed(error, opportunity, schedule);
            });
        }

        form.addEventListener('submit', function (event) {
            event.preventDefault();
            var opportunity = active;
            if (!opportunity || !current(opportunity) || !form.reportValidity() || calculate.disabled) return;
            var ticket = ++planRequest;
            calculate.disabled = true;
            schedule.textContent = '일정을 계산하고 있어요.';
            request('plan', opportunity, {
                deadlineId: deadline.value,
                requirementsMinutes: form.elements.requirementsMinutes.value,
                documentsMinutes: form.elements.documentsMinutes.value,
                reviewMinutes: form.elements.reviewMinutes.value
            }).then(function (body) {
                if (current(opportunity) && ticket === planRequest) schedule.replaceChildren.apply(schedule, scheduleRows(body));
            }).catch(function (error) {
                if (ticket === planRequest || error.status === 409) failed(error, opportunity, schedule);
            }).finally(function () {
                if (current(opportunity) && ticket === planRequest) calculate.disabled = false;
            });
        });
        form.addEventListener('input', function () {
            planRequest++;
            calculate.disabled = false;
            schedule.textContent = '';
        });
        panel.querySelector('[data-close-preparation]').addEventListener('click', function () { close(true); });
        return {
            open: open,
            refresh: function () { if (active && !current(active)) close(false); },
            dismissOther: function (key) { if (active && active.key !== key) close(false); }
        };
    }

    window.JebrisInboxPreparation = { attach: attach };
}());

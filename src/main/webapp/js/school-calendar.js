'use strict';
(function () {
    const form = document.getElementById('schoolCalendarForm');
    if (!form) return;
    const status = document.getElementById('schoolCalendarStatus');
    const buttons = form.querySelectorAll('button');
    async function load() {
        try {
            const response = await fetch(form.action, {credentials: 'same-origin', cache: 'no-store'});
            const data = await response.json();
            status.textContent = data.state === 'disabled' ? '학사일정 연결이 준비되지 않았어요.'
                : data.state === 'opted_out' ? '학교 정보를 저장하지 않고 있어요.'
                : data.state === 'complete' ? '학사일정을 확인했어요. 시험일에는 일상 추천 브리핑을 미뤄요.'
                : '학사일정을 확인하지 못했어요. 시험 일정은 직접 확인해 주세요.';
        } catch {
            status.textContent = '학사일정을 확인하지 못했어요.';
        }
    }
    form.addEventListener('submit', async event => {
        event.preventDefault();
        const action = event.submitter?.value;
        if (!['enable', 'disable'].includes(action)) return;
        const values = new FormData(form);
        values.set('action', action);
        for (const button of buttons) button.disabled = true;
        try {
            const response = await fetch(form.action, {
                method: 'POST', credentials: 'same-origin', body: new URLSearchParams(values),
                headers: {'X-CSRF-Token': document.querySelector('meta[name="csrf-token"]').content}
            });
            if (!response.ok) throw new Error();
            await load();
        } catch {
            status.textContent = '학교 설정을 저장하지 못했어요. 연결 상태를 확인해 주세요.';
        } finally {
            for (const button of buttons) button.disabled = false;
        }
    });
    load();
})();

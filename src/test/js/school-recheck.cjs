const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

async function main() {
    let calls = 0;
    let retry;
    let delay;
    const listeners = new Map();
    const summary = {};
    const alerts = [];
    const card = {getAttribute: name => name === 'data-load' ? '1' : '/api/briefing',
        appendChild: element => alerts.push(element)};
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../../main/webapp/js/briefing.js'), 'utf8'), {
        window: {addEventListener: (name, fn) => listeners.set(name, fn)},
        document: {getElementById: id => ({briefingCard: card, briefingSummary: summary})[id],
            querySelector: () => null, createElement: () => ({setAttribute() {}})},
        Date,
        setTimeout: (fn, ms) => { retry = fn; delay = ms; return 1; },
        clearTimeout: () => {},
        fetch: async () => {
            calls++;
            return {ok: true, json: async () => ({ok: true,
                nextCheckAt: calls === 1 ? new Date(Date.now() + 60_000).toISOString() : null,
                immediate: [{id: 1, title: '합성 긴급 마감', message: '오늘 확인해 주세요.'}],
                briefing: calls === 1 ? null : {summary: '합성 학사일정 확인 후 브리핑'}})};
        }
    });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(calls, 1);
    assert.ok(delay > 59_000 && delay <= 60_000);
    retry();
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(calls, 2);
    assert.equal(summary.textContent, '합성 학사일정 확인 후 브리핑');
    assert.equal(alerts.length, 1);
    assert.match(alerts[0].textContent, /합성 긴급 마감/);
    assert.ok(listeners.has('pagehide'));
    console.log('ok school calendar pending response schedules an on-page recheck');
}
main().catch(error => { console.error(error); process.exitCode = 1; });

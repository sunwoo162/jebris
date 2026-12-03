const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

class Element {
    constructor() {
        this.listeners = {};
        this.children = [];
        this.content = '';
    }
    set textContent(text) { this.content = text; this.children = []; }
    get textContent() { return this.content; }
    addEventListener(type, callback) { this.listeners[type] = callback; }
    replaceChildren(...children) { this.content = ''; this.children = children; }
    appendChild(child) { this.children.push(child); }
    reportValidity() { return true; }
    reset() {}
    focus() {}
}

const window = {};
vm.runInNewContext(fs.readFileSync('src/main/webapp/js/inbox-preparation.js', 'utf8'), {
    window, URLSearchParams, document: {createElement: () => new Element()}
});
const checklist = new Element(), schedule = new Element(), button = new Element(), form = new Element();
const close = new Element(), panel = new Element(), title = new Element();
form.elements = Object.fromEntries(['deadlineId', 'requirementsMinutes', 'documentsMinutes', 'reviewMinutes']
    .map(key => [key, new Element()]));
form.querySelector = () => button;
panel.querySelector = selector => ({
    form, '[data-checklist]': checklist, '[data-schedule]': schedule,
    h2: title, '[data-close-preparation]': close
}[selector]);

const requests = [];
function getJson(url) {
    return new Promise((resolve, reject) => requests.push({params: new URL(url, 'http://example.invalid').searchParams, resolve, reject}));
}
const ref = {id: 'OPP-1', revision: '2', key: 'current'};
let visibleKey = ref.key;
const ui = window.JebrisInboxPreparation.attach(panel, '/api/preparation', getJson, key => key === visibleKey);
const next = () => new Promise(resolve => setImmediate(resolve));
const response = data => ({opportunityId: ref.id, revision: 2, ...data});
const deadline = {deadlineId: 'DL-1', date: '2026-12-08', precision: 'date', type: 'application'};
const data = {items: [{type: 'certificate', status: 'unknown', relatedDeadlines: [], evidenceRefs: ['<b>literal</b>']}],
    schoolNominationDeadlines: [{state: 'unknown'}]};

(async () => {
    ui.open(ref, new Element());
    requests[0].resolve(response(data));
    requests[1].resolve(response({deadlines: [deadline], title: '합성 공고'}));
    await next();
    assert.match(checklist.children[0].children[0].textContent, /확인이 필요해요.*<b>literal<\/b>/);
    assert.equal(form.hidden, false);
    assert.match(title.textContent, /합성 공고/);
    for (const element of Object.values(form.elements)) element.value = '30';
    form.elements.deadlineId.value = deadline.deadlineId;
    form.listeners.submit({preventDefault() {}});
    assert.equal(requests[2].params.get('view'), 'plan');
    assert.equal(requests[2].params.get('documentsMinutes'), '30');
    assert.equal(requests[2].params.has('userRef'), false);
    form.listeners.input();
    requests[2].resolve(response({planningCutoffAt: '2026-12-07T15:00:00Z', cutoffBasis: 'start_of_deadline_date', stages: []}));
    await next();
    assert.equal(schedule.children.length, 0);
    form.listeners.submit({preventDefault() {}});
    requests[3].resolve(response({planningCutoffAt: '2026-12-07T15:00:00Z', cutoffBasis: 'start_of_deadline_date',
        stages: [{id: 'documents', startsAt: '2026-12-07T14:00:00Z', endsAt: '2026-12-07T14:30:00Z'}]}));
    await next();
    assert.match(schedule.children[1].textContent, /00:00/);
    assert.match(schedule.children[2].children[0].textContent, /서류 준비.*→/);
    form.listeners.submit({preventDefault() {}});
    form.listeners.input();
    requests[4].reject(Object.assign(new Error('공고가 바뀌었어요.'), {status: 409}));
    await next();
    assert.equal(form.hidden, true);
    assert.equal(checklist.textContent, '');
    assert.match(schedule.textContent, /공고가 바뀌었어요/);
    ui.open(ref, new Element());
    visibleKey = 'new';
    ui.refresh();
    assert.equal(panel.hidden, true);
    requests[5].resolve(response(data));
    requests[6].resolve(response({deadlines: [deadline]}));
    await next();
    assert.equal(form.hidden, true);
    console.log('ok inbox preparation schedule and checklist');
})().catch(error => { console.error(error); process.exitCode = 1; });

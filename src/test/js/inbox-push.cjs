const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {join} = require('node:path');
const vm = require('node:vm');

async function main() {
    const source = readFileSync(join(__dirname, '../../main/webapp/sw.js'), 'utf8');
    const manifestPath = join(__dirname, '../../main/webapp/manifest.webmanifest');
    const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
    const handlers = new Map();
    const notices = [];
    const opened = [];
    const scope = 'https://app.example.invalid/jebris/';
    const manifestUrl = new URL('manifest.webmanifest', scope);
    assert.equal(new URL(manifest.id, manifestUrl).href, scope);
    assert.equal(new URL(manifest.start_url, manifestUrl).href, scope);
    assert.equal(new URL(manifest.scope, manifestUrl).href, scope);
    assert.equal(manifest.display, 'standalone');
    for (const {src, sizes} of manifest.icons) {
        const icon = readFileSync(join(__dirname, '../../main/webapp', src));
        assert.equal(`${icon.readUInt32BE(16)}x${icon.readUInt32BE(20)}`, sizes);
    }
    const inboxUrl = scope + 'inbox';
    let windows = [];
    vm.runInNewContext(source, {
        URL,
        self: {
            addEventListener: (name, handler) => handlers.set(name, handler),
            registration: {
                scope,
                showNotification: async (title, options) => notices.push({title, options})
            },
            clients: {
                matchAll: async () => windows,
                openWindow: async url => opened.push(url)
            }
        }
    });
    const dispatch = async (name, event) => {
        let pending;
        handlers.get(name)({...event, waitUntil: promise => { pending = promise; }});
        await pending;
    };

    await dispatch('push', {data: {json() { throw new Error('invalid JSON'); }}});
    await dispatch('push', {data: {json: () => ({version: 1, eventId: '../other'})}});
    assert.equal(notices.length, 0);

    const data = {json: () => ({
        version: 1, eventId: 'event_1', title: '합성 개인 일정', url: 'https://other.example.invalid'
    })};
    await dispatch('push', {data});
    await dispatch('push', {data});
    assert.equal(notices.length, 2);
    for (const {title, options} of notices) {
        assert.equal(title, '제브리스');
        assert.equal(options.tag, 'jebris-inbox-event_1');
        assert.equal(options.renotify, false);
        assert.equal(JSON.stringify(options).includes('합성 개인 일정'), false);
        assert.equal(JSON.stringify(options).includes('other.example.invalid'), false);
    }

    let closed = 0;
    const notification = {tag: notices[0].options.tag, close: () => { closed += 1; }};
    await dispatch('notificationclick', {notification});
    assert.deepEqual(opened, [inboxUrl]);

    let focused = 0;
    windows = [{url: inboxUrl, focus: async () => { focused += 1; }}];
    await dispatch('notificationclick', {notification});
    assert.equal(focused, 1);
    assert.equal(closed, 2);
    assert.deepEqual(opened, [inboxUrl]);
    assert.deepEqual([...handlers.keys()], ['push', 'notificationclick']);
    await testEnrollment(scope);
    console.log('ok inbox push payload, notification tag, click scope and enrollment lifecycle');
}

async function testEnrollment(scope) {
    const source = readFileSync(join(__dirname, '../../main/webapp/js/inbox-push.js'), 'utf8');
    const device = '11111111-1111-4111-8111-111111111111';
    const state = new Map();
    const calls = [];
    const registeredDevices = [];
    let newDevices = 0;
    let browserKey = Buffer.alloc(65, 4);
    let account = 'a';
    const browser = (path, applicationServerKey = browserKey) => ({
        options: {applicationServerKey},
        toJSON: () => ({endpoint: 'https://push.example.invalid/' + path, keys: {p256dh: 'synthetic', auth: 'synthetic'}}),
        unsubscribe: async () => { calls.push(['unsubscribe']); native = null; return true; }
    });
    let native;
    let enabled = true;
    let clicking = false;
    let failRevoke = false;
    let failRegister = true;
    function control() {
        const element = {disabled: true};
        element.addEventListener = (name, fn) => {
            assert.equal(name, 'click');
            element.action = fn;
        };
        return element;
    }
    const registration = {
        scope,
        pushManager: {
            getSubscription: async () => native,
            subscribe: options => {
                assert.equal(clicking, true);
                assert.equal(options.userVisibleOnly, true);
                assert.equal(options.applicationServerKey.byteLength, 65);
                calls.push(['subscribe']);
                native = browser('initial');
                return Promise.resolve(native);
            }
        }
    };
    async function boot() {
        const panel = {hidden: true, dataset: {api: '/jebris/api/inbox/push', worker: '/jebris/sw.js'}};
        const connect = control();
        const disconnect = control();
        const status = {};
        const elements = {inboxPush: panel, inboxPushConnect: connect, inboxPushDisconnect: disconnect,
            inboxPushStatus: status};
        await vm.runInNewContext(source, {
            URL, URLSearchParams, atob,
            window: {PushManager: {}, isSecureContext: true, location: {href: scope + 'inbox'}},
            document: {getElementById: id => elements[id], querySelector: () => ({content: 'synthetic-csrf'})},
            navigator: {serviceWorker: {register: async () => registration, ready: Promise.resolve(registration),
                getRegistration: async () => registration}},
            localStorage: {getItem: key => state.get(key), setItem: (key, value) => state.set(key, value),
                removeItem: key => state.delete(key)},
            crypto: {randomUUID: () => newDevices++ === 0 ? device : '22222222-2222-4222-8222-222222222222'},
            fetch: async (path, options) => {
                assert.equal(path, panel.dataset.api);
                if (options.method !== 'POST') {
                    const publicKey = browserKey.toString('base64url');
                    return {ok: true, json: async () => ({ok: true, enabled, account, publicKey})};
                }
                assert.equal(options.headers['X-CSRF-Token'], 'synthetic-csrf');
                const fields = Object.fromEntries(options.body);
                if (fields.action === 'register') {
                    assert.equal(fields.vapidKey, browserKey.toString('base64url'));
                    registeredDevices.push(fields.deviceId);
                }
                calls.push([fields.action, fields.endpoint]);
                const failed = failRevoke && fields.action === 'revoke' || failRegister && fields.action === 'register';
                return {ok: !failed, json: async () => ({ok: true})};
            }
        });
        return {panel, connect, disconnect, status};
    }
    let ui = await boot();
    assert.equal(ui.panel.hidden, false);
    assert.deepEqual(calls, []);
    clicking = true;
    const pending = ui.connect.action();
    clicking = false;
    await pending;
    assert.deepEqual(calls, [['subscribe'], ['register', 'https://push.example.invalid/initial']]);
    assert.equal(state.size, 1);
    assert.equal(ui.disconnect.disabled, false);
    account = 'b';
    const pendingOtherAccount = await boot();
    assert.equal(pendingOtherAccount.connect.disabled, true);
    assert.equal(pendingOtherAccount.disconnect.disabled, true);
    account = 'a';
    browserKey = Buffer.alloc(65, 5);
    ui = await boot();
    await ui.connect.action();
    assert.match(ui.status.textContent, /해제한 뒤 다시 연결/);
    assert.equal(ui.disconnect.disabled, false);
    await ui.disconnect.action();
    assert.deepEqual(calls.slice(-2), [['revoke', undefined], ['unsubscribe']]);
    assert.equal(state.size, 0);

    failRegister = false;
    clicking = true;
    const retry = ui.connect.action();
    clicking = false;
    await retry;
    assert.equal(calls.at(-1)[0], 'register');
    assert.notEqual(registeredDevices[1], registeredDevices[0]);

    native = browser('rotated');
    await ui.connect.action();
    assert.deepEqual(calls.at(-1), ['register', 'https://push.example.invalid/rotated']);
    assert.equal(calls.filter(([action]) => action === 'subscribe').length, 2);
    assert.equal(registeredDevices[2], registeredDevices[1]);

    account = 'b';
    const otherAccount = await boot();
    assert.equal(otherAccount.connect.disabled, true);
    assert.equal(otherAccount.disconnect.disabled, true);
    assert.match(otherAccount.status.textContent, /다른 계정/);
    assert.equal(calls.at(-1)[0], 'register');
    account = 'a';

    browserKey = Buffer.alloc(65, 7);
    ui = await boot();
    const countBeforeKeyMismatch = calls.length;
    await ui.connect.action();
    assert.equal(calls.length, countBeforeKeyMismatch);
    assert.match(ui.status.textContent, /해제한 뒤 다시 연결/);

    failRevoke = true;
    await ui.disconnect.action();
    assert.ok(native);
    assert.equal(state.size, 1);

    enabled = false;
    failRevoke = false;
    ui = await boot();
    assert.equal(ui.connect.disabled, true);
    assert.equal(ui.disconnect.disabled, false);
    await ui.disconnect.action();
    assert.deepEqual(calls.slice(-2), [['revoke', undefined], ['unsubscribe']]);
    assert.equal(state.size, 0);
    assert.equal((await boot()).panel.hidden, true);
}

main().catch(error => {
    console.error(error);
    process.exitCode = 1;
});

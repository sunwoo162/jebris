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
    console.log('ok inbox push payload, notification tag and click scope');
}

main().catch(error => {
    console.error(error);
    process.exitCode = 1;
});

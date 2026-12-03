'use strict';

const tagPrefix = 'jebris-inbox-';
const eventIdPattern = /^[A-Za-z0-9_-]{1,80}$/u;
const inboxUrl = new URL('inbox', self.registration.scope).href;

self.addEventListener('push', event => {
    let payload;
    try {
        payload = event.data?.json();
    } catch {
        return;
    }
    if (!payload || payload.version !== 1 || typeof payload.eventId !== 'string'
            || !eventIdPattern.test(payload.eventId)) {
        return;
    }
    event.waitUntil(self.registration.showNotification('제브리스', {
        body: '새 알림이 도착했어요. 알림함에서 확인해 주세요.',
        tag: tagPrefix + payload.eventId,
        renotify: false
    }));
});

self.addEventListener('notificationclick', event => {
    if (!event.notification.tag.startsWith(tagPrefix)) return;
    event.notification.close();
    event.waitUntil(openInbox());
});

async function openInbox() {
    const windows = await self.clients.matchAll({type: 'window', includeUncontrolled: true});
    const inbox = windows.find(window => window.url === inboxUrl);
    return inbox ? inbox.focus() : self.clients.openWindow(inboxUrl);
}

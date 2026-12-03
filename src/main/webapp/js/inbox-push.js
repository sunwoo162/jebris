'use strict';

(async function () {
    const panel = document.getElementById('inboxPush');
    if (!panel || !window.isSecureContext || !navigator.serviceWorker || !window.PushManager) return;
    const csrf = document.querySelector('meta[name="csrf-token"]')?.content;
    if (!csrf) return;

    const connect = document.getElementById('inboxPushConnect');
    const disconnect = document.getElementById('inboxPushDisconnect');
    const status = document.getElementById('inboxPushStatus');
    const storageKey = 'jebris-push-device:' + panel.dataset.worker;
    let account;
    let registration;
    let subscription;
    let publicKey;
    let applicationServerKey;
    let enabled = false;

    function binding() {
        return JSON.parse(localStorage.getItem(storageKey) || 'null');
    }

    async function write(action, device, fields = {}) {
        const response = await fetch(panel.dataset.api, {
            method: 'POST',
            headers: {'X-CSRF-Token': csrf},
            body: new URLSearchParams({action, deviceId: device, ...fields}),
            credentials: 'same-origin',
            cache: 'no-store'
        });
        if (!response.ok || !(await response.json()).ok) throw new Error('push update failed');
    }

    function setBusy(busy) {
        const current = binding();
        const differentAccount = current && current.account !== account;
        connect.disabled = busy || !enabled || Boolean(differentAccount);
        disconnect.disabled = busy || !current || Boolean(differentAccount);
    }

    try {
        const response = await fetch(panel.dataset.api, {credentials: 'same-origin', cache: 'no-store'});
        if (!response.ok) return;
        const config = await response.json();
        if (!config.ok || typeof config.account !== 'string') return;
        account = config.account;
        const current = binding();
        if (current && current.account !== account) {
            panel.hidden = false;
            status.textContent = '다른 계정의 기기 알림을 먼저 해제해 주세요.';
            return;
        }
        if (!config.enabled && !current) return;
        const scope = new URL('./', new URL(panel.dataset.worker, window.location.href)).href;
        if (config.enabled) {
            publicKey = config.publicKey;
            applicationServerKey = Uint8Array.from(
                atob(publicKey.replace(/-/g, '+').replace(/_/g, '/')), character => character.charCodeAt(0));
            const installed = await navigator.serviceWorker.register(panel.dataset.worker);
            registration = await navigator.serviceWorker.ready;
            if (installed.scope !== scope || registration.scope !== scope) throw new Error('wrong push scope');
            enabled = true;
        } else {
            registration = await navigator.serviceWorker.getRegistration(panel.dataset.worker);
            if (registration?.scope !== scope) registration = null;
        }
        subscription = await registration?.pushManager.getSubscription();
        panel.hidden = false;
        setBusy(false);
    } catch {
        return;
    }

    connect.addEventListener('click', async () => {
        setBusy(true);
        try {
            const current = binding();
            if (current && current.account !== account) {
                status.textContent = '다른 계정의 기기 알림을 먼저 해제해 주세요.';
                return;
            }
            if (!current && subscription) {
                status.textContent = '이 브라우저의 기존 구독을 확인할 수 없어요. 브라우저에서 알림 권한을 초기화해 주세요.';
                return;
            }
            const device = current?.device || crypto.randomUUID();
            // 서버 응답이 유실되어도 생성한 계정이 이 기기의 구독을 해제할 수 있게 한다.
            if (!current) localStorage.setItem(storageKey, JSON.stringify({account, device}));
            if (subscription) {
                subscription = await registration.pushManager.getSubscription();
                if (!subscription) {
                    status.textContent = '알림 구독이 만료됐어요. 연결을 다시 눌러 주세요.';
                    return;
                }
            } else {
                // 권한 요청이 필요한 경우 클릭 이벤트 안에서 바로 subscribe를 호출한다.
                subscription = await registration.pushManager.subscribe({userVisibleOnly: true, applicationServerKey});
            }
            const browserKey = new Uint8Array(subscription.options.applicationServerKey ?? []);
            if (browserKey.length !== applicationServerKey.length
                    || !browserKey.every((byte, index) => byte === applicationServerKey[index])) {
                status.textContent = '알림 설정이 바뀌었어요. 기존 연결을 해제한 뒤 다시 연결해 주세요.';
                return;
            }
            const data = subscription.toJSON();
            await write('register', device, {
                endpoint: data.endpoint, p256dh: data.keys.p256dh, auth: data.keys.auth, vapidKey: publicKey
            });
            status.textContent = '이 기기의 알림 구독을 저장했어요.';
        } catch {
            status.textContent = '알림을 연결하지 못했어요. 권한을 확인하고 페이지를 새로고침해 주세요.';
        } finally {
            setBusy(false);
        }
    });

    disconnect.addEventListener('click', async () => {
        setBusy(true);
        try {
            const current = binding();
            if (!current || current.account !== account) return;
            await write('revoke', current.device);
            const latest = binding();
            if (latest?.account !== account || latest.device !== current.device) return;
            subscription = await registration?.pushManager.getSubscription();
            if (subscription && !(await subscription.unsubscribe())
                    && await registration.pushManager.getSubscription()) throw new Error('browser revoke failed');
            subscription = null;
            localStorage.removeItem(storageKey);
            status.textContent = '이 기기 알림을 해제했어요.';
        } catch {
            status.textContent = '알림 연결을 해제하지 못했어요. 다시 시도해 주세요.';
        } finally {
            setBusy(false);
        }
    });
})();

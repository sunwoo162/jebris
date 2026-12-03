/*
 * 아침 브리핑 (F-17)
 *  1) 메인 화면 카드(data-load="1"): GET /api/briefing 으로 오늘 브리핑 문장(규칙 문장, AI 0회)을 보여 준다.
 *  2) "브리핑 읽어 주기" 버튼: 누를 때만 POST /api/briefing action=speak (X-CSRF-Token) 로 음성을 받아 재생한다.
 *     버튼은 회원이 "음성으로 읽기"를 켰고 조용한 시간이 아닐 때만 보인다. 서버도 같은 규칙을 다시 검사한다.
 *  3) 자동 재생은 하지 않는다. 박수·제스처 "말 멈추기"(jebris:command stop)나 버튼을 다시 누르면 멈춘다.
 * 서버에서 온 글자는 모두 textContent로만 넣는다 (XSS 방지).
 */
(function () {
    'use strict';

    var card = document.getElementById('briefingCard');
    if (!card) return;

    var api = card.getAttribute('data-api');
    var csrfMeta = document.querySelector('meta[name="csrf-token"]');
    var csrfToken = csrfMeta ? csrfMeta.getAttribute('content') : '';
    var summary = document.getElementById('briefingSummary');
    var note = document.getElementById('briefingNote');
    var play = document.getElementById('briefingPlay');
    var audio = null;
    var busy = false;
    var recheck = null;
    var immediateSeen = new Set();
    window.addEventListener('pagehide', function () { clearTimeout(recheck); });

    function toast(msg, type) {
        if (window.jebrisToast) window.jebrisToast(msg, type);
    }

    function setNote(text) {
        if (note) note.textContent = text || '';
    }

    function setPlayable(on) {
        if (play) play.hidden = !on;
    }

    function render(body) {
        if (Array.isArray(body.immediate)) body.immediate.forEach(function (item) {
            if (!item || !Number.isSafeInteger(item.id) || immediateSeen.has(item.id)) return;
            immediateSeen.add(item.id);
            var alert = document.createElement('p');
            alert.setAttribute('role', 'status');
            alert.textContent = [item.label, item.title, item.message, item.deadline].filter(Boolean).join(' · ');
            card.appendChild(alert);
        });
        var b = body.briefing;
        if (summary) summary.textContent = b ? b.summary : (body.waiting || '');
        setPlayable(!!body.canSpeak);
        setNote(b && !body.canSpeak ? body.speakBlocked : '');
        clearTimeout(recheck);
        var next = Date.parse(body.nextCheckAt);
        if (Number.isFinite(next)) {
            recheck = setTimeout(load, Math.max(1000, Math.min(2147483647, next - Date.now())));
        }
    }

    function load() {
        fetch(api, { headers: { 'Accept': 'application/json' }, credentials: 'same-origin' })
            .then(function (res) {
                return res.json().then(function (body) {
                    if (!res.ok || !body.ok) throw new Error(body.error || '브리핑을 불러오지 못했어요.');
                    return body;
                });
            })
            .then(render)
            .catch(function (e) {
                if (summary) summary.textContent = e.message || '브리핑을 불러오지 못했어요.';
                setPlayable(false);
            });
    }

    function stop() {
        if (!audio) return false;
        audio.pause();
        audio = null;
        if (play) play.textContent = '▶ 브리핑 읽어 주기';
        return true;
    }

    function speak() {
        if (stop() || busy) return;
        busy = true;
        play.disabled = true;
        fetch(api, {
            method: 'POST',
            credentials: 'same-origin',
            headers: {
                'Accept': 'application/json',
                'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8',
                'X-CSRF-Token': csrfToken
            },
            body: new URLSearchParams({ action: 'speak' }).toString()
        }).then(function (res) {
            return res.json().catch(function () { return {}; }).then(function (body) {
                if (!res.ok || !body.ok) {
                    if (body.gate) { setPlayable(false); setNote(body.error); }
                    throw new Error(body.error || '음성을 만들지 못했어요.');
                }
                return body;
            });
        }).then(function (body) {
            var current = new Audio('data:audio/mpeg;base64,' + body.audio);
            audio = current;
            play.textContent = '■ 멈추기';
            current.addEventListener('ended', function () { if (audio === current) stop(); });
            current.addEventListener('error', function () { if (audio === current) stop(); });
            return current.play().catch(function () {
                stop();
                toast('브라우저가 소리 재생을 막았어요. 다시 눌러 주세요.', 'info');
            });
        }).catch(function (e) {
            toast(e.message, 'error');
        }).then(function () {
            busy = false;
            play.disabled = false;
        });
    }

    if (play) play.addEventListener('click', speak);
    window.addEventListener('jebris:command', function (e) {
        var d = e.detail || {};
        if (d.name === 'stop' && (d.phase === 'execute' || d.phase === 'confirmed')) stop();
    });

    if (card.getAttribute('data-load') === '1') load();
})();

/*
 * 명령 연결 (F-16) — 박수·제스처·Esc 입력을 명령으로 바꿔 실행하고, 인식 결과를 화면에 보여 준다.
 *
 *  규칙(디바운스·확인·되돌리기)은 commands-core.js, 여기는 브라우저 연결만 한다.
 *    JebrisCommands.input('gesture:wave', { source: 'motion' })   // 입력 넣기
 *    JebrisCommands.handle('summon', run, undo)                    // 명령에 기능 붙이기 (run이 false면 "할 일 없음")
 *    JebrisCommands.bind('clap:double', 'stop')                    // 박수 명령 바꾸기 (이 브라우저에 저장)
 *    JebrisCommands.setEnabled('gesture', false)                   // 박수/제스처 명령 끄기 (이 브라우저에 저장)
 *  화면(기회 카드·기획안 비교 등)은 이벤트를 구독하면 된다.
 *    window.addEventListener('jebris:command', function (e) { e.detail = { name, source, input, phase, target, label } });
 *    phase: execute | confirmed | pending | cancelled | undo | expired
 *  ※ card.select 는 "선택"일 뿐이다. 제스처만으로 승인을 확정하지 않는다 (REQ-JEB-023).
 *  카메라·마이크는 여기서 켜지 않는다 (clap.js · vision.js 담당).
 */
(function () {
    'use strict';

    var Core = window.JebrisCommandsCore;
    if (!Core) return;

    var KEY_CLAP = 'jebris.cmd.clap';
    var KEY_GESTURE = 'jebris.cmd.gesture';
    var KEY_BINDINGS = 'jebris.cmd.bindings';

    function load(key) { try { return localStorage.getItem(key); } catch (e) { return null; } }
    function save(key, value) { try { localStorage.setItem(key, value); } catch (e) { /* 저장소를 못 쓰면 이번 화면에서만 적용 */ } }

    var core = Core.createDispatcher({
        enabled: { clap: load(KEY_CLAP) !== '0', gesture: load(KEY_GESTURE) !== '0' },
        bindings: Core.parseBindings(load(KEY_BINDINGS))
    });
    var handlers = {};
    var expiryTimer = 0;

    // ---------- 인식 표시 (화면 아래 가운데) ----------
    var style = document.createElement('style');
    style.textContent =
        '.cmd-ind{position:fixed;left:50%;bottom:24px;transform:translateX(-50%);z-index:120;display:flex;gap:10px;align-items:center;' +
        'max-width:calc(100vw - 32px);padding:10px 14px;border-radius:12px;border:1px solid var(--line-2,#2a4466);' +
        'background:var(--panel-solid,#0f1a2b);color:var(--text,#e6eef7);font-size:14px;box-shadow:0 10px 30px rgba(0,0,0,.4)}' +
        '.cmd-ind[hidden]{display:none}.cmd-ind.warn{border-color:var(--warn,#fbbf77)}' +
        '.cmd-ind button{font:inherit;font-size:12px;padding:4px 10px;border-radius:8px;cursor:pointer;' +
        'border:1px solid var(--line-2,#2a4466);background:transparent;color:var(--accent,#5fd4ea)}' +
        '.cmd-toggles{display:flex;gap:14px;flex-wrap:wrap;margin-top:6px}';
    document.head.appendChild(style);

    var ind = document.createElement('div');
    ind.className = 'cmd-ind';
    ind.id = 'cmdIndicator';
    ind.setAttribute('role', 'status');
    ind.setAttribute('aria-live', 'polite');
    ind.hidden = true;
    var indText = document.createElement('span');
    ind.appendChild(indText);
    var hideTimer = 0;

    function button(text, fn) {
        var b = document.createElement('button');
        b.type = 'button';
        b.textContent = text;
        b.addEventListener('click', fn);
        return b;
    }

    /** buttons: 'confirm' = [실행][취소], 'undo' = [되돌리기] */
    function show(text, ms, buttons, warn) {
        if (!ind.parentNode && document.body) document.body.appendChild(ind);
        clearTimeout(hideTimer);
        while (ind.children.length > 1) ind.removeChild(ind.lastChild);
        indText.textContent = text;
        ind.classList.toggle('warn', !!warn);
        if (buttons === 'confirm') {
            ind.appendChild(button('실행', function () { process(core.confirm()); }));
            ind.appendChild(button('취소 (Esc)', function () { process(core.cancel()); }));
        } else if (buttons === 'undo') {
            ind.appendChild(button('되돌리기 (Esc)', function () { process(core.cancel()); }));
        }
        ind.hidden = false;
        hideTimer = setTimeout(function () { ind.hidden = true; }, ms || 2500);
    }

    function inputText(id) {
        var d = Core.INPUTS[id];
        return d ? d.emoji + ' ' + d.label : '버튼';
    }
    function commandText(name) { return (Core.COMMANDS[name] || {}).label || name; }

    function emit(r) {
        window.dispatchEvent(new CustomEvent('jebris:command', {
            detail: { name: r.name, source: r.source, input: r.input, phase: r.type, target: r.target || null, label: r.label || commandText(r.name) }
        }));
    }

    function run(name, kind, r) {
        var h = handlers[name];
        var fn = h && h[kind];
        if (!fn) return undefined;
        try { return fn(r); } catch (e) { if (window.console) console.error(e); return false; }
    }

    // ---------- 결과 처리 ----------
    function process(r) {
        if (!r) return r;
        var cfg = core.config;
        switch (r.type) {
            case 'execute':
            case 'confirmed': {
                clearTimeout(expiryTimer);
                var did = run(r.name, 'run', r);
                if (did === false) core.forgetLast();
                emit(r);
                if (did === false) {
                    if (r.source !== 'key') show(inputText(r.input) + ' → ' + commandText(r.name) + ' · 지금은 할 일이 없어요', 2000);
                } else {
                    var undoable = r.undoUntil && did !== false;
                    show(inputText(r.input) + ' → ' + commandText(r.name), undoable ? cfg.undoMs : 2500, undoable ? 'undo' : null);
                }
                break;
            }
            case 'pending':
                emit(r);
                show(inputText(r.input) + ' → ' + commandText(r.name) + '? 한 번 더 하면 실행돼요', cfg.confirmMs, 'confirm', true);
                clearTimeout(expiryTimer);
                expiryTimer = setTimeout(function () { process(core.tick()); }, cfg.confirmMs + 20);
                break;
            case 'cancelled':
                clearTimeout(expiryTimer);
                emit(r);
                show('취소했어요: ' + commandText(r.target), 2000);
                break;
            case 'undo':
                run(r.target, 'undo', r);
                emit(r);
                show('↩ 되돌렸어요: ' + commandText(r.target), 2000);
                break;
            case 'expired':
                emit(r);
                show('확인이 없어서 실행하지 않았어요: ' + commandText(r.name), 2000);
                break;
            case 'ignored':
                if (r.reason === 'pending') show('먼저 확인하거나 취소해 주세요: ' + commandText(r.target), 2000, 'confirm', true);
                break;
        }
        return r;
    }

    // ---------- 공개 API ----------
    var api = {
        input: function (inputId, meta) { return process(core.input(inputId, meta)); },
        knows: function (inputId) { return Object.prototype.hasOwnProperty.call(Core.INPUTS, inputId); },
        handle: function (name, runFn, undoFn) {
            if (!Core.COMMANDS[name]) return false;
            handlers[name] = { run: runFn, undo: undoFn };
            return true;
        },
        bind: function (inputId, name) {
            var ok = core.bind(inputId, name);
            if (ok) {
                var all = core.bindings(), changed = {};
                for (var k in all) if (all[k] !== Core.DEFAULT_BINDINGS[k]) changed[k] = all[k];
                save(KEY_BINDINGS, JSON.stringify(changed));
            }
            return ok;
        },
        bindings: function () { return core.bindings(); },
        setEnabled: function (category, on) {
            if (!core.setEnabled(category, on)) return false;
            save(category === 'clap' ? KEY_CLAP : KEY_GESTURE, on ? '1' : '0');
            syncToggles();
            return true;
        },
        isEnabled: function (category) { return core.isEnabled(category); },
        confirm: function () { return process(core.confirm()); },
        cancel: function () { return process(core.cancel()); },
        commands: Core.COMMANDS,
        inputs: Core.INPUTS
    };
    window.JebrisCommands = api;

    // Esc = 취소 (확인 대기 취소 → 방금 명령 되돌리기 → 진행 중인 듣기·말하기 취소)
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && !e.repeat) api.input('key:Escape', { source: 'key' });
    });

    // ---------- 켜기/끄기 스위치 (웹캠 패널 아래) ----------
    var toggles = {};
    function syncToggles() {
        if (toggles.clap) toggles.clap.checked = core.isEnabled('clap');
        if (toggles.gesture) toggles.gesture.checked = core.isEnabled('gesture');
    }
    function addToggles() {
        var panel = document.getElementById('visionPanel');
        if (!panel || document.getElementById('cmdToggles')) return;
        var wrap = document.createElement('div');
        wrap.className = 'cmd-toggles';
        wrap.id = 'cmdToggles';
        [['clap', '박수 명령 (호출)'], ['gesture', '제스처 명령 (멈춤·취소·카드)']].forEach(function (pair) {
            var label = document.createElement('label');
            label.className = 'check';
            var box = document.createElement('input');
            box.type = 'checkbox';
            box.id = pair[0] === 'clap' ? 'cmdClapToggle' : 'cmdGestureToggle';
            box.addEventListener('change', function () { api.setEnabled(pair[0], box.checked); });
            toggles[pair[0]] = box;
            label.appendChild(box);
            label.appendChild(document.createTextNode(' ' + pair[1]));
            wrap.appendChild(label);
        });
        panel.appendChild(wrap);
        syncToggles();
    }
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', addToggles);
    else addToggles();
})();

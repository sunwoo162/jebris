/*
 * 명령 연결 규칙 (F-16) — 화면·카메라·마이크 없이 도는 순수 로직
 *
 *  박수(소리/동작)·제스처·키 입력을 "이름 붙은 명령"으로 바꾸고, 오작동을 막는다.
 *    - 입력 id      : 'clap:double'(박수 소리), 'gesture:<gestures.js id>', 'key:Escape'
 *    - 명령 이름    : summon(호출) · stop(멈추기) · cancel(취소) · card.next/prev/select/dismiss
 *  오작동 방지
 *    - 신뢰도: meta.confidence 가 minConfidence 보다 낮으면 무시
 *    - 같은 입력 반복(inputDebounceMs) · 서로 다른 입력이 너무 붙어 옴(globalGapMs) → 무시
 *    - 되돌리기 어려운 명령(destructive)은 바로 실행하지 않고, confirmMs 안에 같은 입력을 한 번 더
 *      (또는 화면의 [확인])해야 실행. 시간이 지나면 저절로 없어진다.
 *    - 실행 뒤 undoMs 안에 취소 입력(Esc·손 흔들기)이 오면 방금 명령을 되돌린다(undo).
 *  이 파일은 DOM을 쓰지 않는다. 브라우저 연결은 commands.js, 테스트는 GestureCommandsTest(Node).
 *  ※ 제스처만으로 승인을 확정하는 명령은 만들지 않는다 (REQ-JEB-023).
 */
(function (root) {
    'use strict';

    var COMMANDS = {
        none: { label: '동작 안 함' },
        summon: { label: '제브리스 호출', undoable: true },
        stop: { label: '말 멈추기' },
        cancel: { label: '취소' },
        'card.next': { label: '다음 카드', undoable: true },
        'card.prev': { label: '이전 카드', undoable: true },
        'card.select': { label: '카드 선택', undoable: true },
        'card.dismiss': { label: '카드 닫기', undoable: true, destructive: true }
    };

    // category: clap | gesture | key  (clap·gesture는 사용자가 끌 수 있다. key는 늘 켜짐)
    var INPUTS = {
        'clap:double': { category: 'clap', label: '박수 소리 두 번', emoji: '👏' },
        'gesture:double_clap': { category: 'clap', label: '박수 동작 두 번', emoji: '👏' },
        'gesture:wave': { category: 'gesture', label: '손 흔들기', emoji: '👋' },
        'gesture:open_palm': { category: 'gesture', label: '손바닥 펴기', emoji: '✋' },
        'gesture:both_hands_up': { category: 'gesture', label: '양손 들기', emoji: '🙌' },
        'gesture:point': { category: 'gesture', label: '가리키기', emoji: '☝️' },
        'gesture:thumbs_up': { category: 'gesture', label: '엄지척', emoji: '👍' },
        'gesture:v_sign': { category: 'gesture', label: '브이', emoji: '✌️' },
        'key:Escape': { category: 'key', label: 'Esc 키', emoji: '⎋', locked: true }
    };

    var DEFAULT_BINDINGS = {
        'clap:double': 'summon',
        'gesture:double_clap': 'summon',
        'gesture:wave': 'cancel',
        'gesture:open_palm': 'stop',
        'gesture:both_hands_up': 'card.next',
        'gesture:point': 'card.prev',
        'gesture:thumbs_up': 'card.select',
        'gesture:v_sign': 'card.dismiss',
        'key:Escape': 'cancel'
    };

    var DEFAULT_CONFIG = {
        minConfidence: 0.6,     // meta.confidence(0~1)가 있을 때 이보다 낮으면 무시
        inputDebounceMs: 1500,  // 같은 입력이 이 시간 안에 또 오면 무시
        globalGapMs: 600,       // 서로 다른 명령 입력 사이 최소 간격 (취소 입력은 예외)
        confirmMs: 3000,        // 되돌리기 어려운 명령 확인 대기 시간
        undoMs: 4000            // 실행 뒤 취소 입력으로 되돌릴 수 있는 시간
    };

    function copy(src) { var o = {}; for (var k in src) if (Object.prototype.hasOwnProperty.call(src, k)) o[k] = src[k]; return o; }

    function createDispatcher(opts) {
        opts = opts || {};
        var now = typeof opts.now === 'function' ? opts.now : function () { return Date.now(); };
        var cfg = copy(DEFAULT_CONFIG);
        if (opts.config) for (var c in opts.config) if (Object.prototype.hasOwnProperty.call(cfg, c) && typeof opts.config[c] === 'number') cfg[c] = opts.config[c];
        var bindings = copy(DEFAULT_BINDINGS);
        var enabled = { clap: true, gesture: true, key: true };
        if (opts.enabled) {
            if (opts.enabled.clap === false) enabled.clap = false;
            if (opts.enabled.gesture === false) enabled.gesture = false;
        }
        if (opts.bindings) for (var b in opts.bindings) bind(b, opts.bindings[b]);

        var lastByInput = {};     // input id → 마지막으로 받아들인 시각
        var lastAcceptedAt = -1e15;
        var pending = null;       // { name, input, source, at, until }
        var lastExec = null;      // { name, input, source, at }

        function bind(inputId, name) {
            if (!INPUTS[inputId] || !COMMANDS[name]) return false;
            if (INPUTS[inputId].locked && name !== DEFAULT_BINDINGS[inputId]) return false;
            bindings[inputId] = name;
            return true;
        }

        function result(type, name, inputId, source, extra) {
            var r = { type: type, name: name || null, input: inputId, source: source || null };
            if (name && COMMANDS[name]) r.label = COMMANDS[name].label;
            if (extra) for (var k in extra) r[k] = extra[k];
            return r;
        }

        /** 시간 경과 처리. 확인 대기 중 명령이 만료되면 { type:'expired' } 반환, 아니면 null */
        function tick() {
            var t = now();
            if (pending && t >= pending.until) {
                var p = pending; pending = null;
                return result('expired', p.name, p.input, p.source);
            }
            if (lastExec && t - lastExec.at > cfg.undoMs) lastExec = null;
            return null;
        }

        function execute(name, inputId, source, t) {
            lastAcceptedAt = t;
            lastExec = COMMANDS[name].undoable ? { name: name, input: inputId, source: source, at: t } : null;
            return result('execute', name, inputId, source, COMMANDS[name].undoable ? { undoUntil: t + cfg.undoMs } : null);
        }

        /**
         * 입력 하나를 처리한다. meta = { source, confidence }
         * 반환 type: execute | pending | confirmed(=실행) | cancelled | undo | ignored(reason)  (expired는 tick()이 준다)
         */
        function input(inputId, meta) {
            meta = meta || {};
            var source = meta.source || (INPUTS[inputId] ? INPUTS[inputId].category : null);
            tick();   // 만료된 확인 대기·되돌리기 정리 (알림은 commands.js 타이머가 tick()으로 받는다)
            var t = now();
            var def = INPUTS[inputId];
            if (!def) return result('ignored', null, inputId, source, { reason: 'unknown' });
            if (!enabled[def.category]) return result('ignored', null, inputId, source, { reason: 'disabled' });
            var name = bindings[inputId];
            if (!name || name === 'none') return result('ignored', null, inputId, source, { reason: 'unbound' });
            if (typeof meta.confidence === 'number' && meta.confidence < cfg.minConfidence) {
                return result('ignored', name, inputId, source, { reason: 'low-confidence' });
            }

            // 취소 입력: 확인 대기 취소 → 방금 명령 되돌리기 → 그냥 취소 순서
            if (name === 'cancel') {
                if (t - (lastByInput[inputId] || -1e15) < Math.min(cfg.inputDebounceMs, 400)) {
                    return result('ignored', name, inputId, source, { reason: 'debounce' });
                }
                lastByInput[inputId] = t;
                if (pending) {
                    var p = pending; pending = null;
                    return result('cancelled', p.name, inputId, source, { target: p.name });
                }
                if (lastExec && t - lastExec.at <= cfg.undoMs) {
                    var u = lastExec; lastExec = null;
                    return result('undo', u.name, inputId, source, { target: u.name });
                }
                return execute('cancel', inputId, source, t);
            }

            // 확인 대기 중: 같은 입력이 다시 오면 확정, 다른 입력은 무시
            if (pending) {
                if (pending.input === inputId) {
                    var q = pending; pending = null;
                    lastByInput[inputId] = t;
                    var r = execute(q.name, inputId, source, t);
                    r.type = 'confirmed';
                    return r;
                }
                return result('ignored', name, inputId, source, { reason: 'pending', target: pending.name });
            }

            if (t - (lastByInput[inputId] || -1e15) < cfg.inputDebounceMs) {
                return result('ignored', name, inputId, source, { reason: 'debounce' });
            }
            if (t - lastAcceptedAt < cfg.globalGapMs) {
                return result('ignored', name, inputId, source, { reason: 'too-close' });
            }
            lastByInput[inputId] = t;

            if (COMMANDS[name].destructive) {
                lastAcceptedAt = t;
                pending = { name: name, input: inputId, source: source, at: t, until: t + cfg.confirmMs };
                return result('pending', name, inputId, source, { confirmUntil: pending.until });
            }
            return execute(name, inputId, source, t);
        }

        /** 화면 [확인] 버튼 — 확인 대기 중 명령을 실행 */
        function confirm() {
            var e = tick();
            if (!pending) return e || result('ignored', null, null, null, { reason: 'nothing-pending' });
            var p = pending; pending = null;
            var r = execute(p.name, p.input, 'button', now());
            r.type = 'confirmed';
            return r;
        }

        /** 실행했지만 실제로 한 일이 없을 때(핸들러가 false) — 되돌리기 대상에서 뺀다 */
        function forgetLast() { lastExec = null; }

        /** 화면 [취소]·[되돌리기] 버튼 — Esc와 같은 규칙 */
        function cancel() { return input('key:Escape', { source: 'button' }); }

        return {
            input: input,
            tick: tick,
            confirm: confirm,
            cancel: cancel,
            forgetLast: forgetLast,
            bind: bind,
            binding: function (inputId) { return bindings[inputId] || null; },
            bindings: function () { return copy(bindings); },
            setEnabled: function (category, on) {
                if (category !== 'clap' && category !== 'gesture') return false;
                enabled[category] = !!on;
                if (!on && pending && INPUTS[pending.input] && INPUTS[pending.input].category === category) pending = null;
                return true;
            },
            isEnabled: function (category) { return !!enabled[category]; },
            pending: function () { return pending ? copy(pending) : null; },
            config: cfg
        };
    }

    /** localStorage 등에 저장된 바인딩 JSON 문자열 → 알려진 입력·명령만 남긴 객체 */
    function parseBindings(text) {
        var out = {};
        if (typeof text !== 'string' || !text) return out;
        var obj;
        try { obj = JSON.parse(text); } catch (e) { return out; }
        if (!obj || typeof obj !== 'object') return out;
        for (var k in obj) {
            if (Object.prototype.hasOwnProperty.call(INPUTS, k) && typeof obj[k] === 'string' &&
                Object.prototype.hasOwnProperty.call(COMMANDS, obj[k]) && !INPUTS[k].locked) out[k] = obj[k];
        }
        return out;
    }

    var api = {
        COMMANDS: COMMANDS,
        INPUTS: INPUTS,
        DEFAULT_BINDINGS: DEFAULT_BINDINGS,
        DEFAULT_CONFIG: DEFAULT_CONFIG,
        createDispatcher: createDispatcher,
        parseBindings: parseBindings
    };
    if (typeof module !== 'undefined' && module.exports) module.exports = api;
    else root.JebrisCommandsCore = api;
})(typeof window !== 'undefined' ? window : this);

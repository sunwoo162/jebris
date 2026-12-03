/* Optional comparison inputs. They control only the open trial. */
(function () {
    'use strict';

    var gestureActions = new Map([
        ['both_hands_up', 'next'], ['point', 'previous'], ['wave', 'all']
    ]);
    var speechActions = new Map([
        ['다음', 'next'], ['다음 단계', 'next'],
        ['이전', 'previous'], ['이전 단계', 'previous'],
        ['전체 보기', 'all'], ['단계별 보기', 'guided']
    ]);

    function attach(controls) {
        var camera = controls.camera;
        var voice = controls.voice;
        var status = controls.status;
        var preview = controls.preview;
        var Speech = window.SpeechRecognition || window.webkitSpeechRecognition;
        var navigate = null;
        var activeCamera = null;
        var starting = false;
        var recognition = null;
        var generation = 0;

        voice.disabled = !Speech;
        if (!Speech) voice.title = '이 브라우저는 음성 인식을 지원하지 않아요.';

        function stopCamera() {
            if (activeCamera) activeCamera.stop();
            activeCamera = null;
            preview.hidden = true;
            camera.textContent = '제스처 켜기';
            camera.setAttribute('aria-pressed', 'false');
        }

        function reset() {
            generation++;
            navigate = null;
            stopCamera();
            if (recognition) {
                var previous = recognition;
                recognition = null;
                previous.abort();
            }
            voice.disabled = !Speech;
            status.textContent = '';
        }

        camera.addEventListener('click', async function () {
            if (!navigate || starting) return;
            if (activeCamera) {
                stopCamera();
                status.textContent = '';
                return;
            }
            var vision = window.JebrisVision;
            if (!vision) {
                status.textContent = '카메라 기능을 불러오지 못했어요. 버튼이나 키보드로 계속할 수 있어요.';
                return;
            }
            var attempt = generation;
            starting = true;
            camera.disabled = true;
            status.textContent = '카메라를 켜고 있어요.';
            try {
                await vision.start();
                if (attempt !== generation) {
                    vision.stop();
                    return;
                }
                activeCamera = vision;
                preview.hidden = false;
                camera.textContent = '제스처 끄기';
                camera.setAttribute('aria-pressed', 'true');
                status.textContent = '양손 들기: 다음 단계 · 가리키기: 이전 단계 · 손 흔들기: 전체 보기';
            } catch (error) {
                if (attempt === generation) status.textContent = '카메라를 사용할 수 없어요. 버튼이나 키보드로 계속할 수 있어요.';
            } finally {
                starting = false;
                camera.disabled = false;
            }
        });

        window.addEventListener('jebris:gesture', function (event) {
            var action = gestureActions.get(event.detail && event.detail.id);
            if (activeCamera && navigate && action) navigate(action);
        });

        voice.addEventListener('click', function () {
            if (!navigate || !Speech || recognition) return;
            var listener = new Speech();
            recognition = listener;
            listener.lang = 'ko-KR';
            listener.interimResults = false;
            listener.continuous = false;
            voice.disabled = true;
            status.textContent = '다음 단계, 이전 단계, 전체 보기 중 하나를 말해 주세요.';
            listener.onresult = function (event) {
                if (recognition !== listener || !navigate) return;
                var text = event.results[0][0].transcript.trim().replace(/[.!?。]+$/, '').trim().replace(/\s+/g, ' ');
                var action = speechActions.get(text);
                if (action) {
                    navigate(action);
                    status.textContent = '';
                } else {
                    status.textContent = '단계 이동 명령을 인식하지 못했어요.';
                }
            };
            listener.onerror = function () {
                if (recognition === listener) status.textContent = '음성 인식을 사용할 수 없어요. 버튼이나 키보드로 계속할 수 있어요.';
            };
            listener.onend = function () {
                if (recognition !== listener) return;
                recognition = null;
                voice.disabled = false;
            };
            try {
                listener.start();
            } catch (error) {
                listener.onerror();
                listener.onend();
            }
        });

        window.addEventListener('pagehide', function () {
            var move = navigate;
            reset();
            navigate = move;
        });
        return {
            activate: function (move) { reset(); navigate = move; },
            reset: reset
        };
    }

    window.JebrisComparisonInput = { attach: attach };
})();

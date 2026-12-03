'use strict';

(function () {
    function publicLink(raw) {
        try {
            if (typeof raw !== 'string' || raw.length > 1500 || !/^[\x21-\x7e]+$/.test(raw)) return null;
            const url = new URL(raw);
            if (url.protocol !== 'https:' || url.username || url.password || url.port || url.hash || url.search
                    || url.pathname.includes('%') || raw.includes('@')) return null;
            return url.href;
        } catch {
            return null;
        }
    }

    function fromText(text) {
        if (typeof text !== 'string' || text.length > 20_000) return [];
        return [...new Set((text.match(/https:\/\/[^\s<>"'\u3000]+/g) || []).map(publicLink).filter(Boolean))];
    }

    async function readImage(blob, platform = window) {
        if (!blob || blob.size > 5 * 1024 * 1024 || !['image/png', 'image/jpeg'].includes(blob.type)) {
            throw new Error('5MB 이하 PNG·JPEG 사진을 골라 주세요.');
        }
        const image = await platform.createImageBitmap(blob);
        try {
            if (image.width * image.height > 16_000_000) throw new Error('사진 크기를 줄여 주세요.');
            const found = [];
            if (platform.BarcodeDetector) {
                try {
                    const detector = new platform.BarcodeDetector({formats: ['qr_code']});
                    for (const code of await detector.detect(image)) found.push(code.rawValue);
                } catch { /* 인쇄 주소나 직접 입력으로 이어간다. */ }
            }
            if (platform.TextDetector) {
                try {
                    for (const line of await new platform.TextDetector().detect(image)) found.push(line.rawValue);
                } catch { /* QR 결과는 유지한다. */ }
            }
            return fromText(found.join('\n'));
        } finally {
            image.close();
        }
    }

    window.JebrisPoster = {publicLink, fromText, readImage, aiEnabled: false};
    const panel = document.getElementById('posterIntake');
    if (!panel) return;
    const input = document.getElementById('posterImage');
    const text = document.getElementById('posterPrintedUrl');
    const select = document.getElementById('posterLinks');
    const submit = document.getElementById('posterSubmit');
    const status = document.getElementById('posterStatus');
    let observedAt;
    let generation = 0;

    function showLinks(links) {
        select.replaceChildren();
        for (const url of links) {
            const option = document.createElement('option');
            option.value = url;
            option.textContent = url;
            select.appendChild(option);
        }
        submit.disabled = links.length === 0;
        observedAt = new Date().toISOString();
        status.textContent = links.length ? '주최기관의 공개 주소인지 확인한 뒤 후보로 접수해 주세요.'
            : '읽을 수 있는 주소가 없어요. 인쇄된 HTTPS 주소를 직접 입력해 주세요.';
    }
    input.addEventListener('change', async () => {
        const current = ++generation;
        showLinks([]);
        try {
            const links = await readImage(input.files[0]);
            if (current === generation) showLinks(links);
        } catch (error) {
            if (current === generation) status.textContent = error.message;
        } finally {
            input.value = '';
        }
    });
    text.addEventListener('input', () => {
        generation += 1;
        showLinks(fromText(text.value));
    });
    submit.addEventListener('click', async () => {
        const url = publicLink(select.value);
        if (!url) return;
        submit.disabled = true;
        const current = generation;
        try {
            const response = await fetch(panel.dataset.api, {
                method: 'POST', credentials: 'same-origin',
                headers: {'X-CSRF-Token': document.querySelector('meta[name="csrf-token"]').content},
                body: new URLSearchParams({url, observedAt})
            });
            if (current !== generation) return;
            status.textContent = response.ok ? '공고 후보로 접수했어요. 자격·마감은 공식 원문 검토가 필요해요.'
                : '후보 접수를 완료하지 못했어요. 주소와 연결 설정을 확인해 주세요.';
        } catch {
            if (current === generation) status.textContent = '연결하지 못했어요. 다시 시도해 주세요.';
        } finally {
            if (current === generation) submit.disabled = false;
        }
    });
})();

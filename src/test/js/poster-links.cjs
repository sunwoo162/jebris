const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

async function main() {
    const sandbox = {window: {}, document: {getElementById: () => null}, URL};
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../../main/webapp/js/poster-links.js'), 'utf8'), sandbox);
    const poster = sandbox.window.JebrisPoster;
    assert.equal(poster.aiEnabled, false);
    for (const link of ['javascript:bad', 'https://user@official.example.invalid/a', 'https://official.example.invalid/?email=private',
        'https://official.example.invalid/%70rivate', 'http://official.example.invalid/a']) {
        assert.equal(poster.publicLink(link), null);
    }
    let closed = false;
    const platform = {
        createImageBitmap: async () => ({width: 640, height: 480, close() { closed = true; }}),
        BarcodeDetector: class {
            constructor(options) { assert.deepEqual(Array.from(options.formats), ['qr_code']); }
            async detect() { return [{rawValue: 'https://official.example.invalid/notices/1'}]; }
        },
        TextDetector: class {
            async detect() { return [{rawValue: '문의 synthetic@example.invalid HTTPS https://official.example.invalid/notices/1'}]; }
        }
    };
    const result = await poster.readImage({type: 'image/png', size: 1000}, platform);
    assert.deepEqual(Array.from(result), ['https://official.example.invalid/notices/1']);
    assert.equal(closed, true);
    class BrokenTextDetector { async detect() { throw new Error('unavailable text recognition'); } }
    assert.deepEqual(Array.from(await poster.readImage({type: 'image/png', size: 1000},
        {...platform, TextDetector: BrokenTextDetector})), ['https://official.example.invalid/notices/1']);
    assert.deepEqual(Array.from(await poster.readImage({type: 'image/png', size: 1000},
        {createImageBitmap: platform.createImageBitmap})), []);
    await assert.rejects(poster.readImage({type: 'image/svg+xml', size: 1000}, platform));
    console.log('ok synthetic poster QR and printed URL stay on device');
}
main().catch(error => { console.error(error); process.exitCode = 1; });

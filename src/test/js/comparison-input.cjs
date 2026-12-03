const assert = require('node:assert/strict');
const fs = require('node:fs'), vm = require('node:vm');
function button() { return {addEventListener(type, fn) { this[type] = fn; }, setAttribute() {}}; }
const camera = button(), voice = button(), status = {}, preview = {}, events = {};
let start = 0, stop = 0, latest;
class Speech {
  constructor() { latest = this; }
  start() {}
  abort() { this.aborted = true; }
}
const window = {
  JebrisVision: {start() { start++; return Promise.resolve(); }, stop() { stop++; }},
  SpeechRecognition: Speech,
  addEventListener(name, fn) { events[name] = fn; }
};
vm.runInNewContext(fs.readFileSync('src/main/webapp/js/comparison-input.js','utf8'), {window});
const input = window.JebrisComparisonInput.attach({camera, voice, status, preview});
const commands = [];
const tick = () => new Promise(resolve => setImmediate(resolve));
(async () => {
  input.activate(x => commands.push(x));
  events['jebris:gesture']({detail:{id:'both_hands_up'}});
  assert.equal(commands.length,0);
  camera.click();
  await tick();
  assert.equal(start,1);
  assert.equal(preview.hidden,false);
  events['jebris:gesture']({detail:{id:'both_hands_up'}});
  events['jebris:gesture']({detail:{id:'point'}});
  events['jebris:gesture']({detail:{id:'wave'}});
  assert.deepEqual(commands,['next','previous','all']);
  voice.click();
  latest.onresult({results:[[{transcript:'이전 단계.'}]]});
  assert.deepEqual(commands,['next','previous','all','previous']);
  latest.onend();
  voice.click();
  latest.onresult({results:[[{transcript:'승인해'}]]});
  input.reset();
  assert.equal(latest.aborted,true);
  assert.equal(stop,1);
  assert.equal(preview.hidden,true);
  events['jebris:gesture']({detail:{id:'both_hands_up'}});
  latest.onresult({results:[[{transcript:'다음'}]]});
  assert.equal(commands.length,4);
  console.log('ok comparison input gates, local navigation, unsupported speech and reset');
})().catch(error=>{console.error(error);process.exitCode=1;});

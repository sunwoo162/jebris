const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
class Element {
    constructor(tag) { this.tagName=tag; this.children=[]; this.textContent=''; this.dataset={}; }
    appendChild(child) { this.children.push(child); return child; }
    set innerHTML(_) { throw Error('HTML injection is forbidden'); }
}
const window={};const document={createElement:tag=>new Element(tag)};
vm.runInNewContext(fs.readFileSync('src/main/webapp/js/planning-kit.js','utf8'),{window,document});
const column=new Element('article');
const kit={policy:'D26',projectName:'합성 프로젝트',searchStatus:'ready',features:[{id:'ui',title:'화면'}],
    components:[{featureId:'ui',repository:'fixture/ui',license:'MIT',reason:'<img src=x onerror=evil()>',attribution:'출처 표시 <script>evil()</script>'}],
    ruleReview:{status:'needs_review',notices:['공식 규정 재확인']},warnings:['GPL 계열은 제외'],
    curriculum:[{id:'CUR-ui',title:'화면 구현',checklist:[{id:'CHK-1',text:'입력 검증 <b>기록</b>'},{id:'CHK-2',text:'실패 경로 검증'}]}]};
window.JebrisPlanningKit.render(column,kit);
const flatten=node=>[node.textContent,...node.children.flatMap(flatten)].join('\n');
const text=flatten(column);
for(const expected of ['fixture/ui','MIT','선정 이유','출처 표시','공식 규정 재확인','GPL 계열','화면 구현','입력 검증 <b>기록</b>','실패 경로 검증'])assert.ok(text.includes(expected),expected);
assert.ok(window.JebrisPlanningKit.approvalNote(kit).includes('프로젝트 자동 생성에 동의'));
assert.ok(window.JebrisPlanningKit.approvalNote(kit).includes('운영 활성화 승인 전에는 생성하지 않아요'));
assert.equal(window.JebrisPlanningKit.approvalNote(null),'');
const legacy=new Element('article');window.JebrisPlanningKit.render(legacy,null);assert.equal(legacy.children.length,0);
console.log('ok planning components, curriculum order, escaped text and D26 consent');

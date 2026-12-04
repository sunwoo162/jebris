const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
class Element{constructor(tag){this.tagName=tag;this.children=[];this.textContent='';this.style={};}appendChild(x){this.children.push(x);return x;}set innerHTML(_){throw Error('HTML injection forbidden');}}
const window={},document={createElement:tag=>new Element(tag)},context={window,document};
vm.runInNewContext(fs.readFileSync('src/main/webapp/js/planning-kit.js','utf8'),context);vm.runInNewContext(fs.readFileSync('src/main/webapp/js/workspace-commands.js','utf8'),context);
const draft={proposalId:'PRP-test',version:1,title:'<script>untrusted</script>',tradeoffs:'대안 차이',steps:['첫 단계','다음 단계'],evidence:[{claim:'공식 근거',evidenceRefs:['SRC-1']}],assumptions:['추가 확인'],planningKit:{policy:'D26',projectName:'합성',searchStatus:'disabled',features:[],components:[],ruleReview:{status:'needs_review',notices:['공식 규정 확인 필요']},warnings:[],curriculum:[{title:'개발 단계',checklist:[{text:'실패 검증'}]}]}};
const root=new Element('div');assert.equal(window.JebrisWorkspaceCommands.render(root,{kind:'proposal-comparison',goal:'목표',currentApproach:'현재 방식',proposals:[draft,{...draft,title:'두 번째'}]}),true);
const flat=e=>[e.textContent,...e.children.map(flat)].join('\n'),text=flat(root);for(const expected of ['1번 기획안','2번 기획안','<script>untrusted</script>','대안 차이','첫 단계','다음 단계','공식 근거','SRC-1','추가 확인','개발 단계','실패 검증','자동 생성에 동의'])assert.ok(text.includes(expected),expected);
assert.equal(window.JebrisWorkspaceCommands.render(new Element('div'),null),false);
console.log('ok full workspace comparison card uses text nodes and preserves D26 curriculum');

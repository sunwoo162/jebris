const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
class Element{constructor(tag){this.tagName=tag;this.children=[];this.textContent='';this.style={};}appendChild(x){this.children.push(x);return x;}set innerHTML(_){throw Error('HTML injection forbidden');}}
const window={},document={createElement:tag=>new Element(tag)},context={window,document};
vm.runInNewContext(fs.readFileSync('src/main/webapp/js/planning-kit.js','utf8'),context);vm.runInNewContext(fs.readFileSync('src/main/webapp/js/workspace-commands.js','utf8'),context);
const draft={proposalId:'PRP-test',version:1,title:'<script>untrusted</script>',tradeoffs:'대안 차이',steps:['첫 단계','다음 단계'],evidence:[{claim:'공식 근거',evidenceRefs:['SRC-1']}],assumptions:['추가 확인'],planningKit:{policy:'D26',projectName:'합성',searchStatus:'disabled',features:[],components:[],ruleReview:{status:'needs_review',notices:['공식 규정 확인 필요']},warnings:[],curriculum:[{title:'개발 단계',checklist:[{text:'실패 검증'}]}]}};
const root=new Element('div');assert.equal(window.JebrisWorkspaceCommands.render(root,{kind:'proposal-comparison',goal:'목표',currentApproach:'현재 방식',proposals:[draft,{...draft,title:'두 번째'}]}),true);
const flat=e=>[e.textContent,...e.children.map(flat)].join('\n'),text=flat(root);for(const expected of ['1번 기획안','2번 기획안','<script>untrusted</script>','대안 차이','첫 단계','다음 단계','공식 근거','SRC-1','추가 확인','개발 단계','실패 검증','자동 생성에 동의'])assert.ok(text.includes(expected),expected);
assert.equal(window.JebrisWorkspaceCommands.render(new Element('div'),null),false);
console.log('ok full workspace comparison card uses text nodes and preserves D26 curriculum');

const evidenceRoot=new Element('div');
const evidence={kind:'ai-usage-evidence',projectId:'PRJ-fixture',items:[],totals:{records:0,assisted:0,unassisted:0,unknown:0},nativeArtifacts:[{artifactId:'ART-fixture',digest:'sha256:'+ 'a'.repeat(64),aiAssisted:'unknown',currentContext:true}],nativeTotals:{records:1,assisted:0,unassisted:0,unknown:1},rules:{state:'current_approved',aiRules:'<img onerror=evil> 규정 원문'},comparison:{status:'needs_review'},submission:null};
assert.equal(window.JebrisWorkspaceCommands.render(evidenceRoot,evidence),true);
const evidenceText=flat(evidenceRoot);for(const expected of ['AI 사용 증빙','ART-fixture','미확인','sha256:','규정 원문','사람 검토','제출 승인'])assert.ok(evidenceText.includes(expected),expected);
console.log('ok AI evidence uses text nodes and preserves unknown/manual review labels');

const scrumRoot=new Element('div');
const scrum={kind:'scrum-draft',projectId:'PRJ-fixture',date:'2026-12-04',sourceDate:'2026-12-03',generatedWithAi:false,truncated:true,did:[{text:'GitHub commit 기록',citations:[{activityId:'commit-fixture',url:'https://example.invalid/<img onerror=evil>'}]}]};
assert.equal(window.JebrisWorkspaceCommands.render(scrumRoot,scrum),true);
for(const expected of ['스크럼 초안','2026-12-04','2026-12-03','KST','일부','저장','AI','commit-fixture','https://example.invalid/<img onerror=evil>'])assert.ok(flat(scrumRoot).includes(expected),expected);
function all(e){return [e,...e.children.flatMap(all)];}
assert.equal(all(scrumRoot).filter(e=>['a','img','script','button','form'].includes(e.tagName)).length,0,'evidence text has no active links or effects');
const emptyRoot=new Element('div');assert.equal(window.JebrisWorkspaceCommands.render(emptyRoot,{...scrum,truncated:false,did:[]}),true);assert.ok(flat(emptyRoot).includes('기록된 활동이 없어요'));
console.log('ok dated scrum evidence card preserves complete citations, empty and partial labels using text nodes');

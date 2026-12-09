(function(){
 'use strict';
 function el(tag,text){var n=document.createElement(tag);if(text!==undefined)n.textContent=String(text);return n;}
 function list(parent,title,items,render){parent.appendChild(el('h4',title));var ul=el('ul');(items||[]).forEach(function(item){ul.appendChild(el('li',render?render(item):item));});parent.appendChild(ul);}
 function renderEvidence(parent,card){
  var section=el('section');section.className='workspace-command-evidence';section.style.overflowWrap='anywhere';
  section.appendChild(el('h3','AI 사용 증빙 · '+card.projectId));
  section.appendChild(el('p','AI 사용 여부와 파일 해시는 제공자의 선언이에요. 규정은 사람 검토가 필요해요. 제출 승인이 아니에요.'));
  function share(counts){return counts.records?counts.unknown+'/'+counts.records+' ('+Math.round(counts.unknown/counts.records*100)+'%)':'기록 없음';}
  function state(value){return value===true?'AI 사용 선언':value===false?'AI 미사용 선언':'미확인';}
  function table(title,headers,rows){section.appendChild(el('h4',title));var t=el('table');t.style.width='100%';t.style.tableLayout='fixed';t.style.borderCollapse='collapse';var head=el('tr');headers.forEach(function(text){var cell=el('th',text);cell.style.textAlign='left';head.appendChild(cell);});t.appendChild(head);rows.forEach(function(row){var tr=el('tr');row.forEach(function(value){tr.appendChild(el('td',value));});t.appendChild(tr);});section.appendChild(t);}
  section.appendChild(el('p','커밋·디자인 미확인 비율: '+share(card.totals)+' · 네이티브 산출물 미확인 비율: '+share(card.nativeTotals)));
  table('커밋·디자인 선언',['기록','해시','AI 선언'],card.items.map(function(item){return [item.activityId,item.digest,state(item.aiAssisted)];}));
  table('네이티브 산출물 선언',['산출물','해시','AI 선언','현재 문맥'],card.nativeArtifacts.map(function(item){return [item.artifactId,item.digest,state(item.aiAssisted),item.currentContext?'현재':'과거/재검토'];}));
  if(card.submission){section.appendChild(el('p','선택 제출본 '+card.submission.submissionId+' · 연결 증빙 미확인 비율: '+share(card.submission.totals)));table('제출 파일 연결',['파일','선언된 파일 해시','연결 기록','미확인 비율'],card.submission.files.map(function(file){return [file.fileId,file.digest,file.totals.records,share(file.totals)];}));}
  section.appendChild(el('h4','대회 AI 규정 대조'));section.appendChild(el('p',card.rules.state==='current_approved'?card.rules.aiRules:'현재 승인된 규정을 확인하지 못했어요.'));
  if(card.rules.deadlineElapsed)section.appendChild(el('p','규정의 공식 마감이 지났어요. 이 표로 제출하거나 실행할 수 없어요.'));
  parent.appendChild(section);return true;
 }
 function renderDeclaration(parent,card){
  if(!card||card.kind!=='ai-artifact-declaration-confirmation')return false;
  var section=el('section');section.className='workspace-command-evidence';section.style.overflowWrap='anywhere';
  var state=card.aiAssisted===true?'AI 사용':card.aiAssisted===false?'AI 미사용':'미확인';
  section.appendChild(el('h3','산출물 AI 사용 선언 확인'));
  section.appendChild(el('p',card.projectId+' · '+card.artifactId+' · '+state));
  section.appendChild(el('p','해시 '+card.digest));
  section.appendChild(el('p','이 기록은 제공자 선언이에요. 시스템 검증이나 제출 승인이 아니에요.'));
  function fill(label,value){var button=el('button',label);button.type='button';button.addEventListener('click',function(){var input=document.getElementById('textInput');if(input){input.value=value;input.focus();}});section.appendChild(button);}
  fill('이 선언 확인','확인 '+card.artifactId+' '+card.digest+' '+state);fill('취소','취소');
  parent.appendChild(section);return true;
 }
 function renderSubmissionBind(parent,card){
  if(!card||card.kind!=='ai-submission-bind-confirmation')return false;
  var section=el('section');section.className='workspace-command-evidence';section.style.overflowWrap='anywhere';
  section.appendChild(el('h3','제출 증빙 연결 확인'));
  section.appendChild(el('p',card.projectId+' · '+card.submissionId+' · 파일 '+card.fileCount+'개'));
  section.appendChild(el('p','manifest '+card.digest));
  section.appendChild(el('p','파일 해시 검증 및 제출 승인이 아니에요.'));
  function fill(label,value){var button=el('button',label);button.type='button';button.addEventListener('click',function(){var input=document.getElementById('textInput');if(input){input.value=value;input.focus();}});section.appendChild(button);}
  fill('이 연결 확인','확인 '+card.submissionId+' '+card.digest);fill('취소','취소');
  parent.appendChild(section);return true;
 }
 function render(parent,card){
  if(card&&card.kind==='scrum-draft'){
   var section=el('section');section.className='workspace-command-scrum';section.style.overflowWrap='anywhere';
   section.appendChild(el('h3','스크럼 초안 · '+card.projectId));
   section.appendChild(el('p','작성일 '+card.date+' · 활동 출처일 '+card.sourceDate+' (KST)'));
   section.appendChild(el('p','저장/발송 전 초안이에요. AI를 사용하지 않고 기록된 활동으로 만들었어요.'));
   if(card.truncated)section.appendChild(el('p','일부 기록만 표시했어요. 전체 활동을 확인한 뒤 직접 보완해 주세요.'));
   if(!card.did.length)section.appendChild(el('p','해당 기간에 기록된 활동이 없어요. 직접 한 일을 확인해 주세요.'));
   card.did.forEach(function(line){var article=el('article');article.appendChild(el('h4',line.text));list(article,'활동 근거',line.citations,function(ref){return ref.activityId+' · '+ref.url;});section.appendChild(article);});
   parent.appendChild(section);return true;
  }
  if(card&&card.kind==='ai-usage-evidence')return renderEvidence(parent,card);
  if(card&&card.kind==='ai-artifact-declaration-confirmation')return renderDeclaration(parent,card);
  if(card&&card.kind==='ai-submission-bind-confirmation')return renderSubmissionBind(parent,card);
  if(!card||card.kind!=='proposal-comparison'||!Array.isArray(card.proposals)||card.proposals.length<2||card.proposals.length>3)return false;
  var section=el('section');section.className='workspace-command-comparison';section.style.overflowWrap='anywhere';section.appendChild(el('h3','기획안 비교'));section.appendChild(el('p',card.goal));section.appendChild(el('p',card.currentApproach));
  card.proposals.forEach(function(p,index){var article=el('article');article.appendChild(el('h4',(index+1)+'번 기획안 · '+p.proposalId+' · v'+p.version));article.appendChild(el('p',p.title));article.appendChild(el('p',p.tradeoffs));list(article,'진행 단계',p.steps);list(article,'확인 근거',p.evidence,function(e){return e.claim+' · '+(e.evidenceRefs||[]).join(', ');});list(article,'가정',p.assumptions);
   if(p.planningKit&&window.JebrisPlanningKit)window.JebrisPlanningKit.render(article,p.planningKit);
   section.appendChild(article);
  });
  section.appendChild(el('p','예: 1번 기획안 승인. 결정을 다시 확인한 뒤 실행해요.'));parent.appendChild(section);return true;
 }
 window.JebrisWorkspaceCommands={render:render};
}());

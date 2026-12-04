(function(){
 'use strict';
 function el(tag,text){var n=document.createElement(tag);if(text!==undefined)n.textContent=String(text);return n;}
 function list(parent,title,items,render){parent.appendChild(el('h4',title));var ul=el('ul');(items||[]).forEach(function(item){ul.appendChild(el('li',render?render(item):item));});parent.appendChild(ul);}
 function render(parent,card){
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

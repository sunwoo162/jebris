package jebris.extension.commands;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import jebris.util.Json;
public final class WorkspaceCommandsTest {
 static final String OPP="OPP-fixture",PRP="PRP-"+"a".repeat(40),REF="PRQ-fixture01",DIGEST="sha256:"+"b".repeat(64);
 static final class Time extends Clock{long now=1000;public ZoneId getZone(){return ZoneId.of("UTC");}public Clock withZone(ZoneId zone){return this;}public Instant instant(){return Instant.ofEpochMilli(now);}}
 static WorkspaceCatalog catalog(){return WorkspaceCatalog.load(Path.of(jebris.testutil.TestContracts.root().toString(),"commands","catalog.json"));}
 static Map<String,Object> reply(String command){return switch(command){case "opportunity.get"->Map.of("title","합성 대회","revision",1L,"ready",true);case "prep.request"->Map.of("requestId",REF);case "proposal.list"->Map.of("proposals",List.of(Map.of("proposalId",PRP,"version",1L,"digest",DIGEST,"title","합성 기획","tradeoffs","비교 근거","planningKit",Map.of())));default->Map.of("summary","합성 읽기", "createdTaskIds",List.of());};}
 static void check(boolean x,String reason){if(!x)throw new AssertionError(reason);}
 public static void main(String[] args)throws Exception{
  check(catalog().size()==10,"catalog projection");List<String> writes=new ArrayList<>();List<Map<String,Object>> inputs=new ArrayList<>();Time time=new Time();
  WorkspaceCommands router=new WorkspaceCommands(catalog(),(c,m,i)->{inputs.add(i);if(c.equals("prep.request")||c.equals("proposal.decide"))writes.add(c);return CompletableFuture.completedFuture(reply(c));},time);
  check(router.answer("공고 찾아줘 개인 이름 secret@example.invalid",7,"session-A").orElseThrow().equals("합성 읽기"),"local search no raw slots");check(inputs.get(0).isEmpty(),"raw speech and contact not sent");
  check(router.answer(OPP+" 준비해",7,"session-A").orElseThrow().contains("확인"),"prepare confirmation");check(writes.isEmpty(),"no write before confirm");
  check(router.answer("확인",7,"session-B").isEmpty(),"different session cannot confirm");check(router.answer("확인",8,"session-A").isEmpty(),"different member cannot confirm");router.answer("취소",7,"session-A");check(writes.isEmpty(),"cancel no write");
  router.answer(OPP+" 준비해",7,"session-A");router.answer("확인",7,"session-A");check(writes.equals(List.of("prep.request")),"one confirmed preparation");
  check(router.answer(PRP+" 기획안 승인",7,"session-B").orElseThrow().contains("먼저"),"compare required in this session");
  router.answer("기획안 보여줘 "+REF,7,"session-A");check(router.answer(PRP+" 기획안 승인",7,"session-A").orElseThrow().contains("프로젝트 자동 생성에 동의"),"D26 consent");router.answer("확인",7,"session-A");check(writes.size()==2,"one confirmed decision");
  router.answer(OPP+" 준비해",7,"session-A");time.now+=300001;check(router.answer("확인",7,"session-A").orElseThrow().contains("시간"),"confirmation expiry");check(writes.size()==2,"expired write blocked");
  check(router.answer("내일 시험 준비해 줘",7,"session-A").isEmpty(),"personal prep unaffected");check(router.answer("내 일정 승인 상태",7,"session-A").isEmpty(),"personal approval unaffected");
  check(WorkspaceCommands.unavailable().answer("회사 현황",7,"session-A").orElseThrow().contains("사용할 수"),"disabled workspace gets local unavailable");
  check(WorkspaceCommands.disabled().answer("회사 현황",7,"session-A").isEmpty(),"explicit disabled fixture");
  koreanDecisionsAndReceipts();stalePendingAndSelectors();detailedAndNumbered();uncertainAndConcurrency();decisionEnums();contactAndExpiry();firstSessionConcurrency();catalogDrift();System.out.println("WorkspaceCommandsTest passed (catalog, minimum slots, same-session confirmation, uncertainty and core isolation)");
 }
 static void uncertainAndConcurrency()throws Exception{
  Time time=new Time();List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands router=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("prep.request")){writes.add(i);return writes.size()==1?CompletableFuture.failedFuture(new IllegalStateException("do not echo token")):CompletableFuture.completedFuture(reply(c));}return CompletableFuture.completedFuture(reply(c));},time);
  router.answer(OPP+" 준비해",7,"s");String unknown=router.answer("확인",7,"s").orElseThrow();check(unknown.contains("다시 확인")&&!unknown.contains("token"),"uncertain output static");check(writes.size()==1,"no auto retry");router.answer("OPP-other 준비해",7,"s");check(writes.size()==1,"unknown cannot be replaced with new write");router.answer("다시 확인",7,"s");check(writes.size()==2&&writes.get(0).equals(writes.get(1)),"manual retry exact input");
  CompletableFuture<Map<String,Object>> delayed=new CompletableFuture<>();CountDownLatch entered=new CountDownLatch(1);List<String> effects=new ArrayList<>();WorkspaceCommands concurrent=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("prep.request")){effects.add(c);entered.countDown();return delayed;}return CompletableFuture.completedFuture(reply(c));},time);concurrent.answer(OPP+" 준비해",7,"c");Thread thread=new Thread(()->concurrent.answer("확인",7,"c"));thread.start();check(entered.await(2,TimeUnit.SECONDS),"entered");check(concurrent.answer("확인",7,"c").orElseThrow().contains("처리하고"),"single in-flight confirmation");delayed.complete(reply("prep.request"));thread.join(2000);check(effects.size()==1&&!thread.isAlive(),"no concurrent duplicate");
 }
 static void koreanDecisionsAndReceipts(){
  for(String choice:List.of("승인","보완","반려","보류"))for(String selector:List.of("1번 기획안",PRP+" 기획안")){
   List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("proposal.decide"))writes.add(i);return CompletableFuture.completedFuture(reply(c));},new Time());
   r.answer("기획안 보여줘 "+REF,7,"ko");check(r.answer(selector+" "+choice,7,"ko").orElseThrow(()->new AssertionError("Korean decision fell through: "+choice)).contains("확인"),"decision confirmation prompt");check(writes.isEmpty(),"no write before Korean confirmation");r.answer("확인",7,"ko");check(writes.size()==1,"one Korean decision");
  }
  for(Map<String,Object> receipt:List.of(Map.<String,Object>of("createdTaskIds",List.of("TASK-fixture")),Map.<String,Object>of("createdTaskIds",List.of(),"pendingWorkIntentId","WINT-fixture"),Map.<String,Object>of("createdTaskIds",List.of()))){
   WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->CompletableFuture.completedFuture(c.equals("proposal.decide")?receipt:reply(c)),new Time());r.answer("기획안 보여줘 "+REF,7,"receipt");r.answer("1번 기획안 승인",7,"receipt");String answer=r.answer("확인",7,"receipt").orElseThrow();
   if(!((List<?>)receipt.get("createdTaskIds")).isEmpty())check(answer.contains("TASK-fixture"),"created task receipt visible");else if(receipt.containsKey("pendingWorkIntentId"))check(answer.contains("WINT-fixture"),"pending intent visible");else check(answer.contains("새 업무가 없어요"),"no-task decision distinct");
  }
 }
 static void catalogDrift()throws Exception{
  Path source=Path.of(jebris.testutil.TestContracts.root().toString(),"commands","catalog.json"),temp=Files.createTempFile("workspace-catalog-",".json");
  try{Map<String,Object> root=Json.asMap(Json.parse(Files.readString(source)));for(Object o:(List<?>)root.get("commands")){Map<String,Object> c=Json.asMap(o);if("prep.request".equals(c.get("name")))c.put("confirmation","none");}Files.writeString(temp,Json.stringify(root));try{WorkspaceCatalog.load(temp);throw new AssertionError("catalog write confirmation drift accepted");}catch(IllegalArgumentException expected){}}
  finally{Files.deleteIfExists(temp);}
 }
 static void decisionEnums(){
  for(String decision:List.of("approve","reject","rework","defer")){List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("proposal.decide"))writes.add(i);return CompletableFuture.completedFuture(reply(c));},new Time());r.answer("기획안 보여줘 "+REF,7,"e");String prompt=r.answer("proposal.decide "+PRP+" "+decision,7,"e").orElseThrow();check(prompt.contains(switch(decision){case "approve"->"승인";case "reject"->"반려";case "rework"->"보완";default->"보류";}),"explicit enum preserved "+decision);r.answer("확인",7,"e");check(writes.size()==1&&decision.equals(writes.get(0).get("decision")),"exact decision sent");}
  List<String> calls=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{calls.add(c);return CompletableFuture.completedFuture(reply(c));},new Time());r.answer("기획안 보여줘 "+REF,7,"e");r.answer("proposal.decide "+PRP+" reject approve",7,"e");r.answer("확인",7,"e");check(!calls.contains("proposal.decide"),"conflicting enum cannot default approve");
 }
 static void contactAndExpiry(){
  Time time=new Time();List<String> reads=new ArrayList<>();List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{reads.add(c);if(c.equals("prep.request")){writes.add(i);return CompletableFuture.failedFuture(new IllegalStateException("unknown"));}return CompletableFuture.completedFuture(reply(c));},time);
  r.answer("OPP-name@example.com 준비해",7,"x");check(reads.isEmpty(),"contactlike ID never sent");r.answer(OPP+" 준비해",7,"x");r.answer("확인",7,"x");time.now+=300001;r.answer("OPP-other 준비해",7,"x");check(reads.stream().filter(x->x.equals("opportunity.get")).count()==1,"expired unknown cannot be replaced");r.answer("다시 확인",7,"x");check(writes.size()==2&&writes.get(0).equals(writes.get(1)),"unknown retains exact request past confirmation expiry");
 }
 static void firstSessionConcurrency()throws Exception{
  var executor=java.util.concurrent.Executors.newFixedThreadPool(2);
  try{for(int run=0;run<25;run++){
   CompletableFuture<Map<String,Object>> read=new CompletableFuture<>();var barrier=new java.util.concurrent.CyclicBarrier(2);List<String> reads=java.util.Collections.synchronizedList(new ArrayList<>()),writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("opportunity.get")){reads.add((String)i.get("opportunityId"));return read;}writes.add((String)i.get("opportunityId"));return CompletableFuture.completedFuture(reply(c));},new Time());
   var a=executor.submit(()->{barrier.await();return r.answer("OPP-A 준비해",7,"new-session").orElseThrow();});var b=executor.submit(()->{barrier.await();return r.answer("OPP-B 준비해",7,"new-session").orElseThrow();});
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while(!a.isDone()&&!b.isDone()&&System.nanoTime()<deadline)Thread.sleep(1);check(reads.size()==1,"one atomic first-session owner");String chosen=reads.get(0);read.complete(Map.of("title",chosen,"revision",1L,"ready",true));String first=a.get(2,TimeUnit.SECONDS),second=b.get(2,TimeUnit.SECONDS);check(first.contains("처리하고")!=second.contains("처리하고"),"only one prompt visible");r.answer("확인",7,"new-session");check(writes.equals(List.of(chosen)),"confirmed target matches displayed prompt");
  }}finally{executor.shutdownNow();}
 }

 static void detailedAndNumbered(){
  List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("proposal.decide"))writes.add(i);return CompletableFuture.completedFuture(reply(c));},new Time());
  var card=r.answerDetailed("기획안 보여줘 "+REF,7,"card").orElseThrow();check("proposal-comparison".equals(card.card().get("kind")),"complete card accompanies summary");
  check(r.answer("1번 기획안 승인",7,"card").orElseThrow().contains("승인"),"local numbered choice");r.answer("확인",7,"card");check(writes.size()==1&&PRP.equals(writes.get(0).get("proposalId")),"number preserves displayed proposal");
  r.answer(OPP+" 준비해",7,"card");r.answer("취소",7,"card");check(r.answer("1번 기획안 승인",7,"card").orElseThrow().contains("먼저"),"new preparation clears unrelated old comparison");
 }

 static void stalePendingAndSelectors(){
  List<Map<String,Object>> writes=new ArrayList<>();WorkspaceCommands r=new WorkspaceCommands(catalog(),(c,m,i)->{if(c.equals("proposal.decide"))writes.add(i);return CompletableFuture.completedFuture(reply(c));},new Time());
  r.answer("기획안 보여줘 "+REF,7,"s");r.answer("1번 기획안 승인",7,"s");r.answer("기획안 보여줘 PRQ-other01",7,"s");r.answer("확인",7,"s");check(writes.isEmpty(),"switching comparison clears unsent pending approval");
  for(String query:List.of("proposal.decide "+PRP+" PRP-"+"c".repeat(40)+" 1번 기획안 approve","1번 기획안 2번 기획안 승인","proposal.decide "+PRP+" 1번 기획안 approve")){r.answer(query,7,"s");r.answer("확인",7,"s");check(writes.isEmpty(),"ambiguous selection cannot retain or default a pending approval");}
 }

}

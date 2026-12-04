package jebris.extension;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.extension.commands.WorkspaceCommands;
import jebris.testutil.TestContracts;
import jebris.util.Json;

public final class ScrumDraftCommandTest {
 static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
 static Map<String,Object> fixture()throws Exception{return Json.asMap(Json.asMap(Json.parse(Files.readString(TestContracts.root().resolve("fixtures/valid/command-io/scrum-result.json")))).get("value"));}
 static Map<String,Object> line(String text,String id,String url){return Map.of("text",text,"citations",List.of(Map.of("activityId",id,"url",url)));}
 static Map<String,Object> read(Map<String,Object> body){return WorkspaceCommandGatewayTest.make(new ArrayList<>(),WorkspaceCommandGatewayTest.COMPANY,r->WorkspaceCommandGatewayTest.json(body)).call("team.scrum_draft",7,Map.of("projectId","PRJ-fixture")).join();}
 static void rejected(Map<String,Object> body,String reason){try{read(body);throw new AssertionError("accepted "+reason);}catch(java.util.concurrent.CompletionException expected){}}
 public static void main(String[] args)throws Exception{
  var body=fixture();var result=read(body);var card=Json.asMap(result.get("card"));
  Files.createDirectories(java.nio.file.Path.of("build/f3-preview"));Files.writeString(java.nio.file.Path.of("build/f3-preview/card.json"),Json.stringify(card));
  check(card!=null&&"scrum-draft".equals(card.get("kind")),"scrum evidence card exists");
  check(card.get("sourceDate").equals("2026-12-03")&&card.get("did").equals(body.get("did")),"source date and complete citations preserved");
  check(result.get("summary").toString().contains("2026-12-03")&&result.get("summary").toString().contains("저장/발송 전"),"short dated draft summary");
  body=new LinkedHashMap<>(fixture());body.put("truncated",true);check(read(body).get("summary").toString().contains("일부"),"backend partial result disclosed");
  body.put("did",List.of());check(read(body).get("summary").toString().contains("기록된 활동이 없어요"),"empty ledger is not no work claim");
  for(String date:List.of("2027-01-01","2028-03-01")){body=new LinkedHashMap<>(fixture());body.put("date",date);body.put("sourceDate",java.time.LocalDate.parse(date).minusDays(1).toString());ScrumDraftView.project(body,"PRJ-fixture","opaque:actor-a",date);}
  for(String key:List.of("sourceDate","truncated","generatedWithAi","did")){body=new LinkedHashMap<>(fixture());body.remove(key);rejected(body,"missing "+key);}
  for(String key:List.of("sourceDate","date","projectId","actorRef","generatedWithAi","truncated")){
   body=new LinkedHashMap<>(fixture());body.put(key,switch(key){case "sourceDate"->"2026-12-02";case "date"->"2026-12-05";case "projectId"->"PRJ-other";case "actorRef"->"opaque:other";case "generatedWithAi"->true;default->"false";});rejected(body,"wrong "+key);
  }
  for(String url:List.of("javascript:alert(1)","file:///local","https://user:pass@example.invalid/a","https://example.invalid/<img>","https://example.invalid/\nsecret","https://person@example.invalid/a","https://example.invalid/a?email=person%40example.invalid","https://example.invalid/a#person%40example.invalid","https://example.invalid/a?x=%0asecret")){
   body=new LinkedHashMap<>(fixture());body.put("did",List.of(line("GitHub commit 기록","id-a",url)));rejected(body,"unsafe citation");
  }
  for(Object did:List.of(List.of(Map.of("text","GitHub commit 기록")),List.of(line("made-up completion","id-a","https://example.invalid/a")),List.of(line("GitHub commit 기록","id-a","https://example.invalid/a"),line("GitHub pr 기록","id-a","https://example.invalid/b")),java.util.Collections.nCopies(21,line("GitHub commit 기록","id-a","https://example.invalid/a")))){
   body=new LinkedHashMap<>(fixture());body.put("did",did);rejected(body,"malformed/duplicate/unbounded activity");
  }
  body=new LinkedHashMap<>(fixture());body.put("did",List.of(line("GitHub commit 기록","id-a","https://example.invalid/"+"a".repeat(1800))));card=Json.asMap(read(body).get("card"));check(Json.stringify(card).contains("a".repeat(1800)),"long evidence stays whole in card");check(read(body).get("summary").toString().length()<500,"speech never slices evidence URL");
  var calls=new ArrayList<java.net.http.HttpRequest>();var gateway=WorkspaceCommandGatewayTest.make(calls,WorkspaceCommandGatewayTest.COMPANY,r->{try{return WorkspaceCommandGatewayTest.json(fixture());}catch(Exception e){throw new AssertionError(e);}});
  var commands=new WorkspaceCommands(WorkspaceCatalog.load(TestContracts.root().resolve("commands/catalog.json")),gateway,WorkspaceCommandGatewayTest.CLOCK);
  var service=new jebris.service.StandaloneCoreFixture(commands,new ExtensionRouter(List.of(),id->null,(target,request)->{throw new AssertionError("legacy called");}),jebris.extension.opportunity.OpportunityExtensionClient.disabled());
  var reply=service.workspace("스크럼 초안 PRJ-fixture private@example.invalid");check(Json.asMap(reply.toMap().get("workspace"))!=null,"actual service serializes card");service.checkNoPersonalCalls();
  check(calls.size()==1&&calls.get(0).method().equals("GET")&&calls.get(0).uri().getRawQuery().equals("actorRef=opaque%3Aactor-a&date=2026-12-04"),"only fixed GET and explicit actor/date sent");
  check(!Json.stringify(reply.toMap()).contains("private@example.invalid"),"raw utterance not projected");
  int before=calls.size();try{gateway.call("team.scrum_draft",8,Map.of("projectId","PRJ-fixture"));throw new AssertionError("unmapped actor sent");}catch(PreparationClient.Unavailable expected){}check(calls.size()==before,"unmapped actor refused before network");
  check(WorkspaceCommands.unavailable().answer("스크럼 초안 PRJ-fixture",7,"s").orElseThrow().contains("다시 요청"),"disabled command stays local");
  System.out.println("ScrumDraftCommandTest passed (dated cited card, strict response, full URLs, no model/personal calls)");
 }
}

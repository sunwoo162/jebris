package jebris.extension;
import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import jebris.util.Json;
public final class WorkspaceCommandGatewayTest {
 static final String TOKEN="s".repeat(43),COMPANY="c".repeat(43),REF="usr_synthetic_one",ACTOR="opaque:actor-a";
 static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"),ZoneOffset.UTC);
 static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
 static WorkspaceCommandGateway make(List<HttpRequest> calls,String company,Function<HttpRequest,CompletableFuture<ExtensionTransport.Response>> responder){
  Function<HttpRequest,CompletableFuture<ExtensionTransport.Response>> exchange=req->{calls.add(req);return responder.apply(req);};
  var refs=(java.util.function.LongFunction<String>)(id->id==7?REF:id==8?"usr_synthetic_two":null);
  return new WorkspaceCommandGateway(new PreparationClient("https://backend.invalid/v1",()->TOKEN,refs,exchange),"https://backend.invalid/v1",()->TOKEN,()->company,refs,id->id==7?ACTOR:null,id->id==7?REF:null,(member,project)->member==7&&project.equals("PRJ-fixture"),exchange,CLOCK);
 }
 static CompletableFuture<ExtensionTransport.Response> json(Object value){return CompletableFuture.completedFuture(new ExtensionTransport.Response(200,Json.stringify(value)));}
 public static void main(String[] args)throws Exception{
  List<HttpRequest> calls=new ArrayList<>();
  Map<String,Object> op=Json.asMap(Json.parse(Files.readString(Path.of(jebris.testutil.TestContracts.root().toString(),"fixtures","valid","opportunity","revision-1.json"))));
  var gateway=make(calls,COMPANY,r->{String path=r.uri().getPath();if(path.equals("/api/company/readiness"))return json(Map.of("organization",Map.of("registered",3,"active",2),"operations",Map.of("queued",4,"running",1),"productionReady",false));if(path.endsWith("scrum-draft"))return json(Map.of("schemaVersion",1,"projectId","PRJ-fixture","actorRef",ACTOR,"date","2026-12-04","sourceDate","2026-12-03","truncated",false,"generatedWithAi",false,"did",List.of(Map.of("text","GitHub commit 기록","citations",List.of(Map.of("activityId","commit-test","url","https://example.invalid/commit-test"))))));if(path.equals("/v1/opportunities"))return json(Map.of("schemaVersion",1,"items",List.of(op)));return json(op);});
  check(gateway.call("opportunity.search",7,Map.of()).join().get("summary").toString().contains("OPP-1"),"actual opportunity projection");
  check(calls.get(0).uri().toString().equals("https://backend.invalid/v1/opportunities?state=open&limit=5"),"fixed query");check(calls.get(0).headers().firstValue("Authorization").orElseThrow().equals("Bearer "+TOKEN),"service token");
  gateway.call("opportunity.get",7,Map.of("opportunityId","OPP-1")).join();
  int before=calls.size();try{gateway.call("opportunity.get",7,Map.of("opportunityId","OPP-name@example.com"));throw new AssertionError("contact-like ID accepted");}catch(PreparationClient.Unavailable expected){}check(calls.size()==before,"contact-like ID zero network");
  check(gateway.call("team.scrum_draft",7,Map.of("projectId","PRJ-fixture")).join().get("summary").toString().contains("저장/발송 전"),"read-only scrum");String uri=calls.get(calls.size()-1).uri().toString();check(uri.endsWith("?actorRef=opaque%3Aactor-a&date=2026-12-04")&&!uri.contains(REF),"actor explicit, not inferred owner");
  check(gateway.call("company.status",7,Map.of()).join().get("summary").toString().contains("등록 3"),"company count projection");check(calls.get(calls.size()-1).headers().firstValue("Authorization").orElseThrow().equals("Bearer "+COMPANY),"Enterprise token only");
  before=calls.size();try{gateway.call("company.status",8,Map.of());throw new AssertionError("unmapped company owner");}catch(PreparationClient.Unavailable expected){}check(calls.size()==before,"company allow mapping before send");
  var same=make(calls,TOKEN,r->json(Map.of()));try{same.call("company.status",7,Map.of());throw new AssertionError("v1 token reused for Enterprise");}catch(PreparationClient.Unavailable expected){}check(calls.size()==before,"token domains fail closed");
  var echo=make(calls,COMPANY,r->json(Map.of("items",List.of(),"schemaVersion",1,"private",TOKEN)));try{echo.call("opportunity.search",7,Map.of()).join();throw new AssertionError("credential echo accepted");}catch(java.util.concurrent.CompletionException expected){}
  actorConfiguration();preparationReplay();check(WorkspaceCommandGateway.configured(k->null).answer("회사 현황",7,"session").orElseThrow().contains("사용할 수"),"default disabled");
  System.out.println("WorkspaceCommandGatewayTest passed (fixed endpoints, owner/actor, separate Enterprise credentials, deterministic write replay)");
 }
 static void actorConfiguration()throws Exception{
  Path links=Files.createTempFile("workspace-actor-links-",".txt");
  try{
   Files.writeString(links,"7=opaque:actor-a\n8=gh:octocat\n");
   var refs=WorkspaceCommandGateway.actorRefs(key->key.equals("JEBRIS_WORKSPACE_SCRUM_ACTOR_REFS_FILE")?links.toString():null);
   check(ACTOR.equals(refs.apply(7))&&"gh:octocat".equals(refs.apply(8))&&refs.apply(9)==null,"explicit activity actor mapping uses activity contract");
   check(ExtensionAccountLinks.load(links,warning->{}).isEmpty(),"activity actor must not loosen userRef contract");
   for(String invalid:List.of("7=person@example.invalid\n","7=opaque:actor-a\n8=opaque:actor-a\n","7=opaque:actor-a\n7=gh:octocat\n","0=opaque:actor-a\n","7=01"+"012345678\n")){
    Files.writeString(links,invalid);check(WorkspaceCommandGateway.actorRefs(key->links.toString()).apply(7)==null,"invalid actor mapping fails closed");
   }
  }finally{Files.deleteIfExists(links);}
 }
 static void preparationReplay(){
  List<HttpRequest> calls=new ArrayList<>();String requestId=PreparationClient.requestId(REF,"OPP-1",1);
  var gateway=make(calls,COMPANY,r->{if(r.uri().getPath().equals("/v1/prep-requests"))return CompletableFuture.completedFuture(new ExtensionTransport.Response(201,Json.stringify(Map.of("schemaVersion",1,"requestId",requestId,"taskId","TSK-fixture","state","proposal_ready","updatedAt","2026-12-04T00:00:00Z","proposalIds",List.of("PRP-"+"a".repeat(40),"PRP-"+"b".repeat(40))))));return CompletableFuture.completedFuture(new ExtensionTransport.Response(201,Json.stringify(Map.of("schemaVersion",1,"decisionId","DEC-fixture","createdTaskIds",List.of()))));});
  gateway.call("prep.request",7,Map.of("opportunityId","OPP-1","revision",1L)).join();gateway.call("prep.request",7,Map.of("opportunityId","OPP-1","revision",1L)).join();check(calls.size()==2,"explicit calls only");check(calls.get(0).headers().firstValue("Idempotency-Key").equals(calls.get(1).headers().firstValue("Idempotency-Key")),"existing prep key unchanged");
  Map<String,Object> input=Map.of("proposalId","PRP-"+"a".repeat(40),"version",1L,"digest","sha256:"+"b".repeat(64),"decision","reject");gateway.call("proposal.decide",7,input).join();gateway.call("proposal.decide",7,input).join();check(calls.get(2).headers().firstValue("Idempotency-Key").equals(calls.get(3).headers().firstValue("Idempotency-Key")),"existing decision key unchanged");check(calls.stream().allMatch(r->r.uri().getHost().equals("backend.invalid")),"only configured host");
 }
}

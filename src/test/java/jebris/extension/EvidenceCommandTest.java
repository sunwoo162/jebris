package jebris.extension;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.extension.commands.WorkspaceCommands;
import jebris.testutil.TestContracts;
import jebris.util.Json;

public final class EvidenceCommandTest {
 static void check(boolean value,String why){if(!value)throw new AssertionError(why);}
 static Map<String,Object> counts(int records,int unknown){return Map.of("records",records,"assisted",0,"unassisted",records-unknown,"unknown",unknown);}
 static Map<String,Object> ratio(int unknown,int records){Map<String,Object> r=new LinkedHashMap<>();r.put("numerator",unknown);r.put("denominator",records);r.put("value",records==0?null:(double)unknown/records);return r;}
 static Map<String,Object> fixture(){
  Map<String,Object> body=new LinkedHashMap<>();body.put("schemaVersion",1);body.put("projectId","PRJ-fixture");
  body.put("items",List.of());body.put("totals",counts(0,0));body.put("unknownRatio",ratio(0,0));
  body.put("nativeArtifacts",List.of(Map.of("artifactId","ART-fixture","taskId","TASK-fixture","digest","sha256:"+"a".repeat(64),"projectVersion",1,"currentContext",true,"aiAssisted","unknown","declarationBasis","not_declared","declarationVerifiedBySystem",false)));
  body.put("nativeTotals",counts(1,1));body.put("submission",null);body.put("rules",Map.of("state","unavailable","scope","application_assistance"));
  body.put("comparison",Map.of("status","needs_review","reasons",List.of("output_specific_rules_require_review"),"complianceVerified",false,"outputPermissionVerified",false));
  body.put("submissionAuthorized",false);body.put("generatedWithAi",false);body.put("declarationVerifiedBySystem",false);body.put("private","PRIVATE-SENTINEL");return body;
 }
 static void rejectNestedResponse(){
  var calls=new ArrayList<java.net.http.HttpRequest>();
  for(String badField:List.of("taskId","deadlineElapsed","oversized","version")){
   var gateway=WorkspaceCommandGatewayTest.make(calls,WorkspaceCommandGatewayTest.COMPANY,request->{var body=fixture();
    if(badField.equals("taskId")){var row=new LinkedHashMap<String,Object>(jebris.util.Json.asMap(((List<?>)body.get("nativeArtifacts")).get(0)));row.put("taskId",Map.of("private","PRIVATE-SENTINEL"));body.put("nativeArtifacts",List.of(row));}
    else if(badField.equals("deadlineElapsed"))body.put("rules",Map.of("state","unavailable","scope","application_assistance","deadlineElapsed","false"));
    else if(badField.equals("oversized"))body.put("rules",Map.of("state","unavailable","scope","application_assistance","notes","x".repeat(2001)));
    else{var row=new LinkedHashMap<String,Object>(jebris.util.Json.asMap(((List<?>)body.get("nativeArtifacts")).get(0)));row.put("projectVersion","1");body.put("nativeArtifacts",List.of(row));}
    return WorkspaceCommandGatewayTest.json(body);});
   try{gateway.call("evidence.ai_usage",7,Map.of("projectId","PRJ-fixture")).join();throw new AssertionError("untyped nested evidence field accepted: "+badField);}catch(java.util.concurrent.CompletionException expected){}
  }
 }
 static void selectedSubmissionBoundary(){
  var calls=new ArrayList<java.net.http.HttpRequest>();
  var gateway=WorkspaceCommandGatewayTest.make(calls,WorkspaceCommandGatewayTest.COMPANY,request->{var body=fixture();
   var reference=Map.of("artifactId","ART-fixture","digest","sha256:"+"a".repeat(64),"private","PRIVATE-SENTINEL","submissionAuthorized",true);
   var file=Map.of("fileId","FILE-fixture","digest","sha256:"+"b".repeat(64),"artifacts",List.of(reference),"activityIds",List.of(),"totals",counts(1,1),"unknownRatio",ratio(1,1));
   body.put("submission",Map.of("submissionId","SUB-fixture1","projectVersion",1,"files",List.of(file),"totals",counts(1,1),"unknownRatio",ratio(1,1),"fileDigestVerifiedBySystem",false,"submissionAuthorized",false));return WorkspaceCommandGatewayTest.json(body);});
  var router=new WorkspaceCommands(WorkspaceCatalog.load(TestContracts.root().resolve("commands/catalog.json")),gateway,Clock.systemUTC());
  var service=new jebris.service.StandaloneCoreFixture(router,new ExtensionRouter(List.of(),id->null,(target,body)->{throw new AssertionError("no legacy request");}),jebris.extension.opportunity.OpportunityExtensionClient.disabled());
  var reply=service.workspace("AI 사용 증빙 PRJ-fixture SUB-fixture1 private@example.invalid");
  var card=jebris.util.Json.asMap(reply.toMap().get("workspace"));check(card!=null,"selected submission survives actual service serialization");
  String json=Json.stringify(card);check(!json.contains("PRIVATE-SENTINEL")&&!json.contains("private@example.invalid"),"nested reference data not copied");
  var file=jebris.util.Json.asMap(((List<?>)jebris.util.Json.asMap(card.get("submission")).get("files")).get(0));
  check(jebris.util.Json.asMap(((List<?>)file.get("artifacts")).get(0)).keySet().equals(java.util.Set.of("artifactId","digest")),"artifact reference is deeply projected");
  check(calls.size()==1&&"submissionId=SUB-fixture1".equals(calls.get(0).uri().getQuery()),"exact selected manifest query; no raw utterance");service.checkNoPersonalCalls();
 }
 static void projectConfiguration()throws Exception{
  check(!EvidenceProjectGrants.load(null).test(7L,"PRJ-fixture"),"evidence projects disabled without explicit mapping");
  var file=java.nio.file.Files.createTempFile("evidence-project-grants-",".json");
  try{
   java.nio.file.Files.writeString(file,"[{\"memberId\":7,\"projectId\":\"PRJ-fixture\"},{\"memberId\":7,\"projectId\":\"PRJ-other\"}]");
   var grants=EvidenceProjectGrants.load(file.toString());check(grants.test(7L,"PRJ-fixture")&&grants.test(7L,"PRJ-other")&&!grants.test(8L,"PRJ-fixture"),"exact member/project allow mapping");
   for(String invalid:List.of("[{\"memberId\":0,\"projectId\":\"PRJ-fixture\"}]","[{\"memberId\":\"7\",\"projectId\":\"PRJ-fixture\"}]","[{\"memberId\":7,\"projectId\":\"person@example.invalid\"}]","[{\"memberId\":7,\"projectId\":\"PRJ-fixture\"},{\"memberId\":7,\"projectId\":\"PRJ-fixture\"}]","x".repeat(64001))){
    java.nio.file.Files.writeString(file,invalid);check(!EvidenceProjectGrants.load(file.toString()).test(7L,"PRJ-fixture"),"invalid whole grant file fails closed");
   }
  }finally{java.nio.file.Files.deleteIfExists(file);}
 }
 public static void main(String[] args)throws Exception{
  projectConfiguration();
  List<java.net.http.HttpRequest> calls=new ArrayList<>();var gateway=WorkspaceCommandGatewayTest.make(calls,WorkspaceCommandGatewayTest.COMPANY,request->WorkspaceCommandGatewayTest.json(fixture()));
  var catalog=WorkspaceCatalog.load(TestContracts.root().resolve("commands/catalog.json"));var router=new WorkspaceCommands(catalog,gateway,Clock.systemUTC());
  var answer=router.answerDetailed("AI 사용 증빙 PRJ-fixture",7,"session").orElseThrow();
  check("ai-usage-evidence".equals(answer.card().get("kind")),"evidence card follows local rule");
  check(answer.speech().contains("미확인")&&answer.speech().contains("검토"),"unknown and review distinction");
  check(calls.size()==1&&calls.get(0).uri().getPath().equals("/v1/projects/PRJ-fixture/ai-usage-evidence")&&calls.get(0).method().equals("GET"),"fixed read-only endpoint");
  check(!Json.stringify(answer.card()).contains("PRIVATE-SENTINEL"),"whitelisted card projection");
  int scopedBefore=calls.size();try{gateway.call("evidence.ai_usage",8,Map.of("projectId","PRJ-fixture")).join();throw new AssertionError("linked member without project grant read evidence");}catch(PreparationClient.Unavailable expected){}check(calls.size()==scopedBefore,"member project grant checked before network");
  var service=new jebris.service.StandaloneCoreFixture(router,new ExtensionRouter(List.of(),id->null,(target,body)->{throw new AssertionError("no legacy request");}),jebris.extension.opportunity.OpportunityExtensionClient.disabled());
  check(service.workspace("AI 사용 증빙 PRJ-fixture").toMap().get("workspace") instanceof Map<?,?>,"whole project card survives actual AssistantService serialization");service.checkNoPersonalCalls();
  rejectNestedResponse();selectedSubmissionBoundary();
  check(WorkspaceCommands.unavailable().answer("AI 사용 증빙 PRJ-fixture",7,"session").orElseThrow().contains("다시 요청"),"disabled evidence never falls through to model");
  int before=calls.size();router.answer("AI 사용 증빙 PRJ-A PRJ-B",7,"session");check(calls.size()==before,"ambiguous project never sent");
  router.answer("AI 사용 증빙 PRJ-fixture SUB-one1 SUB-two2",7,"session");check(calls.size()==before,"ambiguous submission never defaults to whole project");
  var bad=WorkspaceCommandGatewayTest.make(calls,WorkspaceCommandGatewayTest.COMPANY,request->{var body=fixture();body.put("submissionAuthorized",true);return WorkspaceCommandGatewayTest.json(body);});
  try{bad.call("evidence.ai_usage",7,Map.of("projectId","PRJ-fixture")).join();throw new AssertionError("submission authorization accepted");}catch(java.util.concurrent.CompletionException expected){}
  System.out.println("EvidenceCommandTest passed (catalog rule, fixed GET, unknown/review labels, no raw context, disabled/error isolation)");
 }
}

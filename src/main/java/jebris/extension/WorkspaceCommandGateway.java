package jebris.extension;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.opportunity.OpportunityDocument;
import jebris.util.Json;
/** Thin v1/Enterprise adapter. Owns no policy ledger and never forwards raw chat or personal context. */
public final class WorkspaceCommandGateway implements WorkspaceCommands.Port {
 private final PreparationClient preparation;private final URI backend;private final Supplier<String> token,companyToken;
 private final LongFunction<String> refs,actors,companyRefs;private final java.util.function.BiPredicate<Long,String> evidenceProjects;private final Function<HttpRequest,CompletableFuture<ExtensionTransport.Response>> exchange;private final Clock clock;
 WorkspaceCommandGateway(PreparationClient preparation,String backend,Supplier<String> token,Supplier<String> companyToken,LongFunction<String> refs,LongFunction<String> actors,LongFunction<String> companyRefs,java.util.function.BiPredicate<Long,String> evidenceProjects,Function<HttpRequest,CompletableFuture<ExtensionTransport.Response>> exchange,Clock clock){this.preparation=preparation;this.backend=ExtensionTransport.backendUri(backend);this.token=token;this.companyToken=companyToken;this.refs=refs;this.actors=actors;this.companyRefs=companyRefs;this.evidenceProjects=evidenceProjects;this.exchange=exchange;this.clock=clock;}
 public static WorkspaceCommands configured(){return configured(System::getenv);}
 static WorkspaceCommands configured(Function<String,String> env){
  if(!"true".equals(env.apply("JEBRIS_WORKSPACE_COMMANDS_ENABLED")))return WorkspaceCommands.unavailable();
  try{
   WorkspaceCatalog catalog=WorkspaceCatalog.load(Path.of(env.apply("JEBRIS_WORKSPACE_COMMAND_CATALOG")));
   LongFunction<String> refs=ExtensionTransport.linkedUserRefs(env),actors=actorRefs(env),company=ExtensionTransport.linkedUserRefs(k->"JEBRIS_EXTENSION_USER_REFS_FILE".equals(k)?env.apply("JEBRIS_WORKSPACE_COMPANY_USER_REFS_FILE"):env.apply(k));
   return new WorkspaceCommands(catalog,new WorkspaceCommandGateway(PreparationClient.configured(env),env.apply("CAREERON_API"),()->env.apply("JEBRIS_CAREERON_SERVICE_TOKEN"),()->env.apply("JEBRIS_WORKSPACE_COMPANY_READ_TOKEN"),refs,actors,company,EvidenceProjectGrants.load(env.apply("JEBRIS_WORKSPACE_EVIDENCE_PROJECT_GRANTS_FILE")),ExtensionTransport::sendRequest,Clock.systemUTC()),Clock.systemUTC());
  }catch(RuntimeException e){return WorkspaceCommands.unavailable();}
 }
 static LongFunction<String> actorRefs(Function<String,String> env){
  Map<Long,String> links=ExtensionAccountLinks.loadActors(env.apply("JEBRIS_WORKSPACE_SCRUM_ACTOR_REFS_FILE"),warning->System.getLogger(WorkspaceCommandGateway.class.getName()).log(System.Logger.Level.WARNING,warning));
  return links::get;
 }
 private String owner(long member){String value=member>0?refs.apply(member):null;if(!ExtensionAccountLinks.valid(value))throw new PreparationClient.Unavailable();return value;}
 private static String id(Map<String,Object> input,String key,String pattern){Object value=input.get(key);if(!(value instanceof String text)||!text.matches(pattern))throw new PreparationClient.Unavailable();return text;}
 private static long number(Object value){if(!(value instanceof Number n)||n.longValue()<1||n.longValue()>9007199254740991L||n.doubleValue()!=n.longValue())throw new PreparationClient.Unavailable();return n.longValue();}
 private CompletableFuture<Map<String,Object>> raw(String path,String access){
  if(backend==null||access==null||!access.matches("[A-Za-z0-9_-]{32,256}"))throw new PreparationClient.Unavailable();
  HttpRequest request=HttpRequest.newBuilder(backend.resolve(path)).timeout(Duration.ofSeconds(5)).header("Accept","application/json").header("Authorization","Bearer "+access).GET().build();
  return exchange.apply(request).thenApply(response->{if(response.status()!=200||response.body().contains(access))throw new PreparationClient.Unavailable();Map<String,Object> body=Json.asMap(Json.parse(response.body()));if(body==null)throw new PreparationClient.Unavailable();return body;});
 }
 private Map<String,Object> result(PreparationClient.Result r){String access=token.get();if(access!=null&&Json.stringify(r.body()).contains(access))throw new PreparationClient.Unavailable();if(r.status()<200||r.status()>299)throw new WorkspaceCommands.Refused();return r.body();}
 @Override public CompletableFuture<Map<String,Object>> call(String command,long member,Map<String,Object> input){
  String ref=owner(member);
  return switch(command){
   case "opportunity.search"->raw("/v1/opportunities?state=open&limit=5",token.get()).thenApply(body->{if(!Long.valueOf(1).equals(body.get("schemaVersion"))||!(body.get("items") instanceof List<?> rows)||rows.size()>5)throw new PreparationClient.Unavailable();List<String> lines=new ArrayList<>();for(Object row:rows){var op=OpportunityDocument.fromV1(Json.asMap(row));lines.add(op.id()+" · v"+op.revision()+" · "+op.title());}return Map.of("summary",lines.isEmpty()?"현재 페이지에 접수 중인 공고가 없어요.":String.join("\n",lines));});
   case "opportunity.get"->{String key=id(input,"opportunityId","[A-Za-z0-9][A-Za-z0-9._:@-]{0,159}");if(!PreparationClient.validOpportunity(key,1))throw new PreparationClient.Unavailable();yield raw("/v1/opportunities/"+key,token.get()).thenApply(body->{var op=OpportunityDocument.fromV1(body);if(!key.equals(op.id()))throw new PreparationClient.Unavailable();return Map.of("title",op.title()==null?"확인 필요":op.title(),"revision",op.revision(),"ready","open".equals(body.get("state"))&&body.get("verifiedAt") instanceof String);});}
   case "prep.request"->preparation.submit(member,id(input,"opportunityId","[A-Za-z0-9][A-Za-z0-9._:@-]{0,159}"),number(input.get("revision"))).thenApply(this::result);
   case "proposal.list"->preparation.compare(member,id(input,"requestId","PRQ-[A-Za-z0-9_-]{4,76}")).thenApply(this::result);
   case "proposal.decide"->preparation.decide(member,id(input,"proposalId","PRP-[a-f0-9]{40}"),number(input.get("version")),id(input,"digest","sha256:[a-f0-9]{64}"),id(input,"decision","approve|rework|reject|defer")).thenApply(this::result);
   case "team.scrum_draft"->{String project=id(input,"projectId","[A-Za-z0-9_-]{1,80}"),actor=actors.apply(member),date=LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul"))).toString();if(!PreparationClient.validOpportunity(actor,1))throw new PreparationClient.Unavailable();yield raw("/v1/projects/"+project+"/scrum-draft?actorRef="+java.net.URLEncoder.encode(actor,java.nio.charset.StandardCharsets.UTF_8)+"&date="+date,token.get()).thenApply(body->{if(!Long.valueOf(1).equals(body.get("schemaVersion"))||!project.equals(body.get("projectId"))||!actor.equals(body.get("actorRef"))||!date.equals(body.get("date"))||!Boolean.FALSE.equals(body.get("generatedWithAi"))||!(body.get("did") instanceof List<?> did)||did.size()>20)throw new PreparationClient.Unavailable();List<String> lines=new ArrayList<>();for(Object item:did){Object text=Json.asMap(item).get("text");if(!(text instanceof String line)||line.isBlank()||line.length()>512)throw new PreparationClient.Unavailable();lines.add(line);}return Map.of("summary",lines.isEmpty()?"오늘 스크럼 초안에 기록된 활동이 없어요.":"스크럼 초안 · 저장/발송 전\n"+String.join("\n",lines));});}
   case "evidence.ai_usage"->{String project=id(input,"projectId","[A-Za-z0-9_-]{1,80}"),submission=input.containsKey("submissionId")?id(input,"submissionId","SUB-[A-Za-z0-9_-]{4,76}"):null;if(!evidenceProjects.test(member,project))throw new PreparationClient.Unavailable();yield raw("/v1/projects/"+project+"/ai-usage-evidence"+(submission==null?"":"?submissionId="+submission),token.get()).thenApply(body->AiUsageEvidenceView.project(body,project,submission));}
   case "company.status"->{String access=companyToken.get();if(!ref.equals(companyRefs.apply(member))||access==null||access.equals(token.get()))throw new PreparationClient.Unavailable();yield raw("/api/company/readiness",access).thenApply(body->{Map<String,Object> org=Json.asMap(body.get("organization")),ops=Json.asMap(body.get("operations"));return Map.of("summary","회사 현황 · 등록 "+count(org.get("registered"))+" · 활성 "+count(org.get("active"))+" · 대기 "+count(ops.get("queued"))+" · 실행 "+count(ops.get("running"))+" · 운영 준비 "+flag(body.get("productionReady")));});}
   default->throw new PreparationClient.Unavailable();
  };
 }
 private static long count(Object value){if(!(value instanceof Long n)||n<0)throw new PreparationClient.Unavailable();return n;}
 private static String flag(Object value){if(!(value instanceof Boolean b))throw new PreparationClient.Unavailable();return b?"충족":"미충족";}
}

package jebris.extension.commands;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
/** Local command selection/confirmation only. Policies and writes stay in existing workspace APIs. */
public final class WorkspaceCommands {
 public static final class Refused extends RuntimeException {private static final long serialVersionUID=1L;}
 public record Answer(String speech,Map<String,Object> card) {}
 public interface Port {CompletableFuture<Map<String,Object>> call(String command,long member,Map<String,Object> input);}
 private record Pending(String command,Map<String,Object> input,long expires) {}
 private static final class State {volatile Pending pending;volatile boolean busy;volatile boolean uncertain;volatile long touched;volatile Map<String,Map<String,Object>> proposals=Map.of();volatile List<String> order=List.of();volatile long comparedAt;}
 private final Map<String,State> sessions=new HashMap<>();private final Port port;private final Clock clock;private final WorkspaceCatalog catalog;private final boolean recognize;
 public WorkspaceCommands(WorkspaceCatalog catalog,Port port,Clock clock){this(catalog,port,clock,true);}
 private WorkspaceCommands(WorkspaceCatalog catalog,Port port,Clock clock,boolean recognize){this.catalog=catalog;this.port=port;this.clock=clock;this.recognize=recognize;}
 public static WorkspaceCommands disabled(){return new WorkspaceCommands(null,null,Clock.systemUTC(),false);}
 public static WorkspaceCommands unavailable(){return new WorkspaceCommands(null,null,Clock.systemUTC(),true);}
 private static String one(String text,String pattern){var m=Pattern.compile(pattern).matcher(text);if(!m.find())return null;String id=m.group();return m.find()?null:id;}
 private Map<String,Object> call(String name,long member,Map<String,Object> input)throws Exception{catalog.command(name);var future=port.call(name,member,input);try{Map<String,Object> result=future.get(5500,TimeUnit.MILLISECONDS);if(result==null)throw new IllegalArgumentException();return result;}catch(InterruptedException e){future.cancel(true);Thread.currentThread().interrupt();throw e;}catch(java.util.concurrent.TimeoutException e){future.cancel(true);throw e;}}
 public Optional<String> answer(String raw,long member,String session){return answerDetailed(raw,member,session).map(Answer::speech);}
 private static Optional<Answer> result(String text){return Optional.of(new Answer(text,Map.of()));}
 public Optional<Answer> answerDetailed(String raw,long member,String session){
  if(!recognize||raw==null)return Optional.empty();String text=raw.strip(),lower=text.toLowerCase(Locale.ROOT);
  String command=(lower.contains("증빙")&&(lower.contains("ai")||lower.contains("인공지능")))||lower.startsWith("evidence.ai_usage")?"evidence.ai_usage":
   lower.contains("공고")&&(lower.contains("찾")||lower.contains("목록"))||lower.startsWith("opportunity.search")?"opportunity.search":
   (lower.contains("준비해")&&(lower.contains("공고")||text.contains("OPP-")))||lower.startsWith("prep.request")?"prep.request":
   lower.contains("기획안")&&(lower.contains("보여")||lower.contains("비교"))||lower.startsWith("proposal.list")?"proposal.list":
   ((lower.contains("승인")||lower.contains("반려")||lower.contains("보완")||lower.contains("보류"))&&(lower.contains("기획안")||text.contains("PRP-")))||lower.startsWith("proposal.decide")?"proposal.decide":
   lower.contains("스크럼 초안")||lower.startsWith("team.scrum_draft")?"team.scrum_draft":
   lower.contains("회사 현황")||lower.startsWith("company.status")?"company.status":
   lower.contains("포트폴리오 만들")||lower.startsWith("portfolio.build")?"portfolio.build":null;
  boolean confirm=List.of("확인","실행","다시 확인").contains(text),cancel=text.equals("취소");
  String key=member+":"+session;State state;
  synchronized(sessions){
   state=sessions.get(key);
   if(command==null&&(!(confirm||cancel)||state==null||state.pending==null))return Optional.empty();
   if(member<=0||session==null||session.isBlank()||session.length()>160)return result("로그인한 대화에서 다시 요청해 주세요.");
   if(catalog==null||port==null)return result("워크스페이스 명령을 지금 사용할 수 없어요. 연결 설정을 확인한 뒤 같은 명령을 다시 요청해 주세요.");
   if(state==null){sessions.entrySet().removeIf(e->!e.getValue().busy&&!e.getValue().uncertain&&clock.millis()-e.getValue().touched>300000);if(sessions.size()>=256)return result("워크스페이스 확인 요청이 많아요. 잠시 후 다시 요청해 주세요.");state=new State();state.touched=clock.millis();sessions.put(key,state);}
   synchronized(state){if(state.busy)return result("이전 워크스페이스 요청을 처리하고 있어요.");state.busy=true;}
  }
  try{
   if(cancel){if(state.uncertain)return result("이전 요청의 결과를 먼저 확인해야 해요. 같은 요청은 다시 확인이라고 말씀해 주세요.");state.pending=null;return result("워크스페이스 실행 요청을 취소했어요.");}
   if(confirm){if(state.uncertain&&!text.equals("다시 확인"))return result("이전 요청의 결과를 확인하려면 다시 확인이라고 말씀해 주세요.");Pending p=state.pending;if(p==null)return result("확인할 워크스페이스 요청이 없어요.");if(clock.millis()>p.expires&&!state.uncertain){state.pending=null;state.uncertain=false;return result("확인 시간이 지났어요. 원장 기록을 확인한 뒤 다시 요청해 주세요.");}
    Map<String,Object> result;try{result=call(p.command,member,p.input);}catch(Exception e){Throwable cause=e;while(cause.getCause()!=null)cause=cause.getCause();if(cause instanceof Refused){state.pending=null;state.uncertain=false;return result("현재 기록으로 실행할 수 없어요. 최신 공고나 기획안을 다시 확인해 주세요.");}state.uncertain=true;return result("요청 결과를 확인하지 못했어요. 자동으로 다시 보내지 않아요. 같은 요청을 확인하려면 다시 확인이라고 말씀해 주세요.");}
    state.pending=null;state.uncertain=false;
    return result(p.command.equals("prep.request")?"준비 요청을 저장했어요. 기획안 보여줘 "+result.get("requestId")+"라고 말씀해 주세요.":decisionReceipt(result));
   }
   if(state.pending!=null&&state.uncertain&&(command.equals("prep.request")||command.equals("proposal.decide")))return result("이전 요청의 결과를 먼저 확인해 주세요. 다시 확인은 같은 요청을 사용해요.");
   if(command!=null&&!state.uncertain)state.pending=null;
   if(command.equals("evidence.ai_usage")){
    String project=one(text,"(?<![A-Za-z0-9_-])(?:PRJ|IN)-[A-Za-z0-9_-]{1,75}(?![A-Za-z0-9_-])"),submission=one(text,"(?<![A-Za-z0-9_-])SUB-[A-Za-z0-9_-]{4,76}(?![A-Za-z0-9_-])");
    if(project==null)return result("증빙을 확인할 프로젝트 식별자 하나를 알려 주세요.");
    if(text.contains("SUB-")&&submission==null)return result("제출본 식별자 하나만 정확히 알려 주세요.");
    Map<String,Object> input=submission==null?Map.of("projectId",project):Map.of("projectId",project,"submissionId",submission);var evidence=call(command,member,input);
    return Optional.of(new Answer(shorten((String)evidence.get("summary")),cast(evidence.get("card"))));
   }
   if(command.equals("portfolio.build"))return result("포트폴리오 명령은 Studio 연결 검증 뒤 사용할 수 있어요.");
   if(command.equals("opportunity.search")){Map<String,Object> result=call(command,member,Map.of());return result(shorten((String)result.get("summary")));}
   if(command.equals("prep.request")){String id=one(text,"(?<![A-Za-z0-9_-])OPP-[A-Za-z0-9._:@-]{1,155}(?![A-Za-z0-9_-])");if(id==null||!jebris.extension.PreparationClient.validOpportunity(id,1))return result("준비할 공고의 OPP 식별자 하나를 알려 주세요.");Map<String,Object> op=call("opportunity.get",member,Map.of("opportunityId",id));if(!Boolean.TRUE.equals(op.get("ready")))return result("최신 공고 조건을 확인한 뒤 준비할 수 있어요.");
    state.proposals=Map.of();state.order=List.of();state.pending=new Pending(command,Map.of("opportunityId",id,"revision",op.get("revision")),clock.millis()+300000);state.uncertain=false;return result(op.get("title")+" · 공고 v"+op.get("revision")+" 준비안을 만들까요? 실행하려면 확인, 취소하려면 취소라고 말씀해 주세요.");}
   if(command.equals("proposal.list")){String id=one(text,"(?<![A-Za-z0-9_-])PRQ-[A-Za-z0-9_-]{4,76}(?![A-Za-z0-9_-])");if(id==null)return result("준비 요청의 PRQ 식별자 하나를 알려 주세요.");state.proposals=Map.of();state.order=List.of();Map<String,Object> result=call(command,member,Map.of("requestId",id));Map<String,Map<String,Object>> drafts=new java.util.LinkedHashMap<>();StringBuilder summary=new StringBuilder((state.uncertain?"이전 결과 불명 요청은 다시 확인으로 별도 확인해 주세요.\n":"")+"기획안 비교 요약 · 아래 카드에서 단계·근거·커리큘럼을 확인해 주세요.\n");
    for(Object item:(List<?>)result.get("proposals")){Map<String,Object> p=cast(item);drafts.put((String)p.get("proposalId"),p);summary.append(p.get("proposalId")).append(" · v").append(p.get("version")).append(" · ").append(clip(p.get("title"),40)).append("\n대안: ").append(clip(p.get("tradeoffs"),35)).append(" · 단계: ").append(clip(p.get("steps"),35)).append(" · 근거: ").append(evidence(p.get("evidence"))).append("\n");if(p.get("planningKit") instanceof Map<?,?> kit){summary.append("규정: ").append(review(kit.get("ruleReview"))).append(" · 기능: ").append(features(kit.get("features"))).append("\n");}}
    state.proposals=Map.copyOf(drafts);state.order=List.copyOf(drafts.keySet());state.comparedAt=clock.millis();return Optional.of(new Answer(shorten(summary.toString()),Map.of("kind","proposal-comparison","requestId",id,"goal",result.getOrDefault("goal","기획안 비교"),"currentApproach",result.getOrDefault("currentApproach","확인 필요"),"proposals",result.get("proposals"))));}
   if(command.equals("proposal.decide")){String id=one(text,"(?<![A-Za-z0-9_-])PRP-[a-f0-9]{40}(?![A-Za-z0-9_-])");int explicit=count(text,"(?<![A-Za-z0-9_-])PRP-[a-f0-9]{40}(?![A-Za-z0-9_-])"),number=selection(lower);boolean numbered=Pattern.compile("[0-9]+번\s*기획안|첫 번째 기획안|두 번째 기획안|세 번째 기획안").matcher(lower).find();if(explicit>1||(explicit>0&&numbered)||(numbered&&number==0))return result("기획안 식별자나 번호 하나만 선택해 주세요.");if(id==null){int selected=number;if(selected>=1&&selected<=state.order.size())id=state.order.get(selected-1);}
    Map<String,Object> p=id==null||clock.millis()-state.comparedAt>300000?null:state.proposals.get(id);if(p==null)return result("먼저 이 대화에서 기획안을 비교하고 PRP 식별자 하나를 선택해 주세요.");String decision=decision(lower);if(decision==null)return result("승인/보완/반려/보류 중 결정 하나를 명확히 말씀해 주세요.");
    state.pending=new Pending(command,Map.of("proposalId",id,"version",p.get("version"),"digest",p.get("digest"),"decision",decision),clock.millis()+300000);state.uncertain=false;
    return result(id+" · "+clip(p.get("title"),80)+" · 기획안 v"+p.get("version")+" · "+label(decision)+" 결정을 기록할까요?"+(decision.equals("approve")&&p.containsKey("planningKit")?" 승인은 프로젝트 자동 생성에 동의하는 결정이며 운영 활성화 전에는 생성하지 않아요.":"")+" 실행하려면 확인, 취소하려면 취소라고 말씀해 주세요.");}
   if(command.equals("team.scrum_draft")){String id=one(text,"(?<![A-Za-z0-9_-])(?:PRJ|PROJECT)-[A-Za-z0-9_-]{1,71}(?![A-Za-z0-9_-])");if(id==null)return result("스크럼을 확인할 프로젝트 식별자 하나를 알려 주세요.");var draft=call(command,member,Map.of("projectId",id));return Optional.of(new Answer(shorten((String)draft.get("summary")),draft.containsKey("card")?cast(draft.get("card")):Map.of()));}
   return result(shorten((String)call(command,member,Map.of()).get("summary")));
  }catch(Exception e){return result("워크스페이스 명령을 지금 처리하지 못했어요. 연결과 최신 기록을 확인한 뒤 같은 명령을 다시 요청해 주세요.");}
  finally{synchronized(state){state.busy=false;state.touched=clock.millis();}}
 }
 private static String decisionReceipt(Map<String,Object> receipt){
  String message="기획안 결정을 기록했어요.";
  if(receipt.get("createdTaskIds") instanceof List<?> tasks&&!tasks.isEmpty())message+=" 생성된 업무: "+String.join(", ",tasks.stream().map(String::valueOf).toList())+".";
  else message+=" 이번 결정으로 생성된 새 업무가 없어요.";
  if(receipt.get("pendingWorkIntentId") instanceof String intent)message+=" 업무 연결 대기: "+intent+". 처리 상태는 포털에서 확인해 주세요.";
  return message;
 }
 private static int count(String value,String expression){var m=Pattern.compile(expression).matcher(value);int count=0;while(m.find())count++;return count;}
 private static int selection(String text){var m=Pattern.compile("(?<![0-9])([1-3])번\s*기획안|첫 번째 기획안|두 번째 기획안|세 번째 기획안").matcher(text);if(!m.find())return 0;String word=m.group();int selected=word.startsWith("첫")?1:word.startsWith("두")?2:word.startsWith("세")?3:Integer.parseInt(m.group(1));return m.find()?0:selected;}
 private static String label(String decision){return switch(decision){case "approve"->"승인";case "reject"->"반려";case "rework"->"보완";case "defer"->"보류";default->throw new IllegalArgumentException();};}
 private static String clip(Object value,int limit){String text=value==null?"미확인":String.valueOf(value);return text.length()<=limit?text:text.substring(0,limit)+"…";}
 private static String evidence(Object value){if(value instanceof List<?> items&&!items.isEmpty()&&items.get(0) instanceof Map<?,?> fact)return clip(fact.get("claim"),25);return "미확인";}
 private static String features(Object value){if(value instanceof List<?> items)return clip(items.stream().filter(x->x instanceof Map<?,?>).map(x->String.valueOf(((Map<?,?>)x).get("title"))).toList(),35);return "미확인";}
 private static String review(Object value){if(value instanceof Map<?,?> r)return switch(String.valueOf(r.get("status"))){case "allowed"->"확인됨";case "blocked"->"금지 조건 있음";default->"확인 필요";};return "미확인";}
 private static String decision(String text){
  java.util.Set<String> values=new java.util.HashSet<>();
  if(text.contains("승인")||Pattern.compile("(?<![a-z_])approve(?![a-z_])").matcher(text).find())values.add("approve");
  if(text.contains("반려")||Pattern.compile("(?<![a-z_])reject(?![a-z_])").matcher(text).find())values.add("reject");
  if(text.contains("보완")||Pattern.compile("(?<![a-z_])rework(?![a-z_])").matcher(text).find())values.add("rework");
  if(text.contains("보류")||Pattern.compile("(?<![a-z_])defer(?![a-z_])").matcher(text).find())values.add("defer");
  return values.size()==1?values.iterator().next():null;
 }
 private static String shorten(String value){if(value==null||value.isBlank())throw new IllegalArgumentException();return value.length()<=1300?value:value.substring(0,1200)+"\n일부만 표시했어요. 자세한 내용은 포털에서 확인해 주세요.";}
 @SuppressWarnings("unchecked")private static Map<String,Object> cast(Object x){return (Map<String,Object>)x;}
}

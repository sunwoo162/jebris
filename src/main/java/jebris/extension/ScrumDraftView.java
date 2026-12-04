package jebris.extension;

import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jebris.util.Json;

/** Existing F-3 GET -> dated read-only card. Citations stay whole, outside the spoken summary. */
final class ScrumDraftView {
 private static void require(boolean condition){if(!condition)throw new PreparationClient.Unavailable();}
 private static Map<String,Object> object(Object value,String...keys){require(value instanceof Map<?,?>);var result=Json.asMap(value);require(result.keySet().equals(Set.of(keys)));return result;}
 private static String text(Object value,int max){require(value instanceof String);String result=(String)value;require(!result.isBlank()&&result.length()<=max);return result;}
 private static String activityId(Object value){String id=text(value,160);require(PreparationClient.validOpportunity(id,1));return id;}
 private static boolean safe(String value){return value!=null&&!value.matches("(?s).*[\\s\\p{Cntrl}<>].*")&&!value.matches("(?s).*[^\\s@]+@[^\\s@]+\\.[A-Za-z]{2,}.*")&&!value.matches("(?s).*(?:01[016789][-. ]?\\d{3,4}[-. ]?\\d{4}|\\+82[-. ]?1[016789][-. ]?\\d{3,4}[-. ]?\\d{4}).*");}
 private static String citationUrl(Object value){
  String url=text(value,2048);require(safe(url));
  try{URI uri=URI.create(url);require(Set.of("https","http").contains(uri.getScheme())&&uri.getHost()!=null&&uri.getRawUserInfo()==null&&safe(uri.toString())&&safe(uri.getPath()==null?"/":uri.getPath())&&(uri.getQuery()==null||safe(uri.getQuery()))&&(uri.getFragment()==null||safe(uri.getFragment())));}
  catch(IllegalArgumentException e){throw new PreparationClient.Unavailable();}
  return url;
 }
 static Map<String,Object> project(Map<String,Object> body,String project,String actor,String date){
  object(body,"schemaVersion","projectId","actorRef","date","sourceDate","generatedWithAi","truncated","did");
  require(Long.valueOf(1).equals(body.get("schemaVersion"))&&project.equals(body.get("projectId"))&&actor.equals(body.get("actorRef"))&&date.equals(body.get("date")));
  String sourceDate=LocalDate.parse(date).minusDays(1).toString();require(sourceDate.equals(body.get("sourceDate"))&&Boolean.FALSE.equals(body.get("generatedWithAi"))&&body.get("truncated") instanceof Boolean);
  require(body.get("did") instanceof List<?>);List<?> did=(List<?>)body.get("did");require(did.size()<=20);
  List<Map<String,Object>> lines=new ArrayList<>();Set<String> seen=new HashSet<>();
  for(Object value:did){
   var line=object(value,"text","citations");String label=text(line.get("text"),512);require(List.of("GitHub commit 기록","GitHub pr 기록","Figma design_version 기록").contains(label));
   require(line.get("citations") instanceof List<?>);List<?> refs=(List<?>)line.get("citations");require(refs.size()==1);
   var ref=object(refs.get(0),"activityId","url");String id=activityId(ref.get("activityId"));require(seen.add(id));
   lines.add(Map.of("text",label,"citations",List.of(Map.of("activityId",id,"url",citationUrl(ref.get("url"))))));
  }
  boolean partial=(Boolean)body.get("truncated");
  Map<String,Object> card=Map.of("kind","scrum-draft","projectId",project,"date",date,"sourceDate",sourceDate,"did",List.copyOf(lines),"generatedWithAi",false,"truncated",partial);
  String summary="스크럼 초안 · "+date+" · 전날 "+sourceDate+" KST · 저장/발송 전 · AI 미사용. "+(lines.isEmpty()?"해당 기간에 기록된 활동이 없어요.":"기록 "+lines.size()+"건의 근거는 아래 카드에서 확인해 주세요.")+(partial?" 일부 기록만 표시했어요.":"");
  return Map.of("summary",summary,"card",card);
 }
}

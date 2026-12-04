package jebris.extension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Untrusted evidence response -> bounded text/card fields. Never grants submission or AI permission. */
final class AiUsageEvidenceView {
 private static void require(boolean ok){if(!ok)throw new PreparationClient.Unavailable();}
 private static Map<String,Object> map(Object value){require(value instanceof Map<?,?>);return jebris.util.Json.asMap(value);}
 private static String text(Object value,int limit){require(value instanceof String);String text=(String)value;require(!text.isBlank()&&text.length()<=limit);return text;}
 private static long integer(Object value){require(value instanceof Long);long n=(Long)value;require(n>=0&&n<=9007199254740991L);return n;}
 private static Object tri(Object value){require(value instanceof Boolean||"unknown".equals(value));return value;}
 private static String digest(Object value){String s=text(value,71);require(s.matches("sha256:[a-f0-9]{64}"));return s;}
 private static List<?> list(Object value,int maximum){require(value instanceof List<?>);List<?> result=(List<?>)value;require(result.size()<=maximum);return result;}
 private static Map<String,Object> fields(Map<String,Object> source,String... keys){Map<String,Object> target=new LinkedHashMap<>();for(String key:keys)if(source.containsKey(key))target.put(key,source.get(key));return target;}
 private static Map<String,Object> texts(Map<String,Object> source,String...keys){
  Map<String,Object> result=new LinkedHashMap<>();for(String key:keys)if(source.containsKey(key)){
   Object value=source.get(key);if(value==null&&key.equals("taskId")){result.put(key,null);continue;}
   int limit=key.equals("url")?2048:key.equals("notes")?2000:key.equals("aiRules")?1000:160;result.put(key,text(value,limit));
  }return result;
 }
 private static Map<String,Object> rules(Map<String,Object> source){
  require("application_assistance".equals(source.get("scope")));var result=texts(source,"state","scope","briefDigest","aiRules","applicationAiUse","notes");
  if(source.containsKey("projectVersion")){require(integer(source.get("projectVersion"))>0);result.put("projectVersion",source.get("projectVersion"));}
  if(source.containsKey("deadlineElapsed")){require(source.get("deadlineElapsed") instanceof Boolean);result.put("deadlineElapsed",source.get("deadlineElapsed"));}
  return result;
 }
 private static Map<String,Object> counts(Object raw,List<Map<String,Object>> rows){
  Map<String,Object> value=map(raw);long yes=0,no=0,unknown=0;for(var row:rows){Object state=tri(row.get("aiAssisted"));if(Boolean.TRUE.equals(state))yes++;else if(Boolean.FALSE.equals(state))no++;else unknown++;}
  require(integer(value.get("records"))==rows.size()&&integer(value.get("assisted"))==yes&&integer(value.get("unassisted"))==no&&integer(value.get("unknown"))==unknown);
  return Map.of("records",(long)rows.size(),"assisted",yes,"unassisted",no,"unknown",unknown);
 }
 private static Map<String,Object> ratio(Object raw,Map<String,Object> counts){
  var value=map(raw);long records=(Long)counts.get("records"),unknown=(Long)counts.get("unknown");require(integer(value.get("denominator"))==records&&integer(value.get("numerator"))==unknown);
  Object n=value.get("value");require(records==0?n==null:n instanceof Number&&Math.abs(((Number)n).doubleValue()-(double)unknown/records)<1e-12);
  return fields(value,"numerator","denominator","value");
 }
 static Map<String,Object> project(Map<String,Object> body,String project,String submissionId){
  require(Long.valueOf(1).equals(body.get("schemaVersion"))&&project.equals(body.get("projectId")));
  require(Boolean.FALSE.equals(body.get("submissionAuthorized"))&&Boolean.FALSE.equals(body.get("generatedWithAi"))&&Boolean.FALSE.equals(body.get("declarationVerifiedBySystem")));
  var comparison=map(body.get("comparison"));require("needs_review".equals(comparison.get("status"))&&Boolean.FALSE.equals(comparison.get("complianceVerified"))&&Boolean.FALSE.equals(comparison.get("outputPermissionVerified")));
  List<Map<String,Object>> items=new ArrayList<>(),nativeItems=new ArrayList<>();
  for(Object item:list(body.get("items"),1000)){
   var row=map(item);text(row.get("activityId"),160);digest(row.get("digest"));tri(row.get("aiAssisted"));require(List.of("commit","design_version").contains(row.get("kind")));
   var copy=texts(row,"activityId","taskId","kind","source","repo","file","occurredAt","url","digest","declarationBasis");copy.put("aiAssisted",row.get("aiAssisted"));items.add(copy);
  }
  for(Object item:list(body.get("nativeArtifacts"),1000)){
   var row=map(item);require(text(row.get("artifactId"),80).matches("ART-[A-Za-z0-9_-]{1,76}"));digest(row.get("digest"));tri(row.get("aiAssisted"));require(row.get("currentContext") instanceof Boolean&&Boolean.FALSE.equals(row.get("declarationVerifiedBySystem")));
   var copy=texts(row,"artifactId","taskId","digest","declarationBasis");require(integer(row.get("projectVersion"))>0);copy.put("projectVersion",row.get("projectVersion"));copy.put("currentContext",row.get("currentContext"));copy.put("aiAssisted",row.get("aiAssisted"));copy.put("declarationVerifiedBySystem",false);nativeItems.add(copy);
  }
  var activityCounts=counts(body.get("totals"),items);var nativeCounts=counts(body.get("nativeTotals"),nativeItems);
  var rules=map(body.get("rules"));require(List.of("unavailable","current_approved").contains(rules.get("state")));
  if("current_approved".equals(rules.get("state")))text(rules.get("aiRules"),1000);
  Map<String,Object> card=new LinkedHashMap<>();card.put("kind","ai-usage-evidence");card.put("projectId",project);card.put("items",List.copyOf(items));card.put("totals",activityCounts);card.put("unknownRatio",ratio(body.get("unknownRatio"),activityCounts));card.put("nativeArtifacts",List.copyOf(nativeItems));card.put("nativeTotals",nativeCounts);
  card.put("rules",rules(rules));card.put("comparison",Map.of("status","needs_review","complianceVerified",false,"outputPermissionVerified",false));
  if(submissionId==null){require(body.get("submission")==null);}else{
   var submission=map(body.get("submission"));require(submissionId.equals(submission.get("submissionId"))&&Boolean.FALSE.equals(submission.get("fileDigestVerifiedBySystem"))&&Boolean.FALSE.equals(submission.get("submissionAuthorized")));
   require(integer(submission.get("projectVersion"))>0);List<Map<String,Object>> files=new ArrayList<>();Map<String,Map<String,Object>> all=new LinkedHashMap<>();
   for(Object rawFile:list(submission.get("files"),20)){
    var file=map(rawFile);require(text(file.get("fileId"),80).matches("FILE-[A-Za-z0-9_-]{1,75}"));digest(file.get("digest"));Map<String,Map<String,Object>> selected=new LinkedHashMap<>();List<Map<String,Object>> refs=new ArrayList<>();List<String> activityIds=new ArrayList<>();
    for(Object rawRef:list(file.get("artifacts"),20)){var ref=map(rawRef);String id=text(ref.get("artifactId"),80);var found=nativeItems.stream().filter(row->id.equals(row.get("artifactId"))).findFirst().orElseThrow(PreparationClient.Unavailable::new);require(digest(ref.get("digest")).equals(found.get("digest"))&&Boolean.TRUE.equals(found.get("currentContext")));require(found.get("projectVersion").equals(submission.get("projectVersion")));selected.put("artifact:"+id,found);refs.add(Map.of("artifactId",id,"digest",found.get("digest")));}
    for(Object rawId:list(file.get("activityIds"),100)){String id=text(rawId,160);var found=items.stream().filter(row->id.equals(row.get("activityId"))).findFirst().orElseThrow(PreparationClient.Unavailable::new);selected.put("activity:"+id,found);activityIds.add(id);}
    require(!selected.isEmpty());all.putAll(selected);var counted=counts(file.get("totals"),List.copyOf(selected.values()));var copy=fields(file,"fileId","digest");copy.put("artifacts",List.copyOf(refs));copy.put("activityIds",List.copyOf(activityIds));copy.put("totals",counted);copy.put("unknownRatio",ratio(file.get("unknownRatio"),counted));files.add(copy);
   }
   require(!files.isEmpty());var counted=counts(submission.get("totals"),List.copyOf(all.values()));var copy=fields(submission,"submissionId","projectVersion");copy.put("files",List.copyOf(files));copy.put("totals",counted);copy.put("unknownRatio",ratio(submission.get("unknownRatio"),counted));copy.put("fileDigestVerifiedBySystem",false);copy.put("submissionAuthorized",false);card.put("submission",copy);
  }
  card.put("submissionAuthorized",false);card.put("declarationVerifiedBySystem",false);
  String summary="AI 사용 증빙 · 커밋/디자인 미확인 "+activityCounts.get("unknown")+"/"+activityCounts.get("records")+" · 산출물 미확인 "+nativeCounts.get("unknown")+"/"+nativeCounts.get("records")+". AI 사용 여부는 선언값이며 규정은 사람 검토가 필요해요. 제출 승인이 아니에요.";
  return Map.of("summary",summary,"card",Collections.unmodifiableMap(card));
 }
}

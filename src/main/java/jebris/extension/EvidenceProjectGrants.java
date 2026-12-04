package jebris.extension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import jebris.util.Json;

/** Explicit local member/project grants for evidence; service-token grants alone are insufficient. */
final class EvidenceProjectGrants {
 private EvidenceProjectGrants() {}
 static BiPredicate<Long,String> load(String filename){
  if(filename==null||filename.isBlank())return (member,project)->false;
  try{
   byte[] bytes;try(var stream=Files.newInputStream(Path.of(filename))){bytes=stream.readNBytes(64001);}if(bytes.length>64000)throw new IllegalArgumentException();
   Object root=Json.parse(new String(bytes,StandardCharsets.UTF_8));if(!(root instanceof List<?> rows)||rows.isEmpty()||rows.size()>256)throw new IllegalArgumentException();
   Set<String> grants=new HashSet<>();
   for(Object value:rows){var row=Json.asMap(value);if(row==null||!row.keySet().equals(Set.of("memberId","projectId"))||!(row.get("memberId") instanceof Long member)||member<=0||!(row.get("projectId") instanceof String project)||!project.matches("[A-Za-z0-9_-]{1,80}")||!grants.add(member+":"+project))throw new IllegalArgumentException();}
   Set<String> allowed=Set.copyOf(grants);return (member,project)->member!=null&&allowed.contains(member+":"+project);
  }catch(Exception e){System.getLogger(EvidenceProjectGrants.class.getName()).log(System.Logger.Level.WARNING,"AI evidence member/project grants are unavailable");return (member,project)->false;}
 }
}

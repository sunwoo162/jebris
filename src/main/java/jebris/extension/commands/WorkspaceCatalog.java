package jebris.extension.commands;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jebris.util.Json;
/** Read the shared W-3 source; the fixed projection refuses path/auth/confirmation drift. */
public final class WorkspaceCatalog {
 public record Command(String name,String method,String path,String authentication,boolean confirmation) {}
 private final Map<String,Command> commands;
 private WorkspaceCatalog(Map<String,Command> commands){this.commands=Map.copyOf(commands);}
 private static final Map<String,String> PATHS=Map.ofEntries(
  Map.entry("opportunity.search","/v1/opportunities"),Map.entry("opportunity.get","/v1/opportunities/{opportunityId}"),
  Map.entry("prep.request","/v1/prep-requests"),Map.entry("proposal.list","/v1/prep-requests/{requestId}"),
  Map.entry("proposal.get","/v1/proposals/{proposalId}"),Map.entry("proposal.decide","/v1/decisions"),
  Map.entry("evidence.ai_usage","/v1/projects/{projectId}/ai-usage-evidence"),
  Map.entry("evidence.declare_artifact","/v1/projects/{projectId}/ai-usage-evidence/artifacts"),
  Map.entry("evidence.bind_submission","/v1/projects/{projectId}/ai-usage-evidence/submissions"),
  Map.entry("team.scrum_draft","/v1/projects/{projectId}/scrum-draft"),Map.entry("company.status","/api/company/readiness"));
 public static WorkspaceCatalog load(Path file){
  try{
   byte[] bytes;try(var stream=Files.newInputStream(file)){bytes=stream.readNBytes(262145);}if(bytes.length>262144)throw new IllegalArgumentException();
   Map<String,Object> root=Json.asMap(Json.parse(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)));Map<String,Command> result=new LinkedHashMap<>();
   if(!Long.valueOf(1).equals(root.get("schemaVersion"))||!(root.get("commands") instanceof List<?> values))throw new IllegalArgumentException();
   for(Object item:values){Map<String,Object> c=Json.asMap(item);String name=(String)c.get("name");if(!PATHS.containsKey(name))continue;
    Map<String,Object> t=Json.asMap(c.get("transport"));boolean write=name.equals("prep.request")||name.equals("proposal.decide")||name.equals("evidence.declare_artifact")||name.equals("evidence.bind_submission");
    String scope=switch(name){case "prep.request"->"prep:write";case "proposal.list"->"prep:write";case "proposal.get"->"proposal:read";case "proposal.decide"->"decision:write";case "team.scrum_draft","evidence.ai_usage"->"activity:read";case "evidence.declare_artifact","evidence.bind_submission"->"activity:ingest";case "company.status"->"work:read";default->"opportunity:read";};
    String auth=name.equals("company.status")?"enterprise-token":"v1-service-token",method=write?"POST":"GET";
    if(!List.of(scope).equals(c.get("scopes"))||!method.equals(t.get("method"))||!PATHS.get(name).equals(t.get("path"))||!auth.equals(t.get("authentication"))||!"careeron".equals(t.get("service"))||!(write?"required":"none").equals(c.get("confirmation"))||!(write?"write":"read").equals(c.get("effect"))||"planned".equals(c.get("availability"))||result.containsKey(name))throw new IllegalArgumentException();
    result.put(name,new Command(name,method,PATHS.get(name),auth,write));
   }
   if(!result.keySet().equals(PATHS.keySet()))throw new IllegalArgumentException();return new WorkspaceCatalog(result);
  }catch(Exception e){throw new IllegalArgumentException("Workspace command catalog is unavailable or incompatible");}
 }
 public Command command(String name){Command c=commands.get(name);if(c==null)throw new IllegalArgumentException("Unsupported workspace command");return c;}
 public int size(){return commands.size();}
}

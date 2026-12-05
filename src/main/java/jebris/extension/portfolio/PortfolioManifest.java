package jebris.extension.portfolio;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jebris.util.Json;

/** Separate Studio manifest: never interpreted as a Career-on /v1 extension endpoint. */
public final class PortfolioManifest {
    private PortfolioManifest() {}
    private static Map<String,Object> read(Path file)throws Exception {
        try(var in=Files.newInputStream(file)) {
            byte[] bytes=in.readNBytes(262145);if(bytes.length>262144)throw new IllegalArgumentException();
            return Json.asMap(Json.parse(new String(bytes,StandardCharsets.UTF_8)));
        }
    }
    public static void validate(Path manifest,Path catalog) {
        try {
            var m=read(manifest);
            if(!Map.of("schemaVersion",1L,"id","portfolio","defaultEnabled",false,"loopbackOnly",true,
                    "ai","none","commands",List.of("portfolio.experience_search","portfolio.build","portfolio.preview")).equals(m))throw new IllegalArgumentException();
            var c=read(catalog);if(!Long.valueOf(1).equals(c.get("schemaVersion")) || !(c.get("commands") instanceof List<?> rows))throw new IllegalArgumentException();
            var seen=new java.util.HashSet<String>();
            for(Object row:rows) {
                var entry=Json.asMap(row);String name=String.valueOf(entry.get("name"));
                if(!List.of("portfolio.experience_search","portfolio.build","portfolio.preview").contains(name))continue;
                boolean build=name.equals("portfolio.build"),search=name.equals("portfolio.experience_search");
                if(!seen.add(name) || !Map.of("service","studio","authentication","studio-scoped-token","method",build||search?"POST":"GET","path",build?"/api/v1/drafts":search?"/api/v1/experiences/search":"/api/v1/documents/{documentId}/preview").equals(entry.get("transport"))
                        || !List.of(build?"draft:write":search?"experience:read":"draft:read").equals(entry.get("scopes"))
                        || !(build?"required":"none").equals(entry.get("confirmation")) || !(build?"write":"read").equals(entry.get("effect")))throw new IllegalArgumentException();
            }
            if(!seen.equals(Set.of("portfolio.experience_search","portfolio.build","portfolio.preview")))throw new IllegalArgumentException();
        }catch(Exception e){throw new IllegalArgumentException("Studio manifest/catalog unavailable or incompatible");}
    }
}

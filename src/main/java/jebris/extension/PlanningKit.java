package jebris.extension;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import jebris.util.Json;

/** Bounded projection of the digest-bound D26 proposal. No network, model or resource creation. */
public final class PlanningKit {
    private PlanningKit() { }
    public static Map<String,Object> project(Object input) {
        Map<String,Object> kit=object(input,Set.of("schemaVersion","policy","projectName","features","components","curriculum","ruleReview","warnings","searchStatus"));
        require(Long.valueOf(1).equals(kit.get("schemaVersion")) && "D26".equals(kit.get("policy")));
        text(kit.get("projectName"),200); review(kit.get("ruleReview")); texts(kit.get("warnings"),50,500);
        require(Set.of("disabled","ready","partial","waiting","unavailable").contains(kit.get("searchStatus")));
        Set<String> features=new HashSet<>(),components=new HashSet<>(),stages=new HashSet<>(),checks=new HashSet<>();
        for(Object inputFeature:list(kit.get("features"),1,5)) {
            Map<String,Object> feature=object(inputFeature,Set.of("id","title","capability"));
            String id=id(feature.get("id"));require(features.add(id));text(feature.get("title"),500);
            require(Set.of("ui","forms","authentication","calendar","charts","storage","testing").contains(feature.get("capability")));
        }
        for(Object inputComponent:list(kit.get("components"),0,5)) {
            Map<String,Object> component=object(inputComponent,Set.of("featureId","repository","license","reason","attribution","sourceUrl","checkedAt","stars","lastPushedAt","ruleReview"));
            String featureId=id(component.get("featureId"));require(features.contains(featureId)&&components.add(featureId));
            String repository=text(component.get("repository"),141);
            require(repository.matches("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_.-]{1,100}"));
            String source=text(component.get("sourceUrl"),200);require(source.equals("https://github.com/"+repository));
            require(java.net.URI.create(source).normalize().toString().equals(source));
            require(Set.of("MIT","Apache-2.0","BSD-2-Clause","BSD-3-Clause","BSD-4-Clause").contains(component.get("license")));
            text(component.get("reason"),500);text(component.get("attribution"),1000);
            instant(component.get("checkedAt"));instant(component.get("lastPushedAt"));review(component.get("ruleReview"));
            require(component.get("stars") instanceof Long stars && stars>=0);
        }
        for(Object inputStage:list(kit.get("curriculum"),1,8)) {
            Map<String,Object> stage=object(inputStage,Set.of("id","title","checklist"));
            require(stages.add(id(stage.get("id"))));text(stage.get("title"),500);
            for(Object inputCheck:list(stage.get("checklist"),1,12)) {
                Map<String,Object> check=object(inputCheck,Set.of("id","text"));
                require(checks.add(id(check.get("id"))));text(check.get("text"),500);
            }
        }
        return Json.asMap(Json.parse(Json.stringify(kit)));
    }
    private static void review(Object input) {
        Map<String,Object> value=object(input,Set.of("status","notices","evidenceRefs"));
        require(Set.of("allowed","blocked","needs_review").contains(value.get("status")));
        texts(value.get("notices"),30,500);texts(value.get("evidenceRefs"),30,160);
    }
    private static Map<String,Object> object(Object input,Set<String> fields) {
        Map<String,Object> value=Json.asMap(input);require(value!=null&&value.keySet().equals(fields));return value;
    }
    private static List<?> list(Object input,int minimum,int maximum) {
        require(input instanceof List<?>);List<?> values=(List<?>) input;require(values.size()>=minimum&&values.size()<=maximum);return values;
    }
    private static String id(Object value) {String result=text(value,80);require(result.matches("[A-Za-z0-9_-]{1,80}"));return result;}
    private static void texts(Object input,int maximum,int length) {for(Object value:list(input,0,maximum))text(value,length);}
    private static void instant(Object input) {try {Instant.parse(text(input,50));} catch(RuntimeException error) {throw new IllegalArgumentException("Invalid planning timestamp");}}
    private static String text(Object value,int maximum) {
        require(value instanceof String);String result=(String)value;require(!result.isBlank()&&result.length()<=maximum);return result;
    }
    private static void require(boolean result) {if(!result)throw new IllegalArgumentException("Invalid D26 planning kit");}
}

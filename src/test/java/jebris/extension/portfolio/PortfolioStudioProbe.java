package jebris.extension.portfolio;
import java.util.Map;
import java.util.concurrent.TimeUnit;
/** Only invoked by the Studio synthetic roundtrip harness. Never reads real credentials. */
public final class PortfolioStudioProbe {
    public static void main(String[] args)throws Exception {
        if(args.length!=2 || !args[0].matches("[0-9]{1,5}"))throw new IllegalArgumentException();
        var client=new PortfolioClient("http://127.0.0.1:"+args[0],1,
            ()->"synthetic_studio_token_0000000000000000",PortfolioClient.production());
        if(!client.call(1,"portfolio.experience_search",Map.of("query","synthetic")).get(4,TimeUnit.SECONDS).contains("1건"))throw new AssertionError("search");
        if(!client.call(1,"portfolio.preview",Map.of("documentId",args[1])).get(4,TimeUnit.SECONDS).contains("비공개"))throw new AssertionError("preview");
        var input=Map.<String,Object>of("postingId","posting-synthetic","postingVersion","1","templateId","template-synthetic","templateVersion","1","idempotencyKey","probe_synthetic_key");
        for(int i=0;i<2;i++)if(!client.call(1,"portfolio.build",input).get(4,TimeUnit.SECONDS).contains("저장"))throw new AssertionError("draft");
        boolean refused=false;try{client.call(2,"portfolio.preview",Map.of("documentId",args[1]));}catch(IllegalArgumentException e){refused=true;}
        if(!refused)throw new AssertionError("member binding");
        System.out.println("PS-I5 synthetic Studio search/preview/idempotent-draft/member-denial passed");
    }
}

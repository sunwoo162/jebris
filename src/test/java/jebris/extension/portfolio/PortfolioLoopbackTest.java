package jebris.extension.portfolio;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Real HTTP with synthetic data; no configured token, school server, Oracle or AI. */
public final class PortfolioLoopbackTest {
    public static void main(String[] args)throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicInteger requests=new AtomicInteger(),redirects=new AtomicInteger();
        server.createContext("/api/v1/documents/redirect/preview",exchange->{requests.incrementAndGet();exchange.getResponseHeaders().set("Location","/should-not-follow");exchange.sendResponseHeaders(302,-1);exchange.close();});
        server.createContext("/should-not-follow",exchange->{redirects.incrementAndGet();exchange.sendResponseHeaders(500,-1);exchange.close();});
        server.createContext("/api/v1/documents/large/preview",exchange->{byte[] bytes="x".repeat(65537).getBytes();exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();});
        server.createContext("/api/v1/experiences/search",exchange->{requests.incrementAndGet();byte[] bytes="{\"schemaVersion\":1,\"status\":\"review\",\"data\":{\"items\":[]}}".getBytes();exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();});
        server.start();
        try {
            var client=new PortfolioClient("http://127.0.0.1:"+server.getAddress().getPort(),1,()->"synthetic_studio_token_0000000000000000",PortfolioClient.production());
            if(!client.call(1,"portfolio.experience_search",Map.of("query","test")).get(4,TimeUnit.SECONDS).contains("0건"))throw new AssertionError();
            for(String id:new String[]{"redirect","large"}) {
                boolean refused=false;try{client.call(1,"portfolio.preview",Map.of("documentId",id)).get(4,TimeUnit.SECONDS);}catch(Exception expected){refused=true;}
                if(!refused)throw new AssertionError();
            }
            if(requests.get()!=2||redirects.get()!=0)throw new AssertionError();
            System.out.println("PortfolioLoopbackTest actual HTTP search / redirect-denial / body-limit passed");
        } finally {server.stop(0);}
    }
}

package ru.hybridauth;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.time.Duration;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
class PremiumDeadlineTest {
  @Test void responseBodyStallHasHardDeadline() throws Exception {
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    CountDownLatch release=new CountDownLatch(1);
    server.createContext("/",exchange->{try{exchange.sendResponseHeaders(200,100);exchange.getResponseBody().write('{');exchange.getResponseBody().flush();release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{exchange.close();}});
    server.start();
    try(var lookup=new PremiumLookup(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/"),Duration.ofMillis(200))){
      assertTimeoutPreemptively(Duration.ofSeconds(2),()->assertThrows(java.io.IOException.class,()->lookup.lookup("Steve")));
    }finally{release.countDown();server.stop(0);}
  }
}

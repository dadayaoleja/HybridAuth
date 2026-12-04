package ru.hybridauth;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent.LoginStatus;
import net.dv8tion.jda.api.JDA;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class AuditHardeningTest {
  @TempDir Path dir;
  static final class CodeSequence extends SecureRandom {
    private int index;public int nextInt(int bound){return new int[]{123456,654321,123456}[index++%3];}
  }
  @Test void reusedSixDigitsCannotReuseAnEarlierGenerationOrUser(){
    var t=new TelegramTickets<Object>(10,()->0L,100,100,new CodeSequence());var owner=new Object();String code=t.link(owner,10000);var old=t.offer(code,42);
    t.link(owner,10000);assertEquals(code,t.link(owner,10000));var current=t.offer(code,99);assertNotEquals(old.generation(),current.generation());
    assertEquals(0,t.finishLink(code,owner,old.generation(),42));assertEquals(0,t.finishLink(code,owner,current.generation(),42));assertEquals(99,t.finishLink(code,owner,current.generation(),99));
  }
  @Test void telegramOldOfferCannotAttachToReusedDigits() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var tickets=new TelegramTickets<HybridAuth.ConnectionSession>(20,()->0L,100,100,new CodeSequence());TelegramFlowTest.set(f.plugin,"telegramTickets",tickets);
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.command("link");String code=f.session.linkToken;var old=tickets.offer(code,42);
      f.command("link");f.command("link");assertEquals(code,f.session.linkToken);var current=tickets.offer(code,99);
      assertNull(f.plugin.acceptTelegramOffer(f.session,code,old));assertNotNull(f.plugin.acceptTelegramOffer(f.session,code,current));assertEquals(99,f.session.telegramSetup.user());
    }
  }
  @Test void stalledFullBodyHasDeadlineAndSizeIsBounded() throws Exception {
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var release=new CountDownLatch(1);var headers=new CountDownLatch(1);
    server.createContext("/stall",exchange->{try{exchange.sendResponseHeaders(200,100);exchange.getResponseBody().write('{');exchange.getResponseBody().flush();headers.countDown();release.await(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{exchange.close();}});
    server.createContext("/large",exchange->{try{exchange.sendResponseHeaders(200,100);exchange.getResponseBody().write(new byte[100]);}finally{exchange.close();}});server.start();
    try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()){
      var stall=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/stall")).timeout(Duration.ofMillis(500)).build();
      assertTimeoutPreemptively(Duration.ofSeconds(2),()->assertThrows(java.io.IOException.class,()->BoundedHttp.send(client,stall,200)));assertEquals(0,headers.getCount());release.countDown();
      var large=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/large")).timeout(Duration.ofSeconds(1)).build();assertThrows(java.io.IOException.class,()->BoundedHttp.send(client,large,16));
    }finally{release.countDown();server.stop(0);}
  }
  @Test void discordCapacityIncludesRepliesAndReleasesOnlyOnce(){
    try(var bot=new DiscordBot(GateTest.stub(JDA.class,Map.of()),2,e->{})){
      var complete=new ArrayList<Runnable>();assertTrue(bot.limited(complete::add));assertTrue(bot.limited(complete::add));assertFalse(bot.limited(complete::add));
      complete.getFirst().run();complete.getFirst().run();assertTrue(bot.limited(complete::add));assertFalse(bot.limited(complete::add));
      complete.get(1).run();assertFalse(bot.limited(done->{throw new IllegalStateException();}));assertTrue(bot.limited(complete::add));
    }
  }
  @Test void disconnectWhileProviderAvailabilityIsCheckedCannotPublishOrSend() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var sends=new AtomicInteger();
      SocialClient client=new SocialClient(){public boolean available(){entered.countDown();try{return release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){return false;}}public String linkUrl(){return "https://example.com";}public String linkCommand(String c){return c;}public void send(long u,String text,String t,String yes,String no,Runnable failure){sends.incrementAndGet();}public void close(){}};
      var a=new AlternativeAuth(f.plugin,f.store);a.client("discord",client);TelegramFlowTest.set(f.plugin,"alternatives",a);f.store.bindAlternative(f.session.account,"discord",42);a.begin(f.session,null);
      var executor=Executors.newSingleThreadExecutor();try{var spawn=executor.submit(f::spawn);assertTrue(entered.await(2,TimeUnit.SECONDS));f.plugin.disconnected(new DisconnectEvent(f.player,LoginStatus.SUCCESSFUL_LOGIN));release.countDown();spawn.get(3,TimeUnit.SECONDS);
        var field=AlternativeAuth.class.getDeclaredField("pending");field.setAccessible(true);assertTrue(((Map<?,?>)field.get(a)).isEmpty());assertEquals(0,sends.get());
      }finally{release.countDown();executor.shutdownNow();}
    }
  }
  @Test void harmlessTrailingWhitespaceInBooleansAndNumbersIsAccepted() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"telegram.enabled=false  \ntelegram.confirm-timeout-seconds=60  \n");assertFalse(new Config(dir).telegramEnabled);
  }
}

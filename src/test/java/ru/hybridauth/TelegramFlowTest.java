package ru.hybridauth;

import com.google.gson.*;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.scheduler.*;
import net.elytrium.limboapi.api.*;
import net.elytrium.limboapi.api.player.LimboPlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.*;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class TelegramFlowTest {
  @TempDir Path dir;

  static RegisteredServer readyLobby() {
    var ping = new ServerPing(new ServerPing.Version(777, "26.3"), null,
        net.kyori.adventure.text.Component.text("Лобби"), null);
    return GateTest.stub(RegisteredServer.class, Map.of("ping", CompletableFuture.completedFuture(ping)));
  }
  @SuppressWarnings("unchecked") @Test void oldBotOfferCannotObtainNewEnrollmentNonce() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.command("link");String old=f.session.linkToken;
      var field=HybridAuth.class.getDeclaredField("telegramTickets");field.setAccessible(true);var tickets=(TelegramTickets<HybridAuth.ConnectionSession>)field.get(f.plugin);
      var offered=new CountDownLatch(1);var replaced=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();
      try{
        var notification=executor.submit(()->{assertSame(f.session,tickets.offerLink(old,42));offered.countDown();assertTrue(replaced.await(2,TimeUnit.SECONDS));return f.plugin.setupForCode(f.session,old);});
        assertTrue(offered.await(2,TimeUnit.SECONDS));f.command("link");assertNotEquals(old,f.session.linkToken);assertSame(f.session,tickets.offerLink(f.session.linkToken,99));replaced.countDown();
        assertNull(notification.get(3,TimeUnit.SECONDS));assertNotNull(f.plugin.setupForCode(f.session,f.session.linkToken));
      }finally{replaced.countDown();executor.shutdownNow();}
    }
  }
  @Test void telegramAcceptsPhoneDigitsAndRejectsAStaleGameConfirmationButton() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.command("link");String old=f.session.linkConfirmNonce;
      f.command("link");String nonce=f.session.linkConfirmNonce,code=f.session.linkToken;assertTrue(code.matches("[0-9]{6}"));assertNotEquals(old,nonce);
      var update=start(code,42,"private");update.getAsJsonObject("message").addProperty("text",code);f.update(update);
      f.command("confirm",old);assertNull(f.store.telegram("Steve"));f.command("confirm",nonce);assertNotNull(f.store.telegram("Steve"));
    }
  }
  @Test void linkedAccountsEnterLimboWithoutPasswordOrMojangAndNeedTelegramYes() throws Exception {
    for(boolean premium:List.of(false,true))try(var f=new Fixture(dir.resolve("only"+premium),premium)){
      assertFalse(f.plugin.telegramOnlyRoute("Steve"));assertFalse(f.plugin.beginTelegramOnly(f.session));f.bind();
      assertTrue(f.plugin.telegramOnlyRoute("Steve"));assertTrue(f.plugin.beginTelegramOnly(f.session));
      assertFalse(f.session.primaryVerified);assertTrue(f.session.telegramOnly);assertTrue(f.session.awaitingFactor);assertEquals(1,f.spawns.get());
      var gate=new ServerPreConnectEvent(f.player,f.server);f.plugin.gate(gate);assertFalse(gate.getResult().isAllowed());
      f.spawn();f.update(callback(f.session.approvalToken,42,true));assertTrue(f.plugin.authenticated(f.player));assertEquals(1,f.transfers.get());assertEquals("telegram",f.session.loginMethod);assertNull(f.session.rememberAfterConnect);
      var profile=new com.velocitypowered.api.event.player.GameProfileRequestEvent(f.player,new com.velocitypowered.api.util.GameProfile(AccountStore.offlineUuid("Steve"),"Steve",List.of()),false);
      f.plugin.profile(profile);assertEquals(f.session.account.backendUuid(),profile.getGameProfile().getId());
    }
  }
  @Test void passwordlessDenialAndRevokedLinkNeverGrantAccess() throws Exception {
    try(var f=new Fixture(dir.resolve("no"),false)){f.bind();f.plugin.beginTelegramOnly(f.session);f.spawn();f.update(callback(f.session.approvalToken,42,false));assertFalse(f.plugin.authenticated(f.player));assertEquals(0,f.transfers.get());}
    try(var f=new Fixture(dir.resolve("stale"),true)){f.bind();f.plugin.beginTelegramOnly(f.session);f.spawn();String token=f.session.approvalToken;f.store.resetTelegram("Steve");f.bind();f.update(callback(token,42,true));assertFalse(f.plugin.authenticated(f.player));assertEquals(0,f.transfers.get());}
  }
  @Test void passwordlessCanBeDisabledToKeepBothFactors() throws Exception {
    java.nio.file.Files.writeString(dir.resolve("config.properties"),"telegram.passwordless=false\n");
    try(var f=new Fixture(dir,false)){f.bind();assertFalse(f.plugin.telegramOnlyRoute("Steve"));assertFalse(f.plugin.beginTelegramOnly(f.session));assertFalse(f.session.awaitingFactor);}
  }
  @Test void passwordlessStillDeniesWhenBotIsUnavailable() throws Exception {
    try(var f=new Fixture(dir,true)){f.bind();f.bot.close();assertTrue(f.plugin.beginTelegramOnly(f.session));assertEquals(1,f.spawns.get());f.spawn();assertFalse(f.plugin.authenticated(f.player));assertFalse(f.session.state.active());assertEquals(0,f.transfers.get());}
  }
  @Test void passwordAndPremiumStayInLimboUntilMatchingTelegramApproves() throws Exception {
    for(boolean premium:List.of(false,true))try(var f=new Fixture(dir.resolve("case"+premium),premium)){
      f.bind();f.primary(premium?"premium":"password");assertFalse(f.plugin.authenticated(f.player));assertEquals(1,f.spawns.get());assertEquals(0,f.passed.get());
      var gate=new ServerPreConnectEvent(f.player,f.server);f.plugin.gate(gate);assertFalse(gate.getResult().isAllowed());
      f.spawn();String token=f.session.approvalToken;assertNotNull(token);
      f.update(callback(token,99,true));assertFalse(f.plugin.authenticated(f.player));assertEquals(token,f.session.approvalToken);
      f.update(callback(token,42,true));assertTrue(f.plugin.authenticated(f.player));assertTrue(f.session.twoFactorVerified);assertEquals(1,f.transfers.get());
      f.update(callback(token,42,true));assertEquals(1,f.transfers.get());
      assertNull(f.session.rememberAfterConnect);
    }
  }
  @Test void denialAndChangedPasswordNeverTransferToBackend() throws Exception {
    try(var f=new Fixture(dir.resolve("deny"),false)){f.bind();f.primary("password");f.spawn();f.update(callback(f.session.approvalToken,42,false));assertFalse(f.plugin.authenticated(f.player));assertFalse(f.session.state.active());assertEquals(0,f.transfers.get());}
    try(var f=new Fixture(dir.resolve("reset"),false)){f.bind();f.primary("password");f.spawn();String token=f.session.approvalToken;f.store.resetPassword("Steve","replacement",()->{});f.update(callback(token,42,true));assertFalse(f.plugin.authenticated(f.player));assertEquals(0,f.transfers.get());}
  }
  @Test void disabledTelegramAndRememberedIpNeverBypassLinkedFactor() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.cache.remember(f.session.account,"127.0.0.1");f.bind();assertFalse((boolean)invoke(f.plugin,"restoreRememberedSession",new Class<?>[]{HybridAuth.ConnectionSession.class},f.session));
      assertFalse(f.cache.matches(f.session.account,"127.0.0.1"));f.bot.close();f.primary("password");f.spawn();assertFalse(f.plugin.authenticated(f.player));assertFalse(f.session.state.active());assertEquals(0,f.transfers.get());
    }
  }
  @Test void linkRequiresBotAndGameConfirmationAndFreshPrimaryProof() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.session.rememberedLogin=true;
      f.command("link");assertNull(f.session.linkToken);f.session.rememberedLogin=false;
      f.command("link");String token=f.session.linkToken;assertNotNull(token);assertNull(f.store.telegram("Steve"));
      f.command("confirm");assertNull(f.store.telegram("Steve"));
      f.update(start(token,42,"group"));f.command("confirm");assertNull(f.store.telegram("Steve"));
      f.update(start(token,42,"private"));assertNull(f.store.telegram("Steve"));f.command("confirm");assertNull(f.store.telegram("Steve"));f.command("confirm",f.session.linkConfirmNonce);assertEquals(42,f.store.telegram("Steve").chat());
    }
  }
  @Test void disablingRequiresTelegramApprovalAndConsoleResetClosesSession() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.bind();f.session.state.authenticate();f.command("disable");String token=f.session.approvalToken;assertNotNull(token);assertNotNull(f.store.telegram("Steve"));
      f.update(callback(token,42,false));assertNotNull(f.store.telegram("Steve"));assertTrue(f.plugin.authenticated(f.player));
      f.command("disable");f.update(callback(f.session.approvalToken,42,true));assertNull(f.store.telegram("Steve"));
      f.bind();var console=GateTest.stub(ConsoleCommandSource.class,Map.of());invoke(f.plugin,"twoFactor",new Class<?>[]{SimpleCommand.Invocation.class},GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",console,"arguments",new String[]{"reset","Steve"})));f.drain();assertNull(f.store.telegram("Steve"));assertFalse(f.plugin.authenticated(f.player));
    }
  }
  @Test void approvalWinnerExcludesConcurrentTimeoutOrSendFailure() throws Exception {
    try(var f=new Fixture(dir,false)){
      f.bind();f.primary("password");f.spawn();String token=f.session.approvalToken;
      var claimed=new CountDownLatch(1);var attemptedFailure=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
      try{
        var yes=pool.submit(()->{
          var approval=f.plugin.claimTelegramApproval(f.session,token);assertNotNull(approval);claimed.countDown();assertTrue(attemptedFailure.await(2,TimeUnit.SECONDS));
          assertTrue(f.store.commitAuthentication(approval.account(),approval.link(),()->f.session.state.authenticate()));return null;
        });
        var timeout=pool.submit(()->{assertTrue(claimed.await(2,TimeUnit.SECONDS));try{if(f.plugin.claimTelegramApproval(f.session,token)!=null)f.plugin.disconnect(f.session,"telegram-expired");}finally{attemptedFailure.countDown();}return null;});
        yes.get(3,TimeUnit.SECONDS);timeout.get(3,TimeUnit.SECONDS);assertTrue(f.plugin.authenticated(f.player));
      }finally{pool.shutdownNow();}
    }
  }
  static JsonObject callback(String token,long chat,boolean yes){return JsonParser.parseString("{\"callback_query\":{\"id\":\"query\",\"from\":{\"id\":"+chat+",\"is_bot\":false},\"message\":{\"message_id\":1,\"chat\":{\"id\":"+chat+",\"type\":\"private\"}},\"data\":\""+(yes?"y:":"n:")+token+"\"}}").getAsJsonObject();}
  static JsonObject start(String token,long chat,String type){return JsonParser.parseString("{\"message\":{\"from\":{\"id\":"+chat+",\"is_bot\":false},\"chat\":{\"id\":"+chat+",\"type\":\""+type+"\"},\"text\":\"/start "+token+"\"}}").getAsJsonObject();}
  static void set(Object o,String name,Object value) throws Exception {Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}
  static Object invoke(Object o,String name,Class<?>[] types,Object... values) throws Exception {Method m=o.getClass().getDeclaredMethod(name,types);m.setAccessible(true);try{return m.invoke(o,values);}catch(InvocationTargetException e){throw new AssertionError(e.getCause());}}
  static final class Fixture implements AutoCloseable {
    final Map<String,Object> playerMethods=new HashMap<>();
    final AccountStore store;final HybridAuth plugin;final Player player;final HybridAuth.ConnectionSession session;final TelegramBot bot;
    final SavedSessions cache=new SavedSessions(60_000,10,()->0L);final AtomicInteger spawns=new AtomicInteger(),passed=new AtomicInteger(),transfers=new AtomicInteger(),chatMessages=new AtomicInteger();
    final ThreadPoolExecutor workers=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(32));
    final RegisteredServer server=readyLobby();
    @SuppressWarnings("unchecked") Fixture(Path dir,boolean premium) throws Exception {
      java.nio.file.Files.createDirectories(dir);var config=new Config(dir);store=new AccountStore(dir.resolve("auth.db"));
      if(premium)store.savePremium("Steve",UUID.randomUUID());else store.registerOffline("Steve","hash");
      playerMethods.putAll(Map.of("isActive",true,"getUsername","Steve","getRemoteAddress",new InetSocketAddress("127.0.0.1",1234),"sendMessage",(Runnable)chatMessages::incrementAndGet,"sendActionBar",(Runnable)chatMessages::incrementAndGet,"showTitle",(Runnable)chatMessages::incrementAndGet));player=GateTest.stub(Player.class,playerMethods);
      ScheduledTask task=GateTest.stub(ScheduledTask.class,Map.of());
      var builder=(Scheduler.TaskBuilder)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Scheduler.TaskBuilder.class},(o,m,a)->m.getName().equals("schedule")?task:o);
      var scheduler=GateTest.stub(Scheduler.class,Map.of("buildTask",builder));
      var proxy=GateTest.stub(ProxyServer.class,Map.of("getServer",Optional.of(server),"getScheduler",scheduler));plugin=new HybridAuth(proxy,GateTest.stub(org.slf4j.Logger.class,Map.of()),dir);
      var polled=new CountDownLatch(1);var hold=new CountDownLatch(1);
      TelegramBot.Api api=(method,body)->{if(method.equals("getMe"))return JsonParser.parseString("{\"username\":\"FakeBot\"}");if(method.equals("getWebhookInfo"))return JsonParser.parseString("{\"url\":\"\"}");if(method.equals("getUpdates")){polled.countDown();hold.await();return new JsonArray();}return new JsonObject();};
      bot=new TelegramBot(api,128,u->{},s->{});bot.start();assertTrue(polled.await(2,TimeUnit.SECONDS));
      set(plugin,"config",config);set(plugin,"store",store);set(plugin,"workers",workers);set(plugin,"ready",true);set(plugin,"savedSessions",cache);set(plugin,"bot",bot);
      set(plugin,"telegramTickets",new TelegramTickets<HybridAuth.ConnectionSession>(20,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime())));set(plugin,"telegramLimits",new AttemptLimiter(100,60000,100,System::currentTimeMillis));
      set(plugin,"accountLimits",new AttemptLimiter(100,60000,100,System::currentTimeMillis));set(plugin,"ipLimits",new AttemptLimiter(100,60000,100,System::currentTimeMillis));
      set(plugin,"factory",Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{LimboFactory.class},(o,m,a)->{if(m.getName().equals("passLoginLimbo"))passed.incrementAndGet();return null;}));
      set(plugin,"lobby",Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Limbo.class},(o,m,a)->{if(m.getName().equals("spawnPlayer"))spawns.incrementAndGet();return null;}));
      session=new HybridAuth.ConnectionSession(player,new AuthSession(60_000,System::currentTimeMillis));session.account=store.find("Steve");Field f=HybridAuth.class.getDeclaredField("sessions");f.setAccessible(true);((ConcurrentMap<Player,HybridAuth.ConnectionSession>)f.get(plugin)).put(player,session);
      f=HybridAuth.class.getDeclaredField("activeNames");f.setAccessible(true);((ConcurrentMap<String,Player>)f.get(plugin)).put("steve",player);
    }
    void bind() throws Exception {assertTrue(store.bindTelegram(store.find("Steve"),42));}
    void primary(String method) throws Exception {invoke(plugin,"primaryComplete",new Class<?>[]{HybridAuth.ConnectionSession.class,String.class},session,method);}
    void spawn(){session.limbo=(LimboPlayer)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{LimboPlayer.class},(o,m,a)->{if(m.getName().equals("disconnect"))transfers.incrementAndGet();return null;});plugin.telegramSpawned(session);}
    void command(String... args) throws Exception {invoke(plugin,"twoFactor",new Class<?>[]{SimpleCommand.Invocation.class},GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",player,"arguments",args)));drain();}
    void update(JsonObject update) throws Exception {plugin.telegramUpdate(update);drain();}
    void drain() throws Exception {workers.submit(()->{}).get(3,TimeUnit.SECONDS);}
    public void close() throws Exception {bot.close();workers.shutdownNow();workers.awaitTermination(2,TimeUnit.SECONDS);store.close();}
  }
}

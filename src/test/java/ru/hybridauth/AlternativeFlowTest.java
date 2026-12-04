package ru.hybridauth;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AlternativeFlowTest {
  @TempDir Path dir;
  static final class FakeClient implements SocialClient {
    boolean available=true,fail;String command,ticket;final String provider;final List<String> messages=new ArrayList<>();
    FakeClient(String provider){this.provider=provider;}
    public boolean available(){return available;}public String linkUrl(){return "https://example.com/"+provider;}
    public String linkCommand(String code){return command=code;}
    public void send(long user,String text,String token,String yes,String no,Runnable failure){if(fail||!available){failure.run();return;}messages.add(text);if(token!=null)ticket=token;}
    public void close(){available=false;}
  }
  private AlternativeAuth attach(TelegramFlowTest.Fixture f,FakeClient d,FakeClient v) throws Exception {var a=new AlternativeAuth(f.plugin,f.store);a.client("discord",d);a.client("vk",v);TelegramFlowTest.set(f.plugin,"alternatives",a);return a;}
  private void update(AlternativeAuth a,TelegramFlowTest.Fixture f,String p,long user,String action) throws Exception {a.update(p,new SocialClient.Event(user,null,action,t->{}));f.drain();}
  private void command(AlternativeAuth a,TelegramFlowTest.Fixture f,String p,String...args) throws Exception {a.command(GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",f.player,"arguments",args)),p);f.drain();}
  @Test void bothProvidersKeepPremiumAndOfflineAccountsInLimboUntilCorrectOwnerApproves() throws Exception {
    for(String p:List.of("discord","vk"))for(boolean premium:List.of(false,true))try(var f=new TelegramFlowTest.Fixture(dir.resolve(p+premium),premium)){
      var d=new FakeClient("discord");var v=new FakeClient("vk");var a=attach(f,d,v);var client=p.equals("discord")?d:v;
      assertTrue(f.store.bindAlternative(f.session.account,p,42));assertTrue(a.route("Steve"));assertTrue(a.begin(f.session,null));assertFalse(f.plugin.authenticated(f.player));assertEquals(1,f.spawns.get());
      var gate=new ServerPreConnectEvent(f.player,f.server);f.plugin.gate(gate);assertFalse(gate.getResult().isAllowed());
      f.spawn();String token=client.ticket;assertNotNull(token);
      update(a,f,p,99,"y:"+token);assertFalse(f.plugin.authenticated(f.player));
      update(a,f,p.equals("vk")?"discord":"vk",42,"y:"+token);assertFalse(f.plugin.authenticated(f.player));
      update(a,f,p,42,"y:"+token);assertTrue(f.plugin.authenticated(f.player));assertEquals(1,f.transfers.get());assertEquals(p,f.session.loginMethod);
      var profile=new com.velocitypowered.api.event.player.GameProfileRequestEvent(f.player,new com.velocitypowered.api.util.GameProfile(AccountStore.offlineUuid("Steve"),"Steve",List.of()),false);f.plugin.profile(profile);assertEquals(f.session.account.backendUuid(),profile.getGameProfile().getId());
      update(a,f,p,42,"y:"+token);assertEquals(1,f.transfers.get());assertNull(f.session.rememberAfterConnect);
    }
  }
  @Test void denialAndPasswordResetRejectBothProviders() throws Exception {
    for(String p:List.of("discord","vk"))for(boolean reset:List.of(false,true))try(var f=new TelegramFlowTest.Fixture(dir.resolve(p+reset),false)){
      var d=new FakeClient("discord");var v=new FakeClient("vk");var a=attach(f,d,v);var c=p.equals("discord")?d:v;
      f.store.bindAlternative(f.session.account,p,42);a.begin(f.session,null);f.spawn();String token=c.ticket;
      if(reset)f.store.resetPassword("Steve","changed",()->{});update(a,f,p,42,(reset?"y:":"n:")+token);
      assertFalse(f.plugin.authenticated(f.player));assertEquals(0,f.transfers.get());
    }
  }
  @Test void unavailableOrSendFailureNeverFallsBackToPasswordOrIp() throws Exception {
    for(boolean fail:List.of(false,true))try(var f=new TelegramFlowTest.Fixture(dir.resolve("failure"+fail),false)){
      var d=new FakeClient("discord");d.fail=fail;d.available=fail;var a=attach(f,d,new FakeClient("vk"));
      f.store.bindAlternative(f.session.account,"discord",42);f.cache.remember(f.session.account,"127.0.0.1");
      assertFalse((boolean)TelegramFlowTest.invoke(f.plugin,"restoreRememberedSession",new Class<?>[]{HybridAuth.ConnectionSession.class},f.session));
      assertTrue(a.begin(f.session,null));f.spawn();assertFalse(f.plugin.authenticated(f.player));assertFalse(f.session.state.active());assertEquals(0,f.transfers.get());
    }
  }
  @Test void enrollmentRequiresFreshProofAndBothBotAndGameConfirmation() throws Exception {
    for(String p:List.of("discord","vk"))try(var f=new TelegramFlowTest.Fixture(dir.resolve(p),false)){
      var d=new FakeClient("discord");var v=new FakeClient("vk");var a=attach(f,d,v);var c=p.equals("discord")?d:v;
      f.session.state.authenticate();command(a,f,p,"link");assertNull(enrollmentCode(a,f.session));
      f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();command(a,f,p,"link");String code=enrollmentCode(a,f.session);assertNotNull(code);
      command(a,f,p,"confirm");assertNull(f.store.alternative("Steve"));
      a.update(p,new SocialClient.Event(42,code,null,t->{}));f.drain();assertNull(f.store.alternative("Steve"));
      command(a,f,p,"confirm");assertNull(f.store.alternative("Steve"));command(a,f,p,"confirm",confirmNonce(a,f.session));assertEquals(p,f.store.alternative("Steve").provider());assertEquals(42,f.store.alternative("Steve").user());
      assertFalse(f.store.bindTelegram(f.session.account,99));assertFalse(f.store.bindAlternative(f.session.account,p.equals("vk")?"discord":"vk",42));
    }
  }
  @Test void disablingNeedsOwnerApprovalAndWrongProviderCannotResetIt() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var d=new FakeClient("discord");var a=attach(f,d,new FakeClient("vk"));f.store.bindAlternative(f.session.account,"discord",42);f.session.state.authenticate();
      command(a,f,"discord","disable");update(a,f,"discord",42,"n:"+d.ticket);assertNotNull(f.store.alternative("Steve"));assertTrue(f.plugin.authenticated(f.player));
      assertFalse(f.store.resetAlternative("Steve","vk"));command(a,f,"discord","disable");update(a,f,"discord",42,"y:"+d.ticket);assertNull(f.store.alternative("Steve"));
    }
  }
  @Test void configurationCanRequirePasswordBeforeExternalApproval() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"discord.passwordless=false\n");
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var d=new FakeClient("discord");var a=attach(f,d,new FakeClient("vk"));f.store.bindAlternative(f.session.account,"discord",42);
      assertFalse(a.route("Steve"));assertFalse(a.begin(f.session,null));f.primary("password");assertTrue(f.session.primaryVerified);assertTrue(f.session.awaitingFactor);f.spawn();update(a,f,"discord",42,"y:"+d.ticket);assertTrue(f.plugin.authenticated(f.player));assertEquals("password_discord",f.session.loginMethod);
    }
  }
  @Test void primaryFactorSnapshotCannotBeReplacedByConcurrentPasswordChange() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var a=attach(f,new FakeClient("discord"),new FakeClient("vk"));f.store.bindAlternative(f.session.account,"discord",42);
      f.store.resetPassword("Steve","new-hash",()->{});assertTrue(a.begin(f.session,"password"));assertFalse(f.session.state.active());assertEquals(0,f.spawns.get());assertEquals("hash",f.session.account.hash());
    }
  }
  @Test void recoveryIsConsoleOnlyAndOnlyTheChosenProviderCanRevokeSession() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var a=attach(f,new FakeClient("discord"),new FakeClient("vk"));f.store.bindAlternative(f.session.account,"discord",42);f.session.state.authenticate();
      command(a,f,"discord","reset","Steve");assertNotNull(f.store.alternative("Steve"));assertTrue(f.plugin.authenticated(f.player));
      var console=GateTest.stub(com.velocitypowered.api.proxy.ConsoleCommandSource.class,Map.of());var invocation=GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",console,"arguments",new String[]{"reset","Steve"}));
      a.command(invocation,"vk");f.drain();assertNotNull(f.store.alternative("Steve"));assertTrue(f.plugin.authenticated(f.player));
      a.command(invocation,"discord");f.drain();assertNull(f.store.alternative("Steve"));assertFalse(f.plugin.authenticated(f.player));
    }
  }
  @Test void phoneDigitsAndCurrentButtonWorkButStaleButtonCannotConfirmNewCode() throws Exception {
    for(String provider:List.of("discord","vk"))try(var f=new TelegramFlowTest.Fixture(dir.resolve(provider),false)){
      var d=new FakeClient("discord");var v=new FakeClient("vk");var a=attach(f,d,v);var c=provider.equals("discord")?d:v;
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();command(a,f,provider,"link");String old=confirmNonce(a,f.session);
      command(a,f,provider,"link");String current=confirmNonce(a,f.session),code=enrollmentCode(a,f.session);assertNotEquals(old,current);assertTrue(code.matches("[0-9]{6}"));
      a.update(provider,new SocialClient.Event(42,code,null,t->{}));f.drain();
      command(a,f,provider,"confirm",old);assertNull(f.store.alternative("Steve"));
      command(a,f,provider,"confirm",current);assertNotNull(f.store.alternative("Steve"));
    }
  }
  private String confirmNonce(AlternativeAuth a,HybridAuth.ConnectionSession s) throws Exception {var field=AlternativeAuth.class.getDeclaredField("links");field.setAccessible(true);Object proof=((Map<?,?>)field.get(a)).get(s);var method=proof.getClass().getDeclaredMethod("confirmNonce");method.setAccessible(true);return (String)method.invoke(proof);}
  static String enrollmentCode(AlternativeAuth a,HybridAuth.ConnectionSession s) throws Exception {var field=AlternativeAuth.class.getDeclaredField("links");field.setAccessible(true);Object proof=((Map<?,?>)field.get(a)).get(s);if(proof==null)return null;var method=proof.getClass().getDeclaredMethod("token");method.setAccessible(true);return (String)method.invoke(proof);}
}

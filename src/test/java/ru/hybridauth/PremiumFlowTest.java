package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import com.velocitypowered.api.command.SimpleCommand;
import static org.junit.jupiter.api.Assertions.*;
class PremiumFlowTest {
 @TempDir Path dir;
 @Test void enrollmentConnectionMustEnterCorrectPasswordBeforePremiumCanActivate() throws Exception {
  try(var f=fixture(dir)){
   var c=coordinator(f);assertTrue(c.request(f.session.account,120,10));f.session.premiumEnrollment=c.enrollment("Steve");f.spawn();
   submit(f,"WrongPassword123");assertNull(f.store.premiumOptIn("Steve"));assertFalse(f.plugin.authenticated(f.player));
   submit(f,"LongPasswordForPremium123");assertEquals(f.player.getUniqueId(),f.store.premiumOptIn("Steve"));assertTrue(f.plugin.authenticated(f.player));assertEquals(1,f.transfers.get());
   var profile=new com.velocitypowered.api.event.player.GameProfileRequestEvent(f.player,new com.velocitypowered.api.util.GameProfile(f.player.getUniqueId(),"Steve",List.of()),true);
   f.plugin.profile(profile);assertEquals(f.session.account.backendUuid(),profile.getGameProfile().getId());
  }
 }
 @Test void incorrectVerifiedUuidAndConcurrentPasswordResetCannotCompleteEnrollment() throws Exception {
  for(boolean reset:List.of(false,true))try(var f=fixture(dir.resolve("case"+reset))){
   var c=coordinator(f);assertTrue(c.request(f.session.account,120,10));f.session.premiumEnrollment=c.enrollment("Steve");f.spawn();
   if(reset)f.store.resetPassword("Steve",Passwords.hash("replacement-password"),true,()->{});else f.playerMethods.put("getUniqueId",UUID.randomUUID());
   submit(f,"LongPasswordForPremium123");assertNull(f.store.premiumOptIn("Steve"));assertFalse(f.plugin.authenticated(f.player));assertEquals(0,f.transfers.get());
  }
 }
 @Test void rememberedIpCannotEnablePremiumButReturningVerifiedPremiumCanDisableIt() throws Exception {
  try(var f=fixture(dir)){
   var c=coordinator(f);TelegramFlowTest.set(f.plugin,"lookupWorkers",f.workers);
   f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.session.rememberedLogin=true;f.session.loginMethod="session";
   premium(f,"enable");assertNull(c.enrollment("Steve"));assertNull(f.store.premiumOptIn("Steve"));
   assertTrue(f.store.enablePremium(f.session.account,f.player.getUniqueId()));f.session.account=f.store.find("Steve");f.session.rememberedLogin=false;f.session.loginMethod="premium";
   premium(f,"disable");assertNull(f.store.premiumOptIn("Steve"));assertTrue(f.plugin.authenticated(f.player));
  }
 }
 @Test void defaultRememberedLoginIsFiveMinutesAndDoesNotSlide() throws Exception {
  var config=new Config(dir);assertTrue(config.sessionsEnabled);assertEquals(300,config.sessionSeconds);
  long[] now={0};var cache=new SavedSessions(300_000,10,()->now[0]);
  var a=new AccountStore.Account("steve","hash",null,AccountStore.offlineUuid("Steve"),"generation");cache.remember(a,"ip");
  now[0]=299_999;assertTrue(cache.matches(a,"ip"));assertFalse(cache.matches(a,"other"));now[0]=300_000;assertFalse(cache.matches(a,"ip"));
 }
 @Test void passwordCanChangeAfterPremiumIsDisabledWithoutChangingBackendIdentity() throws Exception {
  try(var f=fixture(dir)){
   var c=coordinator(f);var before=f.session.account;assertTrue(f.store.enablePremium(before,f.player.getUniqueId()));f.session.account=f.store.find("Steve");f.store.disablePremium("Steve");f.session.state.authenticate();
   TelegramFlowTest.invoke(f.plugin,"changePassword",new Class<?>[]{com.velocitypowered.api.proxy.Player.class,String[].class},f.player,new String[]{"LongPasswordForPremium123","NewPasswordForPremium456","NewPasswordForPremium456"});f.drain();
   assertTrue(Passwords.verify("NewPasswordForPremium456",f.store.find("Steve").hash()));assertEquals(before.backendUuid(),f.store.find("Steve").backendUuid());assertNull(f.store.premiumOptIn("Steve"));
  }
 }
 private static TelegramFlowTest.Fixture fixture(Path path) throws Exception {
  java.nio.file.Files.createDirectories(path);java.nio.file.Files.writeString(path.resolve("config.properties"),"message.wrong=\n");var f=new TelegramFlowTest.Fixture(path,true);f.store.changePassword("Steve",null,Passwords.hash("LongPasswordForPremium123"));f.session.account=f.store.find("Steve");
  f.playerMethods.put("isOnlineMode",true);f.playerMethods.put("getUniqueId",f.session.account.uuid());return f;
 }
 private static LoginCoordinator coordinator(TelegramFlowTest.Fixture f) throws Exception {var c=new LoginCoordinator(f.store,n->f.session.account.uuid());TelegramFlowTest.set(f.plugin,"coordinator",c);return c;}
 private static void submit(TelegramFlowTest.Fixture f,String password) throws Exception {TelegramFlowTest.invoke(f.plugin,"submitCredentials",new Class<?>[]{HybridAuth.ConnectionSession.class,boolean.class,String.class,String.class},f.session,false,password,"");f.drain();}
 private static void premium(TelegramFlowTest.Fixture f,String... args) throws Exception {TelegramFlowTest.invoke(f.plugin,"premium",new Class<?>[]{SimpleCommand.Invocation.class},GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",f.player,"arguments",args)));f.drain();}
}

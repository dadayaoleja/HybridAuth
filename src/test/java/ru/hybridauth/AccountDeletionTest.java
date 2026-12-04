package ru.hybridauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.*;
import com.velocitypowered.api.command.*;
import com.velocitypowered.api.proxy.*;
import static org.junit.jupiter.api.Assertions.*;

class AccountDeletionTest {
 @TempDir Path dir;
 @Test void deletionErasesEveryOwnedTableAndRejectsRecreatedIdentity() throws Exception {
  Path file=dir.resolve("auth.db");
  try(var store=new AccountStore(file)){
   store.configureHistory(true,86400000,100,System.currentTimeMillis());store.registerOffline("Steve","hash");
   var original=store.find("Steve");assertTrue(store.enablePremium(original,UUID.randomUUID()));
   var account=store.find("Steve");assertTrue(store.bindTelegram(account,42));store.audit("Steve","ip","login_password",System.currentTimeMillis());
   boolean[] revoked={false};assertTrue(store.deleteAccount(account,()->revoked[0]=true));assertTrue(revoked[0]);
   assertNull(store.find("Steve"));assertNull(store.telegram("Steve"));assertNull(store.alternative("Steve"));assertNull(store.premiumOptIn("Steve"));assertTrue(store.history("Steve",50).isEmpty());
   try(var c=new org.sqlite.JDBC().connect("jdbc:sqlite:"+file.toAbsolutePath(),new Properties());var q=c.createStatement()){
    for(String table:List.of("accounts","account_generations","premium_opt_ins","premium_links","premium_passwords","telegram_links","alternative_links","login_history")){
     try(var rows=q.executeQuery("SELECT COUNT(*) FROM "+table)){assertEquals(0,rows.getInt(1),table);}
    }
   }
   store.registerOffline("Steve",account.hash());var replacement=store.find("Steve");assertNotEquals(account.generation(),replacement.generation());
   assertFalse(store.deleteAccount(account,()->fail("Old confirmation must not revoke new account")));
   assertFalse(store.commitAuthentication(account,null,()->fail()));assertFalse(store.bindTelegram(account,42));assertFalse(store.enablePremium(account,account.uuid()));
   assertTrue(store.bindAlternative(replacement,"discord",99));assertTrue(store.deleteAccount(replacement,()->{}));assertNull(store.alternative("Steve"));
  }
 }
 @Test void confirmationIsOwnerScopedOneUseAndReplacedOrExpiredTokensFail(){
  var tickets=new ExpiringConfirmations<Object,String>(1);Object a=new Object(),b=new Object();String token=tickets.issue(a,"first",30);
  assertNull(tickets.consume(b,token));assertNull(tickets.issue(b,"second",30));String replacement=tickets.issue(a,"new",30);
  assertNull(tickets.consume(a,token));assertEquals("new",tickets.consume(a,replacement));assertNull(tickets.consume(a,replacement));
  String expired=tickets.issue(a,"old",-1);assertNull(tickets.consume(a,expired));String cancelled=tickets.issue(a,"old",30);tickets.cancel(a);assertNull(tickets.consume(a,cancelled));
 }
 @Test void deleteMenuEscapeHasNoActionAndOnlyExplicitButtonRunsCommand() throws Exception {
  var form=DialogForm.createCommandConfirmation(new Config(dir),"Delete Steve?","/ha-delete confirm token");
  assertEquals("minecraft:multi_action",form.getString("type"));assertTrue(form.getCompound("exit_action").getCompound("action").keySet().isEmpty());
  assertEquals("/ha-delete confirm token",form.getList("actions").getCompound(0).getCompound("action").getString("command"));
 }
 @Test void consoleDeletionRequiresConfirmationDisconnectsAndClearsIpAndStaleApprovals() throws Exception {
  try(var f=new TelegramFlowTest.Fixture(dir,false)){
   TelegramFlowTest.set(f.plugin,"coordinator",new LoginCoordinator(f.store,n->UUID.randomUUID()));
   f.bind();f.plugin.beginTelegramOnly(f.session);f.spawn();String oldApproval=f.session.approvalToken;
   f.cache.remember(f.session.account,"127.0.0.1");var console=GateTest.stub(ConsoleCommandSource.class,Map.of());
   command(f,console,"Steve");assertNotNull(f.store.find("Steve"));String token=confirmation(f.plugin);
   command(f,console,"confirm",token);assertNull(f.store.find("Steve"));assertFalse(f.session.state.active());assertFalse(f.cache.matches(f.session.account,"127.0.0.1"));
   f.update(TelegramFlowTest.callback(oldApproval,42,true));assertEquals(0,f.transfers.get());
   f.store.registerOffline("Steve","new-hash");command(f,console,"confirm",token);assertNotNull(f.store.find("Steve"));
  }
 }
 @Test void onlinePlayerWithoutDeletePermissionCannotCreateConfirmation() throws Exception {
  try(var f=new TelegramFlowTest.Fixture(dir,false)){
   f.session.state.authenticate();command(f,f.player,"Steve");assertNotNull(f.store.find("Steve"));assertNull(confirmation(f.plugin));
  }
 }
 @Test void queuedHistoryCannotReappearAfterDeletion() throws Exception {
  try(var f=new TelegramFlowTest.Fixture(dir,false)){
   f.store.configureHistory(true,86400000,100,System.currentTimeMillis());f.session.state.authenticate();
   var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
   try{
    f.workers.execute(()->{entered.countDown();try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});assertTrue(entered.await(2,TimeUnit.SECONDS));
    TelegramFlowTest.invoke(f.plugin,"auditAsync",new Class<?>[]{HybridAuth.ConnectionSession.class,String.class},f.session,"login_password");
    f.store.deleteAccount(f.session.account,()->f.plugin.closeAccount("Steve","account-deleted"));f.store.registerOffline("Steve","hash");release.countDown();f.drain();assertTrue(f.store.history("Steve",50).isEmpty());
   }finally{release.countDown();}
  }
 }
 private static void command(TelegramFlowTest.Fixture f,CommandSource source,String... args) throws Exception {
  TelegramFlowTest.invoke(f.plugin,"delete",new Class<?>[]{SimpleCommand.Invocation.class},GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",source,"arguments",args)));f.drain();
 }
 private static String confirmation(HybridAuth plugin) throws Exception {
  Field field=HybridAuth.class.getDeclaredField("deletions");field.setAccessible(true);Object tickets=field.get(plugin);field=tickets.getClass().getDeclaredField("entries");field.setAccessible(true);var entries=(Map<?,?>)field.get(tickets);if(entries.isEmpty())return null;
  Object entry=entries.values().iterator().next();Method token=entry.getClass().getDeclaredMethod("token");token.setAccessible(true);return (String)token.invoke(entry);
 }
}

package ru.hybridauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.event.*;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import static org.junit.jupiter.api.Assertions.*;

class WorkerIsolationTest {
  @TempDir Path dir;
  @Test void slowMojangCannotBlockExistingOfflinePrelogin() throws Exception {
    var workers=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(2));
    var lookup=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(2));
    CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
    try(var store=new AccountStore(dir.resolve("db.sqlite"))){
      store.registerOffline("Existing","hash");
      var plugin=new HybridAuth(GateTest.stub(ProxyServer.class,Map.of()),GateTest.stub(org.slf4j.Logger.class,Map.of()),dir);
      set(plugin,"ready",true);set(plugin,"config",new Config(dir));set(plugin,"workers",workers);set(plugin,"lookupWorkers",lookup);
      set(plugin,"store",store);
      set(plugin,"connectionLimits",new AttemptLimiter(100,1000,100,()->0L));
      set(plugin,"coordinator",new LoginCoordinator(store,name->{entered.countDown();release.await();return null;},true));
      var connection=GateTest.stub(InboundConnection.class,Map.of("isActive",true,"getRemoteAddress",new InetSocketAddress("127.0.0.1",12345),"getProtocolVersion",com.velocitypowered.api.network.ProtocolVersion.MINECRAFT_26_3));
      var first=new PreLoginEvent(connection,"Unknown",UUID.randomUUID());var metadataDone=new CompletableFuture<Void>();
      plugin.preLogin(first).execute(continuation(metadataDone));metadataDone.get(2,TimeUnit.SECONDS);assertTrue(first.getResult().isForceOfflineMode());assertEquals(1,entered.getCount());
      var second=new PreLoginEvent(connection,"Existing",AccountStore.offlineUuid("Existing"));var passwordDone=new CompletableFuture<Void>();
      plugin.preLogin(second).execute(continuation(passwordDone));passwordDone.get(1,TimeUnit.SECONDS);
      assertTrue(second.getResult().isForceOfflineMode());assertTrue(metadataDone.isDone());
      release.countDown();metadataDone.get(2,TimeUnit.SECONDS);
    }finally{release.countDown();workers.shutdownNow();lookup.shutdownNow();}
  }
  private void set(Object object,String key,Object value) throws Exception {Field f=object.getClass().getDeclaredField(key);f.setAccessible(true);f.set(object,value);}
  private Continuation continuation(CompletableFuture<Void> future){return new Continuation(){public void resume(){future.complete(null);}public void resumeWithException(Throwable e){future.completeExceptionally(e);}};}
}

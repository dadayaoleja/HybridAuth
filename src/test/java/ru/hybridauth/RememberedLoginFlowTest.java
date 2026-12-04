package ru.hybridauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.*;
import java.net.InetSocketAddress;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.event.player.*;
import net.elytrium.limboapi.api.LimboFactory;
import static org.junit.jupiter.api.Assertions.*;

class RememberedLoginFlowTest {
  @TempDir Path dir;
  @SuppressWarnings("unchecked") @Test void sessionIsRememberedAfterBackendEntryAndLaterAdminRoleBlocksRestore() throws Exception {
    var workers=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(4));
    try(var store=new AccountStore(dir.resolve("auth.db"))){
      store.registerOffline("Steve","hash");var account=store.find("steve");
      var cache=new SavedSessions(60_000,10,()->0L);
      Map<String,Object> methods=new HashMap<>();methods.put("isActive",true);methods.put("getUsername","Steve");methods.put("getRemoteAddress",new InetSocketAddress("127.0.0.1",12345));methods.put("hasPermission",false);
      Player p=GateTest.stub(Player.class,methods);
      var proxy = GateTest.stub(ProxyServer.class, Map.of("getServer", Optional.of(TelegramFlowTest.readyLobby())));
      var plugin=new HybridAuth(proxy,GateTest.stub(org.slf4j.Logger.class,Map.of()),dir);
      set(plugin,"ready",true);set(plugin,"config",new Config(dir));set(plugin,"store",store);set(plugin,"workers",workers);set(plugin,"savedSessions",cache);set(plugin,"factory",GateTest.stub(LimboFactory.class,Map.of()));
      Field mapField=HybridAuth.class.getDeclaredField("sessions");mapField.setAccessible(true);var sessions=(ConcurrentMap<Player,HybridAuth.ConnectionSession>)mapField.get(plugin);
      var initial=new HybridAuth.ConnectionSession(p,new AuthSession(60_000,()->0L));initial.account=account;initial.state.authenticate();initial.rememberAfterConnect=account;sessions.put(p,initial);
      assertFalse(cache.matches(account,"127.0.0.1"));plugin.postConnect(new ServerPostConnectEvent(p,null));workers.submit(()->{}).get(2,TimeUnit.SECONDS);
      assertTrue(cache.matches(account,"127.0.0.1"));
      var rejoined=new HybridAuth.ConnectionSession(p,new AuthSession(60_000,()->0L));rejoined.account=account;sessions.put(p,rejoined);
      Method restore=HybridAuth.class.getDeclaredMethod("restoreRememberedSession",HybridAuth.ConnectionSession.class);restore.setAccessible(true);
      assertTrue((boolean)restore.invoke(plugin,rejoined));assertTrue(rejoined.state.isAuthenticated());assertTrue(rejoined.rememberedLogin);
      methods.put("hasPermission",true);var event=new ServerPreConnectEvent(p,GateTest.stub(RegisteredServer.class,Map.of()));plugin.gate(event);
      assertFalse(event.getResult().isAllowed());assertFalse(rejoined.state.isAuthenticated());assertFalse(cache.matches(account,"127.0.0.1"));
    }finally{workers.shutdownNow();}
  }
  private void set(Object object,String key,Object value) throws Exception {Field f=object.getClass().getDeclaredField(key);f.setAccessible(true);f.set(object,value);}
}

package ru.hybridauth;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.server.*;
import com.velocitypowered.api.event.player.*;
import com.velocitypowered.api.event.connection.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentMap;
import java.lang.reflect.Proxy;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class GateTest {
  @TempDir Path dir;
  @SuppressWarnings("unchecked")
  @Test void gateUsesExactConnectionAndDisconnectRevokesAccess() throws Exception {
    Player player=stub(Player.class,Map.of("isActive",true,"getUsername","Steve")),other=stub(Player.class,Map.of("isActive",true));
    RegisteredServer server=stub(RegisteredServer.class,Map.of());
    var plugin=new HybridAuth(stub(ProxyServer.class,Map.of()),stub(org.slf4j.Logger.class,Map.of()),dir);
    Field ready=HybridAuth.class.getDeclaredField("ready");ready.setAccessible(true);ready.set(plugin,true);
    Field f=HybridAuth.class.getDeclaredField("sessions");f.setAccessible(true);var sessions=(ConcurrentMap<Player,HybridAuth.ConnectionSession>)f.get(plugin);
    var state=new AuthSession(60_000,()->0L);var s=new HybridAuth.ConnectionSession(player,state);sessions.put(player,s);
    var denied=new ServerPreConnectEvent(player,server);plugin.gate(denied);assertFalse(denied.getResult().isAllowed());
    state.authenticate();var allowed=new ServerPreConnectEvent(player,server);plugin.gate(allowed);assertTrue(allowed.getResult().isAllowed());
    var stranger=new ServerPreConnectEvent(other,server);plugin.gate(stranger);assertFalse(stranger.getResult().isAllowed());
    plugin.disconnected(new DisconnectEvent(player,DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));assertFalse(plugin.authenticated(player));assertFalse(state.authenticate());
  }
  @Test void canonicalOfflineUuidDoesNotChangeWithCase(){assertEquals(AccountStore.offlineUuid("STEVE"),AccountStore.offlineUuid("steve"));}
  @SuppressWarnings("unchecked") @Test void inactivePublishedSessionReleasesNameAndPendingSlot() throws Exception {
    Player p=stub(Player.class,Map.of("isActive",false,"getUsername","Steve"));
    var plugin=new HybridAuth(stub(ProxyServer.class,Map.of()),stub(org.slf4j.Logger.class,Map.of()),dir);
    Field ready=HybridAuth.class.getDeclaredField("ready");ready.setAccessible(true);ready.set(plugin,true);
    Field sessionsField=HybridAuth.class.getDeclaredField("sessions"),namesField=HybridAuth.class.getDeclaredField("activeNames");sessionsField.setAccessible(true);namesField.setAccessible(true);
    var sessions=(ConcurrentMap<Player,HybridAuth.ConnectionSession>)sessionsField.get(plugin);var names=(ConcurrentMap<String,Player>)namesField.get(plugin);
    var admission=new PendingLogins(1);var s=new HybridAuth.ConnectionSession(p,new AuthSession(60_000,()->0L));s.lease=admission.acquire();sessions.put(p,s);names.put("steve",p);
    assertFalse(plugin.retainPublishedSession(s));assertTrue(sessions.isEmpty());assertTrue(names.isEmpty());assertEquals(0,admission.count());
  }
  @Test void repeatingTaskPublishedAfterDisconnectIsImmediatelyCancelled() throws Exception {
    Player p=stub(Player.class,Map.of("isActive",false));var plugin=new HybridAuth(stub(ProxyServer.class,Map.of()),stub(org.slf4j.Logger.class,Map.of()),dir);
    var s=new HybridAuth.ConnectionSession(p,new AuthSession(60_000,()->0L));s.state.close();
    var cancelled=new java.util.concurrent.atomic.AtomicBoolean();
    var task=(com.velocitypowered.api.scheduler.ScheduledTask)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{com.velocitypowered.api.scheduler.ScheduledTask.class},(o,m,args)->{if(m.getName().equals("cancel"))cancelled.set(true);return null;});
    plugin.publishDisplay(s,task);assertTrue(cancelled.get());
  }
  @SuppressWarnings("unchecked") static <T>T stub(Class<T> type,Map<String,Object> methods){
    return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,args)->{
      if(m.getName().equals("hashCode"))return System.identityHashCode(p);
      if(m.getName().equals("equals"))return p==args[0];
      if(m.getName().equals("toString"))return type.getSimpleName()+" test stub";
      if(methods.containsKey(m.getName())){Object value=methods.get(m.getName());if(value instanceof Runnable action){action.run();return null;}return value;}
      if(m.getReturnType()==java.util.Optional.class)return java.util.Optional.empty();
      if(m.getReturnType()==boolean.class)return false;
      if(m.getReturnType()==int.class)return 0;
      if(m.getReturnType()==long.class)return 0L;
      return null;
    });
  }
}

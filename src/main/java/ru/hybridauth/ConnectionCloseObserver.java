package ru.hybridauth;

import java.lang.reflect.*;
import com.velocitypowered.api.proxy.InboundConnection;

/** Version-checked adapter: public API does not expose a failed pre-player handshake event. */
final class ConnectionCloseObserver {
  private final Field delegate;private final Method connection,channel,closeFuture,addListener;private final Class<?> listener;
  ConnectionCloseObserver(ClassLoader loader) throws ReflectiveOperationException {
    Class<?> login=Class.forName("com.velocitypowered.proxy.connection.client.LoginInboundConnection",true,loader);
    delegate=login.getDeclaredField("delegate");delegate.setAccessible(true);
    connection=Class.forName("com.velocitypowered.proxy.connection.client.InitialInboundConnection",true,loader).getMethod("getConnection");
    channel=Class.forName("com.velocitypowered.proxy.connection.MinecraftConnection",true,loader).getMethod("getChannel");
    closeFuture=Class.forName("io.netty.channel.Channel",true,loader).getMethod("closeFuture");
    listener=Class.forName("io.netty.util.concurrent.GenericFutureListener",true,loader);
    addListener=Class.forName("io.netty.util.concurrent.Future",true,loader).getMethod("addListener",listener);
  }
  void observe(InboundConnection inbound,Runnable closed) throws ReflectiveOperationException {
    Object future=closeFuture.invoke(channel.invoke(connection.invoke(delegate.get(inbound))));
    Object callback=Proxy.newProxyInstance(listener.getClassLoader(),new Class<?>[]{listener},(p,m,args)->{
      if(m.getName().equals("operationComplete")){closed.run();return null;}
      if(m.getName().equals("hashCode"))return System.identityHashCode(p);
      if(m.getName().equals("equals"))return p==args[0];
      if(m.getName().equals("toString"))return "HybridAuth failed-handshake observer";
      return null;
    });
    addListener.invoke(future,callback);
  }
}

package ru.hybridauth;

import java.lang.reflect.*;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.network.ProtocolVersion;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.protocol.PacketDirection;
import net.elytrium.limboapi.api.protocol.packets.PacketMapping;
import net.elytrium.limboapi.api.player.LimboPlayer;
import net.kyori.adventure.nbt.CompoundBinaryTag;

/** Isolated adapter for Velocity packet internals, checked at plugin startup. */
final class NativeDialogs {
  private final Constructor<?> show,click;
  private final Object play,clear;
  private final Field nbt;
  private final Class<?> clickClass,bufferClass;
  private final Method content,readableBytes,readerIndex,getBytes;
  private final Method playerConnection,connectionWrite;
  private final Method allocate,encode,writeVarInt,release,addListener,isSuccess,cause;
  private final Class<?> listenerClass;private final Object clientbound;
  NativeDialogs(Limbo lobby,ClassLoader loader) throws ReflectiveOperationException {
    Class<?> state=Class.forName("com.velocitypowered.proxy.protocol.StateRegistry",true,loader);
    play=state.getField("PLAY").get(null);
    Class<?> showClass=Class.forName("com.velocitypowered.proxy.protocol.packet.DialogShowPacket",true,loader);
    show=showClass.getConstructor(state);nbt=showClass.getDeclaredField("nbt");nbt.setAccessible(true);
    Class<?> clearClass=Class.forName("com.velocitypowered.proxy.protocol.packet.DialogClearPacket",true,loader);clear=clearClass.getField("INSTANCE").get(null);
    clickClass=Class.forName("com.velocitypowered.proxy.protocol.packet.ServerboundCustomClickActionPacket",true,loader);click=clickClass.getConstructor();
    bufferClass=Class.forName("io.netty.buffer.ByteBuf",true,loader);
    playerConnection=Class.forName("com.velocitypowered.proxy.connection.client.ConnectedPlayer",true,loader).getMethod("getConnection");
    connectionWrite=playerConnection.getReturnType().getMethod("write",Object.class);
    Class<?> direction=Class.forName("com.velocitypowered.proxy.protocol.ProtocolUtils$Direction",true,loader);
    clientbound=direction.getField("CLIENTBOUND").get(null);
    allocate=Class.forName("io.netty.buffer.Unpooled",true,loader).getMethod("buffer");
    encode=showClass.getMethod("encode",bufferClass,direction,ProtocolVersion.class);
    writeVarInt=Class.forName("com.velocitypowered.proxy.protocol.ProtocolUtils",true,loader).getMethod("writeVarInt",bufferClass,int.class);
    release=bufferClass.getMethod("release");listenerClass=Class.forName("io.netty.util.concurrent.GenericFutureListener",true,loader);
    Class<?> future=Class.forName("io.netty.util.concurrent.Future",true,loader);addListener=future.getMethod("addListener",listenerClass);isSuccess=future.getMethod("isSuccess");cause=future.getMethod("cause");
    content=clickClass.getMethod("content");readableBytes=bufferClass.getMethod("readableBytes");readerIndex=bufferClass.getMethod("readerIndex");getBytes=bufferClass.getMethod("getBytes",int.class,byte[].class);
    lobby.registerPacket(PacketDirection.CLIENTBOUND,showClass,()->newShow(),mappings(0x85,0x8a,0x8c,0x8f,true));
    lobby.registerPacket(PacketDirection.CLIENTBOUND,clearClass,()->clear,mappings(0x84,0x89,0x8b,0x8e,true));
    lobby.registerPacket(PacketDirection.SERVERBOUND,clickClass,()->newClick(),new PacketMapping[]{new PacketMapping(0x41,ProtocolVersion.MINECRAFT_1_21_6,false),new PacketMapping(0x44,ProtocolVersion.MINECRAFT_26_1,false)});
  }
  private PacketMapping[] mappings(int a,int b,int c,int d,boolean encode){return new PacketMapping[]{new PacketMapping(a,ProtocolVersion.MINECRAFT_1_21_6,encode),new PacketMapping(b,ProtocolVersion.MINECRAFT_1_21_9,encode),new PacketMapping(c,ProtocolVersion.MINECRAFT_26_1,encode),new PacketMapping(d,ProtocolVersion.MINECRAFT_26_3,encode)};}
  private Object newShow(){try{return show.newInstance(play);}catch(ReflectiveOperationException e){throw new IllegalStateException("Dialog packet unavailable",e);}}
  private Object newClick(){try{return click.newInstance();}catch(ReflectiveOperationException e){throw new IllegalStateException("Dialog action packet unavailable",e);}}
  void show(LimboPlayer player,CompoundBinaryTag form){try{Object packet=newShow();nbt.set(packet,form);player.writePacketAndFlush(packet);}catch(ReflectiveOperationException e){throw new IllegalStateException("Unable to build native dialog",e);}}
  void clear(LimboPlayer player){player.writePacketAndFlush(clear);}
  static int playerPacketId(int protocol){if(!DialogForm.supports(protocol))throw new IllegalArgumentException("Unsupported native dialog protocol: "+protocol);return protocol>=777?0x8f:protocol>=775?0x8c:protocol>=773?0x8a:0x85;}
  Object encodePlayerForm(ProtocolVersion protocol,CompoundBinaryTag form){
    Object buffer=null;try{
      // PLAY does not register this class in Velocity's encoder. A pre-encoded ByteBuf
      // passes through that encoder, then still uses normal compression/framing/encryption.
      Object packet=newShow();nbt.set(packet,form);buffer=allocate.invoke(null);writeVarInt.invoke(null,buffer,playerPacketId(protocol.getProtocol()));encode.invoke(packet,buffer,clientbound,protocol);return buffer;
    }catch(ReflectiveOperationException|RuntimeException e){if(buffer!=null)try{release.invoke(buffer);}catch(ReflectiveOperationException ignored){}throw new IllegalStateException("Unable to encode player dialog",e);}
  }
  void show(Player player,CompoundBinaryTag form,java.util.function.Consumer<String> failure){
    Object buffer=encodePlayerForm(player.getProtocolVersion(),form);boolean submitted=false;
    try{
      Object result=connectionWrite.invoke(playerConnection.invoke(player),buffer);
      submitted=true;
      if(result!=null)addListener.invoke(result,Proxy.newProxyInstance(listenerClass.getClassLoader(),new Class<?>[]{listenerClass},(o,m,args)->{
        if(m.getName().equals("operationComplete")&&!(boolean)isSuccess.invoke(args[0])){Object error=cause.invoke(args[0]);failure.accept(error==null?"send failed":error.getClass().getSimpleName());}
        if(m.getName().equals("hashCode"))return System.identityHashCode(o);if(m.getName().equals("equals"))return o==args[0];return null;
      }));
    }catch(ReflectiveOperationException e){if(!submitted)try{release.invoke(buffer);}catch(ReflectiveOperationException ignored){}throw new IllegalStateException("Unable to send player dialog",e);}
  }
  byte[] payload(Object packet) throws ReflectiveOperationException {
    if(!clickClass.isInstance(packet))return null;
    Object buffer=content.invoke(packet);int size=(int)readableBytes.invoke(buffer);
    if(size>4096)throw new IllegalArgumentException("Dialog payload too large");
    int start=(int)readerIndex.invoke(buffer);byte[] bytes=new byte[size];getBytes.invoke(buffer,start,bytes);return bytes;
  }
  boolean isReply(Object packet){return clickClass.isInstance(packet);}
}

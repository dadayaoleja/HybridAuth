package ru.hybridauth;

import net.elytrium.limboapi.api.*;
import net.elytrium.limboapi.api.player.LimboPlayer;

final class LimboHandler implements LimboSessionHandler {
  private final HybridAuth plugin;private final HybridAuth.ConnectionSession session;
  private final MovementGuard movement;
  LimboHandler(HybridAuth plugin,HybridAuth.ConnectionSession session){this.plugin=plugin;this.session=session;var c=plugin.settings();movement=new MovementGuard(c.spawnX,c.spawnY,c.spawnZ,c.correctionRate,System::nanoTime);}
  @Override public void onSpawn(Limbo server,LimboPlayer player){
    session.limbo=player;player.disableFalling();player.sendAbilities((byte)6,plugin.settings().freeze?0:0.05F,plugin.settings().freeze?0:0.1F);
    if(session.state.isAuthenticated())plugin.resumeLobbyCheck(session);
    else {plugin.display(session);plugin.telegramSpawned(session);}
  }
  @Override public void onChat(String chat){plugin.input(session.player,chat);}
  @Override public void onGeneric(Object packet){plugin.dialogAction(session,packet);}
  @Override public void onMove(double x,double y,double z){var c=plugin.settings();if(c.freeze&&!session.state.isAuthenticated()&&session.limbo!=null)try{if(movement.shouldCorrect(x,y,z))session.limbo.teleport(c.spawnX,c.spawnY,c.spawnZ,c.spawnYaw,c.spawnPitch);}catch(IllegalArgumentException e){plugin.disconnect(session,"invalid-movement");}}
  @Override public void onMove(double x,double y,double z,float yaw,float pitch){onMove(x,y,z);}
  @Override public void onDisconnect(){plugin.limboClosed(session);}
}

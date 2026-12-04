package ru.hybridauth;
import com.velocitypowered.api.command.*;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
final class AdminAccess {
  static boolean canReset(CommandSource source,Config config){
    return source instanceof ConsoleCommandSource || (config!=null&&config.resetPlayers&&source.hasPermission(config.resetPermission));
  }
}

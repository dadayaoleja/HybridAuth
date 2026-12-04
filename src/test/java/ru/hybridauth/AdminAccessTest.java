package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.Map;
import com.velocitypowered.api.proxy.*;
import static org.junit.jupiter.api.Assertions.*;
class AdminAccessTest {
  @TempDir Path dir;
  @Test void permissionRequiredForPlayerButConsoleAlwaysAllowed() throws Exception {
    Config c=new Config(dir);
    assertFalse(AdminAccess.canReset(GateTest.stub(Player.class,Map.of("hasPermission",false)),c));
    assertTrue(AdminAccess.canReset(GateTest.stub(Player.class,Map.of("hasPermission",true)),c));
    assertTrue(AdminAccess.canReset(GateTest.stub(ConsoleCommandSource.class,Map.of()),c));
  }
  @Test void disablingPlayerResetCannotBeBypassedByPermission() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"admin.player-reset-enabled=false\n");Config c=new Config(dir);
    assertFalse(AdminAccess.canReset(GateTest.stub(Player.class,Map.of("hasPermission",true)),c));
    assertTrue(AdminAccess.canReset(GateTest.stub(ConsoleCommandSource.class,Map.of()),c));
  }
}

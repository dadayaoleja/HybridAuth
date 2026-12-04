package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;
class ConfigTest {
  @TempDir Path dir;
  @Test void updatesOldConfigWithoutOverwritingCustomValues() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"timeout-seconds=125\nmessage.login=Custom login\npremium.enabled=false\ncommands.login=enter,in\n");
    Config c=new Config(dir);assertEquals(125,c.timeoutSeconds);assertFalse(c.premiumEnabled);
    assertEquals("Custom login",c.message("login"));assertTrue(c.isCommand("/enter","login"));
    assertFalse(c.isCommand("/login","login"));assertFalse(c.message("identity").equals("identity"));
    assertTrue(Files.readString(dir.resolve("config.properties")).contains("password.min-length="));
  }
  @Test void rejectsAliasCollisionAndInvalidBoolean() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"commands.login=register\n");assertThrows(Exception.class,()->new Config(dir));
    Files.writeString(dir.resolve("config.properties"),"premium.enabled=maybe\n");assertThrows(Exception.class,()->new Config(dir));
  }
  @Test void customPasswordPolicyAllowsExistingPasswordToRemainVerifiable() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"password.min-length=12\npassword.max-length=40\n");
    Config c=new Config(dir);assertFalse(c.validNewPassword("a".repeat(8)));assertTrue(c.validNewPassword("a".repeat(12)));
    assertFalse(c.validNewPassword("a".repeat(41)));assertTrue(Passwords.valid("a".repeat(8)));
  }
  @Test void rendersConfiguredCommandsAndTimer() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"commands.login=enter,in\npassword.min-length=12\n");Config c=new Config(dir);
    String rendered=c.render("%player% %time% %cmd_login% %min% %max%","Steve",15);
    assertEquals("Steve 15 enter 12 128",rendered);
  }
  @Test void configurableShortPasswordCanBeHashedAndVerified() throws Exception {
    Files.writeString(dir.resolve("config.properties"),"password.min-length=4\n");Config c=new Config(dir);
    assertTrue(c.validNewPassword("abcd"));assertTrue(Passwords.verify("abcd",Passwords.hash("abcd")));
  }
}

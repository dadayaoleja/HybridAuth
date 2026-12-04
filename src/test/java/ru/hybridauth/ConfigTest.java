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
  @Test void englishUsesBundledTextAndSupportsSeparateOverrides() throws Exception {
    Files.writeString(dir.resolve("config.properties"),
        "language=en\nmessage.dialog-password=Старый пароль\nen.message.dialog-login-button=Continue\n");
    Config first = new Config(dir);
    Config second = new Config(dir);
    for (Config config : java.util.List.of(first, second)) {
      assertEquals("Password", config.message("dialog-password"));
      assertEquals("Continue", config.message("dialog-login-button"));
      assertEquals("Sign in", config.lobbyName);
      assertEquals("VK", config.providerName("vk"));
      assertEquals("Request approved.", config.botText("approved", java.util.Map.of()));
      assertTrue(config.socialMessage("vk", "on", java.util.Map.of()).contains("VK is linked"));
    }
  }

  @Test void englishCatalogCoversConfiguredMessagesAndPreservesPlaceholders() throws Exception {
    var russian = new java.util.Properties();
    var english = new java.util.Properties();
    try (var ru = new java.io.InputStreamReader(Config.class.getResourceAsStream("/config.properties"),
             java.nio.charset.StandardCharsets.UTF_8);
         var en = new java.io.InputStreamReader(Config.class.getResourceAsStream("/messages-en.properties"),
             java.nio.charset.StandardCharsets.UTF_8)) {
      russian.load(ru);
      english.load(en);
    }
    var variable = java.util.regex.Pattern.compile("%[a-z_]+%");
    for (String key : russian.stringPropertyNames()) {
      if (!key.startsWith("message.") && !key.startsWith("telegram.text.")
          && !key.startsWith("social.text.") && !key.equals("lobby.name")) continue;
      assertTrue(english.containsKey(key), key);
      assertEquals(
          variable.matcher(russian.getProperty(key)).results().map(java.util.regex.MatchResult::group).sorted().toList(),
          variable.matcher(english.getProperty(key)).results().map(java.util.regex.MatchResult::group).sorted().toList(),
          key);
    }
  }
  @Test void captchaAndPremiumEnrollmentCanBeConfiguredIndependently() throws Exception {
    Files.writeString(dir.resolve("config.properties"),
        "limbofilter.enabled=false\nlimbofilter.challenge-linked=true\npremium.enabled=true\npremium.enrollment-enabled=false\n");
    Config config = new Config(dir);
    assertFalse(config.limboFilterEnabled);
    assertTrue(config.challengeLinkedAccounts);
    assertTrue(config.premiumEnabled);
    assertFalse(config.premiumEnrollmentEnabled);
  }
}

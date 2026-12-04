package ru.hybridauth;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.*;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
class MenuOnlyTest {
  @TempDir Path dir;
  @Test void oldConfigurationCannotEnableChatFallback() throws Exception {Files.writeString(dir.resolve("config.properties"),"dialog.enabled=false\n");assertTrue(new Config(dir).dialogEnabled);}
  @Test void unsupportedClientsAreDeniedBeforeAccountOrNetworkWork() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var old=GateTest.stub(InboundConnection.class,Map.of("getProtocolVersion",ProtocolVersion.MINECRAFT_1_21_5));var event=new PreLoginEvent(old,"Steve",AccountStore.offlineUuid("Steve"));assertNull(f.plugin.preLogin(event));assertFalse(event.getResult().isAllowed());
      assertFalse(HybridAuth.menuProtocolSupported(null));assertTrue(HybridAuth.menuProtocolSupported(ProtocolVersion.MINECRAFT_1_21_6));assertTrue(HybridAuth.menuProtocolSupported(ProtocolVersion.MINECRAFT_26_3));
    }
  }
  @Test void telegramEnrollmentAndNoticesNeverSendChatOrOtherOverlays() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.session.nativeUi=true;
      f.plugin.sendToSource(f.player,Component.text("notice"));f.command("status");f.command("link");String nonce=f.session.linkConfirmNonce,code=f.session.linkToken;
      var update=TelegramFlowTest.start(code,42,"private");update.getAsJsonObject("message").addProperty("text",code);f.update(update);f.command("confirm",nonce);assertNotNull(f.store.telegram("Steve"));assertEquals(0,f.chatMessages.get());
    }
  }
  @Test void alternativeEnrollmentNeverDuplicatesMenusIntoChat() throws Exception {
    for(String provider:List.of("discord","vk"))try(var f=new TelegramFlowTest.Fixture(dir.resolve(provider),false)){
      var a=new AlternativeAuth(f.plugin,f.store);var client=new AlternativeFlowTest.FakeClient(provider);a.client(provider,client);TelegramFlowTest.set(f.plugin,"alternatives",a);f.session.state.authenticate();f.session.primaryVerified=true;f.session.primaryAt=System.nanoTime();f.session.nativeUi=true;
      a.command(GateTest.stub(SimpleCommand.Invocation.class,Map.of("source",f.player,"arguments",new String[]{"link"})),provider);f.drain();a.update(provider,new SocialClient.Event(42,AlternativeFlowTest.enrollmentCode(a,f.session),null,t->{}));f.drain();
      a.reply(f.player,provider,"on",Map.of());assertEquals(0,f.chatMessages.get());
    }
  }
  @Test void consoleStillReceivesTextAndStatusMenuExitHasNoAction() throws Exception {
    try(var f=new TelegramFlowTest.Fixture(dir,false)){
      var count=new AtomicInteger();var console=GateTest.stub(ConsoleCommandSource.class,Map.of("sendMessage",(Runnable)count::incrementAndGet));f.plugin.sendToSource(console,Component.text("console"));assertEquals(1,count.get());
      var dialog=DialogForm.createMessage(f.plugin.settings(),Component.text("status"));assertEquals("minecraft:multi_action",dialog.getString("type"));assertNull(dialog.getCompound("exit_action").get("action"));
    }
  }
}

package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
class NumericLinkTest {
  @TempDir Path dir;
  @Test void phoneMessagesPreserveLeadingZeroesAndRejectOtherContent(){for(String text:List.of("004271"," 004271 ","/start 004271","!link 004271"))assertEquals("004271",LinkCode.parse(text));for(String text:List.of("4271","1234567","１２３４５６","hi 123456","/login 123456","-123456"))assertNull(LinkCode.parse(text));}
  @Test void activeCodesAreExactlySixDigitsAndUnique(){var codes=new HashSet<String>();var t=new TelegramTickets<Object>(3000,()->0L);for(int i=0;i<2000;i++){String code=t.link(new Object(),10000);assertNotNull(code);assertTrue(code.matches("[0-9]{6}"));assertTrue(codes.add(code));}}
  @Test void guessBudgetCannotBeResetByChangingSenderId(){var clock=new AtomicLong();var t=new TelegramTickets<Object>(10,clock::get,1,2);Object owner=new Object();String code=t.link(owner,10000);assertNull(t.offerLink("bad",1));assertNull(t.offerLink("999999".equals(code)?"999998":"999999",1));assertNull(t.offerLink("888888".equals(code)?"888887":"888888",2));assertNull(t.offerLink(code,3));clock.set(1000);assertSame(owner,t.offerLink(code,3));}
  @Test void vanillaFormsHaveCopyAndNonceBoundConfirmActions() throws Exception {
    var c=new Config(dir);var form=DialogForm.createLink(c,"Discord","004271","https://discord.com/users/42");
    assertEquals("minecraft:multi_action",form.getString("type"));assertEquals(2,form.getList("actions").size());
    var copy=form.getList("actions").getCompound(0).getCompound("action");assertEquals("copy_to_clipboard",copy.getString("type"));assertEquals("004271",copy.getString("value"));
    var confirm=DialogForm.createLinkConfirmation(c,"Discord","42","authdiscord","nonce").getList("actions").getCompound(0).getCompound("action");assertEquals("run_command",confirm.getString("type"));assertEquals("/authdiscord confirm nonce",confirm.getString("command"));
  }
  @Test void escapeExitNeverExecutesTheConfirmationAction() throws Exception {
    var form=DialogForm.createLinkConfirmation(new Config(dir),"Telegram","42","authtelegram","nonce");
    assertEquals("minecraft:multi_action",form.getString("type"));assertNull(form.get("action"));assertEquals(1,form.getList("actions").size());
    var exit=form.getCompound("exit_action");assertNotNull(exit.get("label"));assertNull(exit.get("action"));
    assertEquals("/authtelegram confirm nonce",form.getList("actions").getCompound(0).getCompound("action").getString("command"));
  }
}

package ru.hybridauth;

import org.junit.jupiter.api.Test;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import static org.junit.jupiter.api.Assertions.*;

class TelegramLinkTest {
  @Test void linkHasExplicitOpenUrlEventAndPreservesOneTimeStartCode(){
    String url="https://t.me/ExampleBot?start=AbCd_123-xyz";
    Component message=HybridAuth.clickableTelegramLink(Component.text("Открой "+url+" и подтверди в игре"),url,url);
    var link=message.children().stream().filter(c->c.clickEvent()!=null).findFirst().orElseThrow();
    assertEquals(ClickEvent.Action.OPEN_URL,link.clickEvent().action());assertEquals(ClickEvent.openUrl(url),link.clickEvent());
    assertTrue(GsonComponentSerializer.gson().serialize(message).contains("open_url"));
  }
  @Test void botMentionCanOpenTheSamePersonalLink(){
    String url="https://t.me/ExampleBot?start=code";
    var result=HybridAuth.clickableTelegramLink(Component.text("Отправь @ExampleBot код"),"@ExampleBot",url);
    var link=result.children().stream().filter(c->c.clickEvent()!=null).findFirst().orElseThrow();
    assertEquals(ClickEvent.openUrl(url),link.clickEvent());
  }
  @Test void oneClickCopiesOnlySixDigitsWithoutExecutingIt(){
    String code="004271";
    var button=HybridAuth.telegramCopyButton(Component.text("Скопировать /start и код"),Component.text("Нажми"),code);
    assertEquals(ClickEvent.copyToClipboard(code),button.clickEvent());
    assertEquals(ClickEvent.Action.COPY_TO_CLIPBOARD,button.clickEvent().action());
    assertNotNull(button.hoverEvent());
  }
  @Test void confirmButtonCarriesTheExactCurrentRequestNonce(){
    var button=HybridAuth.linkConfirmButton(Component.text("Подтвердить"),Component.text("Сверь ID"),"authdiscord","request-nonce");
    assertEquals(ClickEvent.runCommand("/authdiscord confirm request-nonce"),button.clickEvent());
  }
}

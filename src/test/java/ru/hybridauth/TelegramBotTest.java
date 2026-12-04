package ru.hybridauth;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
class TelegramBotTest {
  @Test void pollUsesOffsetAndOnlyRequestsNeededUpdates() throws Exception {
    var processed=new CountDownLatch(2);var secondPoll=new CountDownLatch(1);var offsets=new CopyOnWriteArrayList<Long>();var hold=new CountDownLatch(1);
    TelegramBot.Api api=(method,body)->{
      if(method.equals("getMe"))return JsonParser.parseString("{\"username\":\"FakeBot\"}");
      if(method.equals("getWebhookInfo"))return JsonParser.parseString("{\"url\":\"\"}");
      if(method.equals("getUpdates")){offsets.add(body.get("offset").getAsLong());assertEquals(2,body.getAsJsonArray("allowed_updates").size());if(offsets.size()==1)return JsonParser.parseString("[{\"update_id\":10},{\"update_id\":11}]");secondPoll.countDown();hold.await();return new JsonArray();}return JsonNull.INSTANCE;
    };
    try(var bot=new TelegramBot(api,8,u->processed.countDown(),s->{})){bot.start();assertTrue(processed.await(2,TimeUnit.SECONDS));assertTrue(secondPoll.await(2,TimeUnit.SECONDS));assertEquals(List.of(0L,12L),offsets);assertTrue(bot.available());assertEquals("FakeBot",bot.username());}
  }
  @Test void transportFailureNotifiesCallerWithoutPayloadOrTokenInLog() throws Exception {
    var failed=new CountDownLatch(1);var warnings=new CopyOnWriteArrayList<String>();var hold=new CountDownLatch(1);
    TelegramBot.Api api=(method,body)->{if(method.equals("getMe"))return JsonParser.parseString("{\"username\":\"FakeBot\"}");if(method.equals("getWebhookInfo"))return JsonParser.parseString("{\"url\":\"\"}");if(method.equals("getUpdates")){hold.await();return new JsonArray();}throw new java.io.IOException("secret-token-should-not-be-logged");};
    try(var bot=new TelegramBot(api,8,u->{},warnings::add)){bot.start();assertTrue(bot.send(42,"private",null,failed::countDown));assertTrue(failed.await(2,TimeUnit.SECONDS));assertTrue(warnings.stream().noneMatch(s->s.contains("secret-token")));}
  }
  @Test void keyboardContainsOnlyOpaqueTicketAndTwoExplicitChoices(){var k=TelegramBot.keyboard("opaque","Да","Нет");var row=k.getAsJsonArray("inline_keyboard").get(0).getAsJsonArray();assertEquals(2,row.size());assertEquals("y:opaque",row.get(0).getAsJsonObject().get("callback_data").getAsString());assertEquals("n:opaque",row.get(1).getAsJsonObject().get("callback_data").getAsString());}
}

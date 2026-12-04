package ru.hybridauth;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
class VkBotTest {
  static final VkBot.Api NO_API=new VkBot.Api(){public JsonObject request(String m,Map<String,String> p){return new JsonObject();}public JsonObject poll(JsonObject s){return new JsonObject();}};
  @Test void privateMessagesAndCallbacksUseImmutableOwnerId(){
    var events=new ArrayList<SocialClient.Event>();try(var bot=new VkBot(NO_API,100,8,events::add,s->{})){
      bot.acceptUpdate(JsonParser.parseString("{\"group_id\":100,\"type\":\"message_new\",\"object\":{\"message\":{\"from_id\":42,\"peer_id\":42,\"out\":0,\"text\":\"/start code\"}}}").getAsJsonObject());
      bot.acceptUpdate(JsonParser.parseString("{\"group_id\":100,\"type\":\"message_event\",\"object\":{\"user_id\":42,\"peer_id\":42,\"event_id\":\"event\",\"payload\":{\"action\":\"y:ticket\"}}}").getAsJsonObject());
      assertEquals(2,events.size());assertEquals(42,events.getFirst().user());assertEquals("/start code",events.getFirst().text());assertEquals("y:ticket",events.getLast().action());
    }
  }
  @Test void groupsForeignCommunityAndOutgoingMessagesAreIgnored(){var events=new ArrayList<SocialClient.Event>();try(var bot=new VkBot(NO_API,100,8,events::add,s->{})){
    for(String msg:List.of("{\"from_id\":42,\"peer_id\":2000000001}","{\"from_id\":-42,\"peer_id\":-42}","{\"from_id\":42,\"peer_id\":42,\"out\":1}"))bot.acceptUpdate(JsonParser.parseString("{\"group_id\":100,\"type\":\"message_new\",\"object\":{\"message\":"+msg+"}}").getAsJsonObject());
    bot.acceptUpdate(JsonParser.parseString("{\"group_id\":101}").getAsJsonObject());assertTrue(events.isEmpty());}}
  @Test void longPollAddressCannotRedirectCredentialsToOtherHosts(){assertTrue(VkBot.HttpApi.safePollServer(URI.create("https://lp.vk.com/wh123")));for(String url:List.of("http://lp.vk.com/","https://vk.com.evil.test/","https://127.0.0.1/","https://lp.vk.com:9999/","https://user@lp.vk.com/"))assertFalse(VkBot.HttpApi.safePollServer(URI.create(url)));}
  @Test void keyboardUsesInlineCallbackAndOpaqueToken(){var k=VkBot.keyboard("opaque","Да","Нет");assertTrue(k.get("inline").getAsBoolean());var row=k.getAsJsonArray("buttons").get(0).getAsJsonArray();assertEquals(2,row.size());var payload=row.get(0).getAsJsonObject().getAsJsonObject("action").get("payload").getAsString();assertEquals("y:opaque",JsonParser.parseString(payload).getAsJsonObject().get("action").getAsString());}
}

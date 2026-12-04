package ru.hybridauth;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.*;
import net.dv8tion.jda.api.entities.channel.ChannelType;
import net.dv8tion.jda.api.entities.channel.unions.MessageChannelUnion;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class DiscordBotTest {
  @Test void guildsAndOtherBotsCannotProvideEnrollmentCode(){
    var events=new ArrayList<SocialClient.Event>();var jda=GateTest.stub(JDA.class,Map.of());
    try(var bot=new DiscordBot(jda,8,events::add)){
      for(ChannelType type:List.of(ChannelType.TEXT,ChannelType.PRIVATE))for(boolean otherBot:List.of(false,true)){
        var user=GateTest.stub(User.class,Map.of("getIdLong",42L,"isBot",otherBot));
        var channel=GateTest.stub(MessageChannelUnion.class,Map.of("getType",type));
        var message=GateTest.stub(Message.class,Map.of("getAuthor",user,"getChannelType",type,"getChannel",channel,"getContentRaw","!link token","isFromGuild",type==ChannelType.TEXT));
        bot.onMessageReceived(new MessageReceivedEvent(jda,1,message));
      }
      assertEquals(1,events.size());assertEquals(42,events.getFirst().user());assertEquals("!link token",events.getFirst().text());
    }
  }
}

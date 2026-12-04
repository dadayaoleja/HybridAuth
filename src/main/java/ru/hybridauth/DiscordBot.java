package ru.hybridauth;
import net.dv8tion.jda.api.*;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** JDA handles Gateway heartbeat/reconnect and Discord REST rate limits; no public webhook is needed. */
final class DiscordBot extends ListenerAdapter implements SocialClient {
  private final JDA jda;private final Consumer<Event> events;private final Semaphore outstanding;
  private final PacketBudget interactions=new PacketBudget(10,20,System::nanoTime);
  DiscordBot(String token,int capacity,Consumer<Event> events){this.events=events;outstanding=new Semaphore(capacity);jda=JDABuilder.createLight(token,GatewayIntent.DIRECT_MESSAGES).setAutoReconnect(true).setEnableShutdownHook(false).addEventListeners(this).build();}
  DiscordBot(JDA jda,int capacity,Consumer<Event> events){this.jda=jda;this.events=events;outstanding=new Semaphore(capacity);}
  public boolean available(){return jda.getStatus()==JDA.Status.CONNECTED;}
  public String linkUrl(){return "https://discord.com/users/"+jda.getSelfUser().getId();}
  public String linkCommand(String code){return code;}
  boolean limited(Consumer<Runnable> submission){
    if(!outstanding.tryAcquire())return false;
    var released=new java.util.concurrent.atomic.AtomicBoolean();Runnable done=()->{if(released.compareAndSet(false,true))outstanding.release();};
    try{submission.accept(done);return true;}catch(RuntimeException e){done.run();return false;}
  }
  public void send(long user,String text,String ticket,String yes,String no,Runnable failure){
    if(!available()||!limited(done->jda.retrieveUserById(user).flatMap(u->u.openPrivateChannel()).flatMap(channel->{var action=channel.sendMessage(text).setAllowedMentions(List.of());if(ticket!=null)action.setComponents(ActionRow.of(Button.success("y:"+ticket,yes),Button.danger("n:"+ticket,no)));return action;}).queue(m->done.run(),e->{done.run();failure.run();})))failure.run();
  }
  @Override public void onMessageReceived(MessageReceivedEvent e){if(e.isFromGuild()||e.getAuthor().isBot()||!e.isFromType(net.dv8tion.jda.api.entities.channel.ChannelType.PRIVATE))return;String text=e.getMessage().getContentRaw();events.accept(new Event(e.getAuthor().getIdLong(),text,null,t->send(e.getAuthor().getIdLong(),t,null,"","",()->{})));}
  @Override public void onButtonInteraction(ButtonInteractionEvent e){
    if(e.isFromGuild()||e.getUser().isBot()||e.getChannelType()!=net.dv8tion.jda.api.entities.channel.ChannelType.PRIVATE)return;
    if(!interactions.take())return;
    limited(done->e.deferEdit().queue(hook->{done.run();events.accept(new Event(e.getUser().getIdLong(),null,e.getComponentId(),text->{
      limited(editDone->hook.editOriginalComponents(List.of()).queue(v->editDone.run(),err->editDone.run()));
      limited(replyDone->hook.sendMessage(text).setAllowedMentions(List.of()).queue(v->replyDone.run(),err->replyDone.run()));
    }));},err->done.run()));
  }
  public void close(){jda.shutdownNow();}
}

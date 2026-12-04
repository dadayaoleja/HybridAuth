package ru.hybridauth;

import com.velocitypowered.api.command.*;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.util.*;
import java.util.concurrent.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.*;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Alternative providers share snapshots and one-use tickets, but never share identity namespaces. */
final class AlternativeAuth implements AutoCloseable {
  private final HybridAuth plugin;private final Config config;private final AccountStore store;
  private final Map<String,SocialClient> clients=new ConcurrentHashMap<>();
  private final Map<String,TelegramTickets<HybridAuth.ConnectionSession>> tickets=new HashMap<>();
  private final ConcurrentMap<HybridAuth.ConnectionSession,Pending> pending=new ConcurrentHashMap<>();
  private final ConcurrentMap<HybridAuth.ConnectionSession,LinkProof> links=new ConcurrentHashMap<>();
  private final AttemptLimiter inputs;
  private record LinkProof(String provider,String token,String confirmNonce,AccountStore.Account account,String generation,long user) {}
  private static final class Pending {
    final String provider,token,purpose;final AccountStore.Account account;final AccountStore.AlternativeLink link;volatile ScheduledTask timer;
    Pending(String provider,String token,String purpose,AccountStore.Account account,AccountStore.AlternativeLink link){this.provider=provider;this.token=token;this.purpose=purpose;this.account=account;this.link=link;}
  }
  AlternativeAuth(HybridAuth plugin,AccountStore store){this.plugin=plugin;this.config=plugin.settings();this.store=store;inputs=new AttemptLimiter(12,60_000,config.limiterSize,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));for(String p:List.of("discord","vk"))tickets.put(p,new TelegramTickets<>(config.maxPending*2,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()),config.linkGuessRate,config.linkGuessBurst));}
  void start(){
    if(config.social("discord").enabled())try{clients.put("discord",new DiscordBot(config.social("discord").token(),config.social("discord").capacity(),e->update("discord",e)));}catch(RuntimeException e){plugin.socialWarning("Discord startup failed; linked logins remain blocked");}
    if(config.social("vk").enabled()){var bot=new VkBot(config.social("vk"),e->update("vk",e),plugin::socialWarning);clients.put("vk",bot);bot.start();}
  }
  void client(String provider,SocialClient client){clients.put(provider,client);}
  boolean route(String name) throws Exception {var link=store.alternative(name);return link!=null&&config.social(link.provider()).passwordless();}
  boolean begin(HybridAuth.ConnectionSession s,String firstMethod) throws Exception {
    synchronized(store){var link=store.alternative(s.player.getUsername());if(link==null||firstMethod==null&&!config.social(link.provider()).passwordless())return false;
      var latest=store.find(s.player.getUsername());
      if(latest==null||(firstMethod!=null&&!latest.equals(s.account))){plugin.disconnect(s,"identity");return true;}
      if(firstMethod==null)s.account=latest;
      s.alternative=link;s.socialProvider=link.provider();s.awaitingFactor=true;s.loginMethod=firstMethod==null?link.provider():firstMethod+"_"+link.provider();
    }
    if(!plugin.current(s))return true;plugin.forget(s.player.getUsername());
    if(firstMethod==null&&!plugin.attempt(s)){plugin.disconnect(s,"limit");return true;}
    plugin.socialSpawn(s);return true;
  }
  void spawned(HybridAuth.ConnectionSession s){if(plugin.current(s)&&s.awaitingFactor&&s.alternative!=null&&!pending.containsKey(s))approval(s,"login",s.alternative);}
  private boolean available(String provider){var c=clients.get(provider);return c!=null&&c.available();}
  private Map<String,String> fields(HybridAuth.ConnectionSession s,String provider){return Map.of("%player%",s.player.getUsername(),"%ip%",s.player.getRemoteAddress().getAddress().getHostAddress(),"%date%",java.time.Instant.now().toString(),"%seconds%",Long.toString(s.awaitingFactor?Math.min(config.social(provider).confirmSeconds(),plugin.remaining(s)):config.social(provider).confirmSeconds()));}
  private void approval(HybridAuth.ConnectionSession s,String purpose,AccountStore.AlternativeLink link){
    String provider=link.provider();if(!available(provider)){deny(s,provider,"unavailable");return;}
    Pending p;
    synchronized(s){if(!plugin.current(s)||pending.containsKey(s))return;long lifetime=(purpose.equals("login")?Math.min(config.social(provider).confirmSeconds(),plugin.remaining(s)):config.social(provider).confirmSeconds())*1000;
      String token=tickets.get(provider).challenge(s,link.user(),purpose,lifetime);if(token==null){plugin.disconnect(s,"busy");return;}p=new Pending(provider,token,purpose,s.account,link);pending.put(s,p);}
    p.timer=plugin.socialTimer(()->{if(claim(s,p.token,provider)!=null){if(purpose.equals("login"))deny(s,provider,"expired");else reply(s.player,provider,"expired",Map.of());}},config.social(provider).confirmSeconds());
    if(pending.get(s)!=p||!plugin.current(s)){claim(s,p.token,provider);p.timer.cancel();return;}
    clients.get(provider).send(link.user(),config.socialText(provider,purpose,fields(s,provider)),p.token,config.socialText(provider,"yes",Map.of()),config.socialText(provider,"no",Map.of()),()->{if(claim(s,p.token,provider)!=null&&plugin.current(s))deny(s,provider,"unavailable");});
  }
  private Pending claim(HybridAuth.ConnectionSession s,String token,String provider){var p=pending.get(s);if(p==null||!p.provider.equals(provider)||!p.token.equals(token)||!pending.remove(s,p))return null;tickets.get(provider).cancelChallenge(token,s);if(p.timer!=null)p.timer.cancel();return p;}
  void update(String provider,SocialClient.Event e){
    if(e.user()<=0||!tickets.containsKey(provider)||!inputs.allow(provider+":"+e.user()))return;
    plugin.socialWork(()->{try{handle(provider,e);}catch(Exception ex){plugin.socialWarning("Social action failed ("+ex.getClass().getSimpleName()+")");}});
  }
  private void handle(String provider,SocialClient.Event e) throws Exception {
    if(e.action()==null){
      String code=LinkCode.parse(e.text());
      if(code==null){e.reply().accept(config.socialText(provider,"numeric-help",Map.of()));return;}
      var offer=tickets.get(provider).offer(code,e.user());var s=offer==null?null:offer.owner();
      if(s==null||!canEnroll(s,provider)){e.reply().accept(config.socialText(provider,"invalid",Map.of()));return;}
      LinkProof proof;
      synchronized(s){var original=links.get(s);if(original==null||!original.provider.equals(provider)||!original.token.equals(code)||!original.generation.equals(offer.generation())||!plugin.current(s)){e.reply().accept(config.socialText(provider,"invalid",Map.of()));return;}
        proof=new LinkProof(provider,code,original.confirmNonce,original.account,original.generation,offer.user());links.put(s,proof);}
      plugin.showLinkConfirmation(s.player,provider.equals("vk")?"ВК":"Discord",Long.toString(e.user()),config.primary(provider),proof.confirmNonce);
      e.reply().accept(config.socialText(provider,"numeric-pending",Map.of("%user%",Long.toString(e.user()),"%player%",s.player.getUsername())));return;
    }
    if(!e.action().matches("[yn]:[A-Za-z0-9_-]{32}")){e.reply().accept(config.socialText(provider,"expired",Map.of()));return;}
    String token=e.action().substring(2);var ticket=tickets.get(provider).answer(token,e.user());if(ticket==null){e.reply().accept(config.socialText(provider,"expired",Map.of()));return;}
    var s=ticket.owner();var p=claim(s,token,provider);if(p==null||!plugin.current(s)){e.reply().accept(config.socialText(provider,"expired",Map.of()));return;}
    if(e.action().charAt(0)=='n'){if(p.purpose.equals("login")){plugin.socialAudit(s,"social_denied");deny(s,provider,"denied");}else reply(s.player,provider,"cancelled",Map.of());e.reply().accept(config.socialText(provider,"denied",Map.of()));return;}
    boolean committed;
    synchronized(store){
      if(!plugin.current(s)){e.reply().accept(config.socialText(provider,"expired",Map.of()));return;}
      if(p.purpose.equals("login"))committed=s.awaitingFactor&&store.commitAlternative(p.account,p.link,()->{s.twoFactorVerified=true;s.awaitingFactor=false;plugin.grant(s);});
      else {committed=plugin.authenticated(s.player)&&store.unlinkAlternative(p.account,p.link);if(committed){plugin.forget(s.player.getUsername());s.rememberAfterConnect=null;plugin.socialAudit(s,"2fa_disabled");reply(s.player,provider,"disabled",Map.of());}}
    }
    if(!committed){plugin.disconnect(s,"identity");e.reply().accept(config.socialText(provider,"expired",Map.of()));return;}e.reply().accept(config.socialText(provider,"approved",Map.of()));
  }
  private boolean canEnroll(HybridAuth.ConnectionSession s,String provider){var c=config.social(provider);return plugin.authenticated(s.player)&&s.primaryVerified&&!s.rememberedLogin&&System.nanoTime()-s.primaryAt<=TimeUnit.SECONDS.toNanos(c.freshSeconds())&&(!c.requirePermission()||s.player.hasPermission(c.permission())||s.player.hasPermission(config.resetPermission));}
  void command(SimpleCommand.Invocation i,String provider){
    String[] args=i.arguments();if(args.length<1||args.length>2){reply(i.source(),provider,"usage",Map.of());return;}String op=args[0].toLowerCase(Locale.ROOT);
    if(op.equals("reset")){
      if(!(i.source() instanceof ConsoleCommandSource)){plugin.sendToSource(i.source(),plugin.message("2fa-console-only"));return;}if(args.length!=2||!args[1].matches("[A-Za-z0-9_]{3,16}")){reply(i.source(),provider,"usage",Map.of());return;}
      plugin.socialWork(()->{try{synchronized(store){if(!store.resetAlternative(args[1],provider)){reply(i.source(),provider,"off",Map.of());return;}plugin.forget(args[1]);plugin.closeAccount(args[1],"social-reset-disconnect");store.audit(args[1],"console","2fa_reset",System.currentTimeMillis());}reply(i.source(),provider,"reset",Map.of("%target%",args[1]));}catch(Exception e){plugin.sendToSource(i.source(),plugin.message("error"));}});return;
    }
    if(!(i.source() instanceof Player player)||!plugin.authenticated(player))return;var s=plugin.session(player);if(s==null||!plugin.socialInput(s))return;
    if((args.length!=1&&!(op.equals("confirm")&&args.length==2))||!Set.of("link","confirm","status","disable").contains(op)){reply(player,provider,"usage",Map.of());return;}
    if(!op.equals("status")&&!available(provider)){reply(player,provider,"unavailable",Map.of());return;}
    if(!s.changing.compareAndSet(false,true))return;
    plugin.execute(s,()->{try{
      if(!plugin.authenticated(player))return;var link=store.alternative(player.getUsername());
      if(op.equals("status")){reply(player,provider,link!=null&&link.provider().equals(provider)?"on":"off",Map.of());return;}
      if(op.equals("disable")){if(link==null||!link.provider().equals(provider)){reply(player,provider,"off",Map.of());return;}approval(s,"disable",link);reply(player,provider,"disable-pending",Map.of());return;}
      if(store.telegram(player.getUsername())!=null||link!=null){reply(player,provider,"other",Map.of());return;}
      if(!config.social(provider).enrollment()){reply(player,provider,"enrollment-disabled",Map.of());return;}
      if(!canEnroll(s,provider)){reply(player,provider,"fresh",Map.of());return;}
      if(op.equals("link")){
        String token;
        synchronized(s){if(!plugin.current(s)||!canEnroll(s,provider))return;cancelLinks(s);token=tickets.get(provider).link(s,config.social(provider).linkSeconds()*1000L);if(token==null){plugin.sendToSource(player,plugin.message("busy"));return;}
          links.put(s,new LinkProof(provider,token,UUID.randomUUID().toString(),s.account,tickets.get(provider).linkGeneration(token,s),0));}
        String url=clients.get(provider).linkUrl();
        plugin.showLinkDialog(player,provider.equals("vk")?"ВК":"Discord",token,url);return;
      }
      var proof=links.get(s);if(proof==null||!proof.provider.equals(provider)){reply(player,provider,"expired",Map.of());return;}
      if(args.length!=2||!proof.confirmNonce.equals(args[1])){reply(player,provider,"expired",Map.of());return;}
      long user=tickets.get(provider).finishLink(proof.token,s,proof.generation,proof.user);if(user<=0){reply(player,provider,"expired",Map.of());return;}
      synchronized(store){if(!plugin.current(s)||!canEnroll(s,provider)||!store.bindAlternative(proof.account,provider,user)){plugin.disconnect(s,"identity");return;}plugin.forget(player.getUsername());s.rememberAfterConnect=null;links.remove(s,proof);}
      plugin.socialAudit(s,"2fa_enabled");reply(player,provider,"on",Map.of());clients.get(provider).send(user,config.socialText(provider,"linked",Map.of("%player%",player.getUsername())),null,"","",()->{});
    }finally{s.changing.set(false);}});
  }
  private Component component(String provider,String key,Map<String,String> fields,String name){return LegacyComponentSerializer.legacyAmpersand().deserialize(config.render(config.socialMessage(provider,key,fields),name,0));}
  void reply(CommandSource source,String provider,String key,Map<String,String> fields){plugin.sendToSource(source,component(provider,key,fields,source instanceof Player p?p.getUsername():"Console"));}
  private void deny(HybridAuth.ConnectionSession s,String provider,String key){plugin.disconnectText(s,component(provider,key,Map.of(),s.player.getUsername()));}
  void notice(HybridAuth.ConnectionSession s){if(s.alternative!=null&&clients.containsKey(s.alternative.provider()))clients.get(s.alternative.provider()).send(s.alternative.user(),config.socialText(s.alternative.provider(),"logged-in",fields(s,s.alternative.provider())),null,"","",()->{});}
  private void cancelLinks(HybridAuth.ConnectionSession s){links.remove(s);for(var t:tickets.values())t.cancel(s);}
  void cancel(HybridAuth.ConnectionSession s){synchronized(s){var p=pending.remove(s);if(p!=null&&p.timer!=null)p.timer.cancel();cancelLinks(s);}}
  public void close(){for(var c:clients.values())c.close();pending.keySet().forEach(this::cancel);links.clear();for(var t:tickets.values())t.clear();}
}

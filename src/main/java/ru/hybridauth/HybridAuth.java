package ru.hybridauth;

import com.google.inject.Inject;
import com.velocitypowered.api.command.*;
import com.velocitypowered.api.event.*;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.*;
import com.velocitypowered.api.event.player.*;
import com.velocitypowered.api.event.proxy.*;
import com.velocitypowered.api.plugin.*;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.*;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.elytrium.limboapi.api.*;
import net.elytrium.limboapi.api.chunk.Dimension;
import net.elytrium.limboapi.api.command.LimboCommandMeta;
import net.elytrium.limboapi.api.event.LoginLimboRegisterEvent;
import net.elytrium.limboapi.api.player.GameMode;
import net.elytrium.limboapi.api.player.LimboPlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.slf4j.Logger;

@Plugin(id="hybridauth",name="HybridAuth",version="1.10.0",description="Session-verified premium and offline password authentication",dependencies={@Dependency(id="limboapi"),@Dependency(id="limbofilter",optional=true)})
public final class HybridAuth {
  private static final int LOBBY_CHECKS = 16;
  private static final int LOBBY_RETRY_SECONDS = 4;
  private final ProxyServer proxy;private final Logger logger;private final Path directory;
  private Config config;private AccountStore store;private LoginCoordinator coordinator;
  private PremiumLookup premiumLookup;
  private NativeDialogs dialogs;
  private FailedPremiumProbes probes;private ConnectionCloseObserver closeObserver;
  private ThreadPoolExecutor workers;private LimboFactory factory;private Limbo lobby;
  private Object limboFilter;
  private Method sendToFilter;
  private ThreadPoolExecutor lookupWorkers;private PendingLogins pendingLogins;
  private SavedSessions savedSessions;
  private FailureLockout failureLockout;private TelegramBot bot;private TelegramTickets<ConnectionSession> telegramTickets;private AttemptLimiter telegramLimits;
  private AlternativeAuth alternatives;
  private final ExpiringConfirmations<CommandSource,AccountStore.Account> deletions=new ExpiringConfirmations<>(1024);
  private final Object registryLock=new Object();
  private AttemptLimiter accountLimits,ipLimits,connectionLimits;
  private volatile boolean ready;
  private CompletableFuture<?> lobbyProbe;
  private long lobbyProbeStarted;
  private final ConcurrentMap<Player,ConnectionSession> sessions=new ConcurrentHashMap<>();
  private final ConcurrentMap<String,Player> activeNames=new ConcurrentHashMap<>();

  @Inject public HybridAuth(ProxyServer proxy,Logger logger,@DataDirectory Path directory){this.proxy=proxy;this.logger=logger;this.directory=directory;}
  @Subscribe public void initialize(ProxyInitializeEvent event) {
    try {
      config=new Config(directory);store=new AccountStore(directory.resolve("accounts.db"));
      alternatives=new AlternativeAuth(this,store);
      telegramTickets=new TelegramTickets<>(config.maxPending*2,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()),config.linkGuessRate,config.linkGuessBurst);
      telegramLimits=new AttemptLimiter(12,60_000,config.limiterSize,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
      store.configureHistory(config.historyEnabled,TimeUnit.DAYS.toMillis(config.historyDays),config.historyMax,System.currentTimeMillis());
      failureLockout=new FailureLockout(config.lockoutFailures,config.lockoutWindow*1000L,config.lockoutSeconds*1000L,config.limiterSize,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
      premiumLookup=new PremiumLookup(java.net.URI.create("https://api.mojang.com/users/profiles/minecraft/"),java.time.Duration.ofMillis(config.profileTimeout));
      coordinator=new LoginCoordinator(store,new CachedProfiles(premiumLookup::lookup,config.profileCacheSeconds*1000L,config.profileCacheSize,System::currentTimeMillis),config.premiumEnabled);

      workers=new ThreadPoolExecutor(config.workers,config.workers,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(config.queueSize),r->{Thread t=new Thread(r,"hybridauth-worker");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
      lookupWorkers=new ThreadPoolExecutor(config.profileWorkers,config.profileWorkers,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(config.profileQueue),r->{Thread t=new Thread(r,"hybridauth-profile");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
      pendingLogins=new PendingLogins(config.maxPending);
      savedSessions=new SavedSessions(config.sessionSeconds*1000L,config.sessionCapacity,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
      accountLimits=new AttemptLimiter(config.rateAccount,config.rateWindowSeconds*1000L,config.limiterSize,System::currentTimeMillis);
      ipLimits=new AttemptLimiter(config.rateIp,config.rateWindowSeconds*1000L,config.limiterSize,System::currentTimeMillis);
      connectionLimits=new AttemptLimiter(config.connectionRate,config.connectionWindow*1000L,config.limiterSize,System::currentTimeMillis);
      if(proxy.getConfiguration().isOnlineMode())throw new IllegalStateException("Set online-mode=false in velocity.toml; premium handshake is enforced individually");
      ProxySafety.requireSafeLogging(proxy.getConfiguration());
      if(proxy.getServer(config.destination).isEmpty())throw new IllegalStateException("Destination missing in velocity.toml: "+config.destination);
      factory=(LimboFactory)proxy.getPluginManager().getPlugin("limboapi").orElseThrow().getInstance().orElseThrow();
      if(config.limboFilterEnabled){
        limboFilter=proxy.getPluginManager().getPlugin("limbofilter").flatMap(PluginContainer::getInstance)
            .orElseThrow(()->new IllegalStateException("limbofilter.enabled requires LimboFilter"));
        sendToFilter=limboFilter.getClass().getMethod("sendToFilterServer",Player.class);
      }
      var world=factory.createVirtualWorld(config.dimension,config.spawnX,config.spawnY,config.spawnZ,config.spawnYaw,config.spawnPitch);
      world.fillSkyLight(15);
      lobby=factory.createLimbo(world).setName(config.lobbyName).setGameMode(GameMode.SPECTATOR).setWorldTime(config.worldTime).setViewDistance(config.viewDistance).setReadTimeout(config.timeoutSeconds*1000);
      if(config.dialogEnabled)dialogs=new NativeDialogs(lobby,proxy.getClass().getClassLoader());
      lobby.registerCommand(new LimboCommandMeta(java.util.stream.Stream.of("register","login","confirm").flatMap(k->config.aliases(k).stream()).toList()));
      registerCommand("twofactor",new SimpleCommand(){public void execute(Invocation i){twoFactor(i);}});
      for(String provider:List.of("discord","vk"))registerCommand(provider,new SimpleCommand(){public void execute(Invocation i){if(ready)alternatives.command(i,provider);}});
      registerCommand("history",new SimpleCommand(){public boolean hasPermission(Invocation i){return canHistory(i.source());}public void execute(Invocation i){history(i);}});
      registerCommand("changepassword",new SimpleCommand(){public void execute(Invocation i){if(i.source() instanceof Player p)changePassword(p,i.arguments());}});
      registerCommand("newpassword",new SimpleCommand(){public void execute(Invocation i){if(i.source() instanceof Player p)confirmPasswordChange(p,i.arguments(),false);}});
      registerCommand("confirmpassword",new SimpleCommand(){public void execute(Invocation i){if(i.source() instanceof Player p)confirmPasswordChange(p,i.arguments(),true);}});
      registerCommand("logout",new SimpleCommand(){public void execute(Invocation i){if(i.source() instanceof Player p){var s=sessions.get(p);if(ready&&s!=null&&s.state.isAuthenticated()&&p.isActive()){s.state.close();savedSessions.invalidate(p.getUsername());disconnect(s,"logged-out");}}}});
      registerCommand("premium",new SimpleCommand(){public void execute(Invocation i){premium(i);}});
      registerCommand("delete",new SimpleCommand(){public boolean hasPermission(Invocation i){return canDelete(i.source());}public void execute(Invocation i){delete(i);}});
      registerCommand("ha-reset",new SimpleCommand(){
        public boolean hasPermission(Invocation i){return canReset(i.source());}
        public void execute(Invocation i){reset(i);}
      });
      // Consume password commands on the proxy even after authentication: never forward them to a backend.
      for(String key:List.of("register","login","confirm")) registerCommand(key,new SimpleCommand(){public void execute(Invocation i){if(i.source() instanceof Player p)input(p,"/"+config.primary(key)+" "+String.join(" ",i.arguments()));}});
      ready=true;
      if(config.telegramEnabled){bot=new TelegramBot(config.telegramToken,config.telegramQueue,this::telegramUpdate,text->logger.warn(text));bot.start();}
      alternatives.start();
      logger.info("HybridAuth enabled; LimboFilter={}; destination={}",config.limboFilterEnabled,config.destination);
    }catch(Exception e){ready=false;logger.error("HybridAuth initialization failed; proxy is shutting down",e);proxy.shutdown(message("startup-error"));}
  }
  private void registerCommand(String key,SimpleCommand command){
    if(key.equals("ha-reset"))key="reset";
    var aliases=config.aliases(key);proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder(aliases.getFirst()).aliases(aliases.subList(1,aliases.size()).toArray(String[]::new)).plugin(this).build(),command);
  }

  @Subscribe(order=PostOrder.LAST) public EventTask preLogin(PreLoginEvent event) {
    if(!event.getResult().isAllowed())return null;
    if(!ready||!event.getUsername().matches("[A-Za-z0-9_]{3,16}")){
      event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("unavailable")));return null;
    }
    if(!menuProtocolSupported(event.getConnection().getProtocolVersion())){event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("menu-client-required")));return null;}
    String ip=event.getConnection().getRemoteAddress().getAddress().getHostAddress();
    if(!connectionLimits.allow(ip)){event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("limit")));return null;}
    return EventTask.withContinuation(c->{
      var pool=workers;
      try {pool.execute(()->{try{
        if(!event.getConnection().isActive())return;
        if(activeNames.containsKey(AccountStore.canonical(event.getUsername())))event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("duplicate")));
        else {
          if(telegramOnlyRoute(event.getUsername())||(alternatives!=null&&alternatives.route(event.getUsername()))){event.setResult(PreLoginEvent.PreLoginComponentResult.forceOfflineMode());return;}
          var d=coordinator.decide(event.getUsername());
          event.setResult(d.premium()?PreLoginEvent.PreLoginComponentResult.forceOnlineMode():PreLoginEvent.PreLoginComponentResult.forceOfflineMode());
        }
      }catch(Exception e){event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("error")));logger.warn("Pre-login verification failed ({})",e.getClass().getSimpleName());}
      finally{c.resume();}});}catch(RejectedExecutionException e){event.setResult(PreLoginEvent.PreLoginComponentResult.denied(message("busy")));c.resume();}
    });
  }
  static boolean menuProtocolSupported(com.velocitypowered.api.network.ProtocolVersion version){return version!=null&&DialogForm.supports(version.getProtocol());}

  @Subscribe(order=PostOrder.LAST) public void profile(GameProfileRequestEvent event) {
    var p=activeNames.get(AccountStore.canonical(event.getUsername()));var s=p==null?null:sessions.get(p);
    if(event.isOnlineMode()&&(s==null||!s.state.isAuthenticated()))return;
    UUID id=s!=null&&s.state.isAuthenticated()&&s.account!=null?s.account.backendUuid():AccountStore.offlineUuid(event.getUsername());
    event.setGameProfile(event.getGameProfile().withId(id));
  }

  @Subscribe public void registerLimbo(LoginLimboRegisterEvent event) {
    Player player=event.getPlayer();
    var previousKickHandler = event.getOnKickCallback();
    event.setOnKickCallback(kick -> resumeAfterLobbyShutdown(kick)
        || previousKickHandler != null && previousKickHandler.apply(kick));
    if(player.isOnlineMode()&&probes!=null)probes.verified(probeKey(player.getUsername(),player));
    var requiresLinkedProof=new AtomicBoolean();
    // LimboFilter advances the login queue after a successful captcha.
    if(sendToFilter!=null&&!player.isOnlineMode())event.addOnJoinCallback(()->filter(player,requiresLinkedProof));
    event.addOnJoinCallback(()->start(player,requiresLinkedProof.get()));
  }
  private void filter(Player player,AtomicBoolean requiresLinkedProof) {
    if(!ready||!player.isActive()){player.disconnect(message("error"));return;}
    try {
      workers.execute(()->{
        try {
          if(!ready||!player.isActive())return;
          if(!config.challengeLinkedAccounts&&hasCaptchaLink(store,player.getUsername())){
            requiresLinkedProof.set(true);
            factory.passLoginLimbo(player);
          }else{
            sendToFilter.invoke(limboFilter,player);
          }
        }catch(Exception e){
          logger.warn("Unable to start anti-bot check ({})",e.getClass().getSimpleName());
          player.disconnect(message("error"));
        }
      });
    }catch(RejectedExecutionException e){player.disconnect(message("busy"));}
  }
  static boolean hasCaptchaLink(AccountStore store,String name) throws java.sql.SQLException {
    synchronized(store){
      if(store.telegram(name)!=null)return true;
      var link=store.alternative(name);
      return link!=null&&link.provider().equals("discord");
    }
  }
  private String probeKey(String name,InboundConnection connection){return AccountStore.canonical(name)+"/"+connection.getRemoteAddress().getAddress().getHostAddress();}
  private void start(Player player,boolean requiresLinkedProof) {
    if(!ready||!player.isActive()){player.disconnect(message("error"));return;}
    String name=AccountStore.canonical(player.getUsername());
    ConnectionSession s;
    synchronized(registryLock){
      if(!ready||!player.isActive()){player.disconnect(message("error"));return;}
      var lease=pendingLogins.acquire();if(lease==null){player.disconnect(message("busy"));return;}
      if(activeNames.putIfAbsent(name,player)!=null){lease.close();player.disconnect(message("duplicate"));return;}
      s=new ConnectionSession(player,new AuthSession(config.timeoutSeconds*1000L,System::currentTimeMillis));s.lease=lease;
      s.requiresLinkedProof=requiresLinkedProof;
      s.inputBudget=new PacketBudget(config.packetRate,config.packetBurst,System::nanoTime);
      s.nativeUi=config.dialogEnabled&&DialogForm.supports(player.getProtocolVersion().getProtocol());
      sessions.put(player,s);
    }
    if(!retainPublishedSession(s))return;
    s.timeout=proxy.getScheduler().buildTask(this,()->{if(!s.state.isAuthenticated())disconnect(s,"timeout");}).delay(config.timeoutSeconds,TimeUnit.SECONDS).schedule();
    if(!retainPublishedSession(s)){cancelTimeout(s);return;}
    execute(s,workers,()->{
      try{coordinator.validate(player.getUsername(),player.isOnlineMode(),player.getUniqueId());}
      catch(LoginCoordinator.PasswordSetupRequiredException e){disconnect(s,"premium-password-required");return;}
      if(s.requiresLinkedProof&&!hasCaptchaLink(store,name)){disconnect(s,"captcha-link-changed");return;}
      s.account=store.find(name);
      if(alternatives!=null&&alternatives.begin(s,null))return;
      if(beginTelegramOnly(s))return;
      if(!current(s))return;
      if(player.isOnlineMode()&&config.premiumEnabled&&store.premiumOptIn(name)!=null){
        primaryComplete(s,"premium");
      }else if(player.isOnlineMode()){
        s.premiumEnrollment=coordinator.enrollment(name);
        if(s.premiumEnrollment==null){disconnect(s,"identity");return;}
        lobby.spawnPlayer(player,new LimboHandler(this,s));
      }else if(!s.requiresLinkedProof&&restoreRememberedSession(s))return;
      else if(checkLockout(s))return;
      else if(needsRegistration(s)&&!config.registrationEnabled)disconnect(s,"registration-disabled");
      else lobby.spawnPlayer(player,new LimboHandler(this,s));
    });
  }
  boolean telegramOnlyRoute(String name) throws Exception {return config.telegramPasswordless&&store.telegram(name)!=null;}
  boolean beginTelegramOnly(ConnectionSession s) throws Exception {
    if(!config.telegramPasswordless)return false;
    synchronized(store){
      var link=store.telegram(s.player.getUsername());if(link==null)return false;
      s.account=store.find(s.player.getUsername());if(s.account==null){disconnect(s,"identity");return true;}
      s.factor=link;s.telegramOnly=true;s.awaitingFactor=true;s.loginMethod="telegram";
    }
    if(!current(s))return true;
    savedSessions.invalidate(s.player.getUsername());
    if(!attempt(s)){disconnect(s,"limit");return true;}
    lobby.spawnPlayer(s.player,new LimboHandler(this,s));return true;
  }
  private boolean restoreRememberedSession(ConnectionSession s) throws Exception {
    if(store.telegram(s.player.getUsername())!=null||store.alternative(s.player.getUsername())!=null){savedSessions.invalidate(s.player.getUsername());return false;}
    if(!config.sessionsEnabled||!savedSessions.matches(s.account,ip(s.player)))return false;
    boolean committed=store.commitAuthentication(s.account,null,()->{if(current(s)&&s.state.authenticate()){s.rememberedLogin=true;s.loginMethod="session";releasePending(s);cancelTimeout(s);s.pendingNotice="session-restored";enterLobby(s);}});
    if(!committed)disconnect(s,"identity");return true;
  }
  private String ip(Player player){return player.getRemoteAddress().getAddress().getHostAddress();}
  @Subscribe public void postConnect(ServerPostConnectEvent event){
    var s=sessions.get(event.getPlayer());if(s==null||!authenticated(s.player))return;
    if(s.player.getCurrentServer().map(connection -> connection.getServerInfo().getName().equals(config.destination)).orElse(false))s.lobbyChecks=0;
    String key=s.pendingNotice;s.pendingNotice=null;if(key!=null)send(s.player,key);
    var proof=s.rememberAfterConnect;s.rememberAfterConnect=null;
    if(sessionExcluded(s.player))savedSessions.invalidate(s.player.getUsername());
    synchronized(s){if(!s.historyLogged){s.historyLogged=true;auditAsync(s,"login_"+s.loginMethod);if(s.twoFactorVerified&&s.factor!=null&&bot!=null)bot.send(s.factor.chat(),config.botText("logged-in",telegramFields(s)),null,()->{});if(alternatives!=null&&s.twoFactorVerified&&s.alternative!=null)alternatives.notice(s);}}
    if(config.sessionsEnabled&&proof!=null&&!sessionExcluded(s.player)&&!s.twoFactorVerified)execute(s,()->{
      if(current(s)&&!sessionExcluded(s.player)&&store.telegram(s.player.getUsername())==null)store.commitAuthentication(proof,null,()->s.state.whileAuthenticated(()->{if(current(s)&&!sessionExcluded(s.player))savedSessions.remember(proof,ip(s.player));}));
    });
  }
  private boolean sessionExcluded(Player p){return (config.sessionsExcludeAdmins&&(p.hasPermission(config.resetPermission)||config.administratorNames.contains(p.getUsername())))||(!config.sessionsExcludePermission.isBlank()&&p.hasPermission(config.sessionsExcludePermission));}

  public boolean isAuthenticated(Player p){return authenticated(p);}
  boolean authenticated(Player p){var s=sessions.get(p);return ready&&s!=null&&s.state.isAuthenticated()&&p.isActive();}
  boolean current(ConnectionSession s){return ready&&sessions.get(s.player)==s&&s.player.isActive()&&s.state.active();}
  @Subscribe(order=PostOrder.LAST) public void gate(ServerPreConnectEvent event){
    var s=sessions.get(event.getPlayer());
    // Permissions are available here after LimboAPI finishes PermissionsSetupEvent.
    if(s!=null&&s.rememberedLogin&&sessionExcluded(s.player)){savedSessions.invalidate(s.player.getUsername());event.setResult(ServerPreConnectEvent.ServerResult.denied());disconnect(s,"session-needs-password");return;}
    if(!authenticated(event.getPlayer()))event.setResult(ServerPreConnectEvent.ServerResult.denied());
  }
  @Subscribe(order=PostOrder.LAST) public void initial(PlayerChooseInitialServerEvent event){
    if(!authenticated(event.getPlayer())){event.setInitialServer(null);event.getPlayer().disconnect(message("identity"));}
    else event.setInitialServer(proxy.getServer(config.destination).orElse(null));
  }
  @Subscribe(order=PostOrder.LAST) public void command(CommandExecuteEvent event){
    if(event.getCommandSource() instanceof Player p && !authenticated(p)) {
      event.setResult(CommandExecuteEvent.CommandResult.denied());input(p,"/"+event.getCommand().stripLeading());
    }
  }
  @Subscribe(order=PostOrder.LAST) public void chat(PlayerChatEvent event){if(!authenticated(event.getPlayer()))event.setResult(PlayerChatEvent.ChatResult.denied());}
  @Subscribe(order=PostOrder.LAST) public void pluginMessage(PluginMessageEvent event){if(event.getSource() instanceof Player p&&!authenticated(p))event.setResult(PluginMessageEvent.ForwardResult.handled());}
  @Subscribe public void disconnected(DisconnectEvent event){removeSession(event.getPlayer());}
  private void removeSession(Player player){
    ConnectionSession s;synchronized(registryLock){s=sessions.remove(player);if(s!=null)activeNames.remove(AccountStore.canonical(s.player.getUsername()),player);}
    if(s!=null){deletions.cancel(player);s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);}
  }
  boolean retainPublishedSession(ConnectionSession s){if(!current(s)){removeSession(s.player);return false;}return true;}
  private void releasePending(ConnectionSession s){if(s.lease!=null)s.lease.close();}

  void input(Player player,String text){
    var s=sessions.get(player);if(s==null||!current(s))return;
    if(s.state.isAuthenticated()){send(player,"success");return;}
    if(!allowInput(s))return;
    if(s.nativeUi){showDialog(s,"");return;}
    if(text.length()>300){send(player,"invalid");return;}
    String[] args=text.split(" ",-1);String command=args[0].toLowerCase(Locale.ROOT);
    if(s.awaitingFactor){prompt(s);return;}
    if(needsRegistration(s)&&!config.registrationEnabled){disconnect(s,"registration-disabled");return;}
    if(needsRegistration(s)&&config.isCommand(command,"register")&&args.length==2){
      if(!config.validNewPassword(args[1])){send(player,"invalid");return;}
      s.registration.stage(args[1]);send(player,"confirm-register");return;
    }
    if(needsRegistration(s)&&config.isCommand(command,"confirm")&&args.length==2){
      String password=s.registration.confirm(args[1]);if(password==null){send(player,"mismatch");return;}
      args=new String[]{"/"+config.primary("register"),password,password};command=args[0];
    }
    boolean register=config.isCommand(command,"register"),login=config.isCommand(command,"login");
    if((needsRegistration(s)&&!register)||(!needsRegistration(s)&&!login)||args.length!=(register?3:2)){prompt(s);return;}
    submitCredentials(s,register,args[1],register?args[2]:"");
  }
  private boolean needsRegistration(ConnectionSession s){return s.account==null||s.account.hash()==null;}
  private void submitCredentials(ConnectionSession s,boolean register,String password,String repeated){
    Player player=s.player;
    if(!current(s)||register!=needsRegistration(s))return;
    if(register&&!config.registrationEnabled){disconnect(s,"registration-disabled");return;}
    if(register?!config.validNewPassword(password):!Passwords.supported(password)){send(player,"invalid");return;}
    if(register&&!password.equals(repeated)){send(player,"mismatch");return;}
    if(s.limbo==null)return;
    if(!s.state.begin()){if(s.nativeUi)showDialog(s,config.message("busy"));return;}
    if(checkLockout(s)){s.state.end();return;}
    if(!attempt(s)){s.state.end();disconnect(s,"limit");return;}
    execute(s,()->{
      if(!current(s))return;
      if(register){String hash=Passwords.hash(password);synchronized(store){if(!current(s))return;s.account=store.registerPassword(player.getUsername(),hash);s.registration.clear();}}
      else if(!Passwords.verify(password,s.account.hash())){
        if(current(s))failedCredential(s,"password_failed","wrong");return;
      }
      if(s.premiumEnrollment!=null){
        synchronized(store){
          if(!current(s)||register||!coordinator.complete(s.premiumEnrollment,player.getUsername(),player.getUniqueId())){disconnect(s,"identity");return;}
          s.account=store.find(player.getUsername());s.premiumEnrollment=null;
        }
      }
      primaryComplete(s,"password");
    });
  }
  private void primaryComplete(ConnectionSession s,String method) throws Exception {
    if(!current(s))return;s.primaryVerified=true;s.primaryAt=System.nanoTime();s.loginMethod=method;
    if(alternatives!=null&&alternatives.begin(s,method))return;
    s.factor=store.telegram(s.player.getUsername());
    if(s.factor!=null){
      savedSessions.invalidate(s.player.getUsername());s.awaitingFactor=true;
      if(checkLockout(s))return;
      if(s.limbo==null)lobby.spawnPlayer(s.player,new LimboHandler(this,s));else {prompt(s);telegramSpawned(s);}
    }else if(!store.commitAuthentication(s.account,null,()->grant(s)))disconnect(s,"identity");
  }
  void grant(ConnectionSession s){
    if(s.requiresLinkedProof&&(!s.twoFactorVerified||s.factor==null&&!"discord".equals(s.socialProvider))){
      disconnect(s,"captcha-link-changed");return;
    }
    if(!current(s)||!s.state.authenticate())return;
    if(failureLockout!=null)failureLockout.succeeded(s.player.getUsername());
    if(config.sessionsEnabled&&s.loginMethod.equals("password")&&!s.twoFactorVerified)s.rememberAfterConnect=s.account;
    releasePending(s);cancelTimeout(s);
    if(s.limbo==null)s.pendingNotice="premium";
    else if(s.nativeUi)dialogs.clear(s.limbo);
    else send(s.player,"success");
    enterLobby(s);
  }
  private void enterLobby(ConnectionSession s) {
    var target = proxy.getServer(config.destination);
    if (target.isEmpty()) {
      disconnect(s, "destination");
      return;
    }
    checkLobby(s, target.get(), 1);
  }

  private boolean resumeAfterLobbyShutdown(KickedFromServerEvent event) {
    var s = sessions.get(event.getPlayer());
    if (s == null || !authenticated(s.player)
        || !event.getServer().getServerInfo().getName().equals(config.destination)) return false;
    var reason = event.getServerKickReason().orElse(null);
    boolean shutdown = reason instanceof TranslatableComponent message
        && message.key().equals("multiplayer.disconnect.server_shutdown");
    if (reason instanceof TextComponent message && message.children().isEmpty()) {
      shutdown = message.content().equals("Server closed") || message.content().equals("Server is restarting");
    }
    boolean interruptedHandoff = reason == null && s.lobbyChecks > 0
        && s.player.getCurrentServer().isEmpty();
    if ((!shutdown && !interruptedHandoff) || s.lobbyChecks >= LOBBY_CHECKS) return false;
    s.limbo = null;
    lobby.spawnPlayer(s.player, new LimboHandler(this, s));
    return true;
  }

  void resumeLobbyCheck(ConnectionSession s) {
    var target = proxy.getServer(config.destination);
    if (target.isEmpty()) {
      disconnect(s, "destination");
      return;
    }
    showLobbyWait(s);
    retryLobby(s, target.get(), s.lobbyChecks + 1);
  }

  private void checkLobby(ConnectionSession s, RegisteredServer target, int check) {
    if (!current(s) || !s.state.isAuthenticated()) return;
    s.lobbyChecks = check;
    probeLobby(target).whenComplete((status, error) -> {
      if (!current(s) || !s.state.isAuthenticated()) return;
      if (error == null) {
        var limbo = s.limbo;
        if (limbo == null) factory.passLoginLimbo(s.player);
        else limbo.disconnect(target);
        return;
      }
      if (check >= LOBBY_CHECKS) {
        disconnectText(s, message("lobby-unavailable"));
        return;
      }
      if (s.limbo == null) {
        lobby.spawnPlayer(s.player, new LimboHandler(this, s));
        return;
      }
      if (check == 1) showLobbyWait(s);
      retryLobby(s, target, check + 1);
    });
  }

  private synchronized CompletableFuture<?> probeLobby(RegisteredServer target) {
    long now = System.nanoTime();
    if (lobbyProbe == null || lobbyProbe.isDone() && now - lobbyProbeStarted >= TimeUnit.SECONDS.toNanos(1)) {
      lobbyProbeStarted = now;
      lobbyProbe = target.ping().orTimeout(2, TimeUnit.SECONDS);
    }
    return lobbyProbe;
  }

  private void retryLobby(ConnectionSession s, RegisteredServer target, int check) {
    proxy.getScheduler().buildTask(this, () -> checkLobby(s, target, check))
        .delay(LOBBY_RETRY_SECONDS, TimeUnit.SECONDS).schedule();
  }

  private void showLobbyWait(ConnectionSession s) {
    s.player.sendMessage(message("lobby-restarting"));
  }
  void prompt(ConnectionSession s){if(current(s)){if(s.nativeUi)showDialog(s,"");else if(s.socialProvider!=null&&s.awaitingFactor)alternatives.reply(s.player,s.socialProvider,"waiting",Map.of());else send(s.player,s.awaitingFactor?"2fa-prompt":needsRegistration(s)?"register":"login");}}
  private void showDialog(ConnectionSession s,String notice){
    if(!current(s)||s.state.isAuthenticated()||s.limbo==null)return;
    try{s.dialogNonce=UUID.randomUUID().toString();dialogs.show(s.limbo,s.awaitingFactor?DialogForm.createWaiting(config,s.player.getUsername(),remaining(s),notice,s.socialProvider==null?"Telegram":config.providerName(s.socialProvider)):DialogForm.create(config,needsRegistration(s),s.player.getUsername(),remaining(s),s.dialogNonce,notice));}
    catch(RuntimeException e){logger.warn("Unable to display native authentication dialog ({})",e.getClass().getSimpleName());disconnect(s,"error");}
  }
  void dialogAction(ConnectionSession s,Object packet){
    if(!current(s)||!s.nativeUi||s.state.isAuthenticated())return;
    if(!dialogs.isReply(packet)||!allowInput(s))return;
    if(s.awaitingFactor){prompt(s);return;}
    try{
      byte[] bytes=dialogs.payload(packet);if(bytes==null)return;
      if(s.dialogNonce==null)return; // A duplicate submit must not replace an in-flight verification.
      DialogForm.Submission submission;

      synchronized(s){submission=DialogForm.readSubmission(bytes,s.dialogNonce,needsRegistration(s));s.dialogNonce=null;}
      submitCredentials(s,needsRegistration(s),submission.password(),submission.repeated());
    }catch(java.io.IOException e){
      if(!s.dialogErrorLogged){s.dialogErrorLogged=true;logger.warn("Unable to parse native dialog reply for {} ({}); reopening form",s.player.getUsername(),e.getClass().getSimpleName());}
      showDialog(s,config.message("dialog-submit-error"));
    }
    catch(ReflectiveOperationException|IllegalArgumentException e){disconnect(s,"error");}
  }
  private boolean allowInput(ConnectionSession s){if(s.inputBudget==null||s.inputBudget.take())return true;disconnect(s,"input-flood");return false;}
  private boolean checkLockout(ConnectionSession s){
    if(!config.lockoutEnabled||failureLockout==null)return false;
    long left=failureLockout.blockedMillis(s.player.getUsername(),ip(s.player));if(left<=0)return false;
    if(!s.lockLogged){s.lockLogged=true;auditAsync(s,"blocked");}
    s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);
    s.player.disconnect(render(config.message("locked").replace("%lock_seconds%",Long.toString((left+999)/1000)),s.player.getUsername(),remaining(s)));return true;
  }
  private void failedCredential(ConnectionSession s,String event,String notice) throws Exception {
    audit(s,event);if(config.lockoutEnabled&&failureLockout!=null)failureLockout.failed(s.player.getUsername(),ip(s.player));
    if(checkLockout(s))return;
    send(s.player,notice);if(s.state.fail(config.maxAttempts))disconnect(s,"limit");
  }
  private void audit(ConnectionSession s,String event) throws Exception {synchronized(store){if(current(s)&&Objects.equals(s.account,store.find(s.player.getUsername())))store.audit(s.player.getUsername(),ip(s.player),event,System.currentTimeMillis());}}
  private void auditAsync(ConnectionSession s,String event){
    if(!config.historyEnabled||workers==null)return;
    String name=s.player.getUsername(),address=ip(s.player);var expected=s.account;
    try{workers.execute(()->{try{synchronized(store){if(current(s)&&Objects.equals(expected,store.find(name)))store.audit(name,address,event,System.currentTimeMillis());}}catch(Exception e){logger.warn("Unable to record authentication history ({})",e.getClass().getSimpleName());}});}
    catch(RejectedExecutionException e){logger.warn("Authentication history queue is full");}
  }
  private boolean canHistory(CommandSource source){return source instanceof ConsoleCommandSource||(source instanceof Player p&&authenticated(p)&&(p.hasPermission(config.historyPermission)||owner(p)));}
  private void history(SimpleCommand.Invocation i){
    if(!ready)return;
    if(!canHistory(i.source())){sendToSource(i.source(),message("no-permission"));return;}
    String[] args=i.arguments();int limit=10;
    if(args.length<1||args.length>2||!args[0].matches("[A-Za-z0-9_]{3,16}")){sendToSource(i.source(),message("history-usage"));return;}
    try{if(args.length==2)limit=Integer.parseInt(args[1]);if(limit<1||limit>50)throw new NumberFormatException();}catch(NumberFormatException e){sendToSource(i.source(),message("history-usage"));return;}
    final int count=limit;
    try{workers.execute(()->{try{
      if(!canHistory(i.source()))return;
      store.configureHistory(config.historyEnabled,TimeUnit.DAYS.toMillis(config.historyDays),config.historyMax,System.currentTimeMillis());
      var rows=store.history(args[0],count);if(!canHistory(i.source()))return;
      if(i.source() instanceof Player){
        Component text=formatFields(i.source(),rows.isEmpty()?"history-empty":"history-header",Map.of("%target%",args[0]));
        for(var row:rows)text=text.append(Component.newline()).append(formatFields(i.source(),"history-row",Map.of("%date%",java.time.format.DateTimeFormatter.ISO_INSTANT.format(java.time.Instant.ofEpochMilli(row.time())),"%ip%",row.ip(),"%event%",row.event())));
        sendToSource(i.source(),text);
      }else{
        replyFields(i.source(),rows.isEmpty()?"history-empty":"history-header",Map.of("%target%",args[0]));
        for(var row:rows)replyFields(i.source(),"history-row",Map.of("%date%",java.time.format.DateTimeFormatter.ISO_INSTANT.format(java.time.Instant.ofEpochMilli(row.time())),"%ip%",row.ip(),"%event%",row.event()));
      }
    }catch(Exception e){sendToSource(i.source(),message("error"));}});}catch(RejectedExecutionException e){sendToSource(i.source(),message("busy"));}
  }
  private boolean canEnroll(Player p){return authenticated(p)&&(!config.telegramRequirePermission||p.hasPermission(config.factorPermission)||p.hasPermission(config.resetPermission));}
  private boolean freshPrimary(ConnectionSession s){return s.primaryVerified&&!s.rememberedLogin&&System.nanoTime()-s.primaryAt<=TimeUnit.SECONDS.toNanos(config.factorFreshSeconds);}
  private boolean telegramAvailable(){return bot!=null&&bot.available();}
  private Map<String,String> telegramFields(ConnectionSession s){return Map.of("%player%",s.player.getUsername(),"%ip%",ip(s.player),"%date%",java.time.Instant.now().toString(),"%seconds%",Long.toString(s.awaitingFactor?Math.min(config.telegramConfirmSeconds,remaining(s)):config.telegramConfirmSeconds));}
  void telegramSpawned(ConnectionSession s){if(s.socialProvider!=null){if(alternatives!=null)alternatives.spawned(s);return;}if(s.awaitingFactor&&s.limbo!=null&&s.approvalToken==null)startTelegramApproval(s,"login",s.factor);}
  record TelegramApproval(AccountStore.Account account,AccountStore.TelegramLink link) {}
  TelegramApproval claimTelegramApproval(ConnectionSession s,String token){
    synchronized(s){
      if(token==null||!token.equals(s.approvalToken))return null;
      s.approvalToken=null;telegramTickets.cancelChallenge(token,s);if(s.telegramTimeout!=null)s.telegramTimeout.cancel();
      return new TelegramApproval(s.approvalAccount,s.approvalLink);
    }
  }
  private void startTelegramApproval(ConnectionSession s,String purpose,AccountStore.TelegramLink link){
    if(!current(s)||!telegramAvailable()||link==null){disconnect(s,"telegram-unavailable");return;}
    String token;
    synchronized(s){
      if(!current(s)||s.approvalToken!=null)return;
      token=telegramTickets.challenge(s,link.chat(),purpose,(purpose.equals("login")?Math.min(config.telegramConfirmSeconds,remaining(s)):config.telegramConfirmSeconds)*1000L);
      if(token==null){disconnect(s,"busy");return;}
      s.approvalToken=token;s.approvalLink=link;s.approvalAccount=s.account;
    }
    ScheduledTask timer=proxy.getScheduler().buildTask(this,()->{
      if(claimTelegramApproval(s,token)==null)return;
      if(purpose.equals("login"))disconnect(s,"telegram-expired");else if(authenticated(s.player))send(s.player,"telegram-expired");
    }).delay(config.telegramConfirmSeconds,TimeUnit.SECONDS).schedule();
    s.telegramTimeout=timer;if(!current(s)||!token.equals(s.approvalToken)){claimTelegramApproval(s,token);timer.cancel();return;}
    bot.send(link.chat(),config.botText(purpose,telegramFields(s)),TelegramBot.keyboard(token,config.botText("yes",Map.of()),config.botText("no",Map.of())),()->{
      if(claimTelegramApproval(s,token)!=null&&current(s))disconnect(s,"telegram-unavailable");
    });
  }
  void telegramUpdate(com.google.gson.JsonObject update){
    // Only private, non-bot senders are accepted. IDs, not mutable Telegram usernames, authorize actions.
    try{
      var obj=update.has("callback_query")?update.getAsJsonObject("callback_query"):update.has("message")?update.getAsJsonObject("message"):null;
      if(obj==null||!obj.has("from"))return;
      var from=obj.getAsJsonObject("from");long user=from.get("id").getAsLong();if(user<=0||(from.has("is_bot")&&from.get("is_bot").getAsBoolean()))return;
      var message=update.has("callback_query")?obj.getAsJsonObject("message"):obj;
      if(message==null||!message.has("chat"))return;var chat=message.getAsJsonObject("chat");
      if(!"private".equals(chat.get("type").getAsString())||chat.get("id").getAsLong()!=user||!telegramLimits.allow(Long.toString(user)))return;
      try{workers.execute(()->{try{handleTelegram(update,user);}catch(Exception e){logger.warn("Telegram action failed ({})",e.getClass().getSimpleName());}});}catch(RejectedExecutionException e){/* Fail closed; the user may press again while the ticket is valid. */}
    }catch(RuntimeException e){/* Ignore unsupported/malformed updates without logging their content. */}
  }
  private void handleTelegram(com.google.gson.JsonObject update,long user) throws Exception {
    if(!ready||bot==null)return;
    if(update.has("message")){
      var message=update.getAsJsonObject("message");String text=message.has("text")?message.get("text").getAsString():"";
      String token=LinkCode.parse(text);
      if(token!=null){
        var offer=telegramTickets.offer(token,user);var s=offer==null?null:offer.owner();
        if(s==null||!authenticated(s.player)||!canEnroll(s.player)||!freshPrimary(s)){bot.send(user,config.botText("invalid-link",Map.of()),null,()->{});return;}
        TelegramSetup setup=acceptTelegramOffer(s,token,offer);if(setup==null){bot.send(user,config.botText("invalid-link",Map.of()),null,()->{});return;}
        replyFields(s.player,"telegram-numeric-confirm",Map.of("%telegram_id%",Long.toString(user),"%confirm_nonce%",setup.confirmNonce()));
        bot.send(user,config.botText("numeric-link-pending",Map.of("%player%",s.player.getUsername(),"%telegram_id%",Long.toString(user))),null,()->{});
      }else bot.send(user,config.botText("numeric-help",Map.of("%command%",config.primary("twofactor"))),null,()->{});
      return;
    }
    var query=update.getAsJsonObject("callback_query");String id=query.get("id").getAsString();String data=query.has("data")?query.get("data").getAsString():"";
    if(!data.matches("[yn]:[A-Za-z0-9_-]{32}")){bot.acknowledge(id,config.botText("expired",Map.of()));return;}
    String token=data.substring(2);var challenge=telegramTickets.answer(token,user);
    if(challenge==null){bot.acknowledge(id,config.botText("expired",Map.of()));return;}
    var s=challenge.owner();var approval=claimTelegramApproval(s,token);
    if(!current(s)||approval==null){bot.acknowledge(id,config.botText("expired",Map.of()));return;}
    boolean approved=data.charAt(0)=='y';String purpose=challenge.purpose();
    bot.removeButtons(user,query.getAsJsonObject("message").get("message_id").getAsLong());
    if(!approved){
      if(purpose.equals("login")){audit(s,"telegram_denied");disconnect(s,"telegram-denied");}
      else send(s.player,"telegram-cancelled");
      bot.acknowledge(id,config.botText("denied",Map.of()));return;
    }
    boolean committed;
    synchronized(store){
      if(!current(s)){bot.acknowledge(id,config.botText("expired",Map.of()));return;}
      if(purpose.equals("login")){
        if(!s.awaitingFactor||(!s.primaryVerified&&!s.telegramOnly)){bot.acknowledge(id,config.botText("expired",Map.of()));return;}
        committed=store.commitAuthentication(approval.account(),approval.link(),()->{s.twoFactorVerified=true;s.awaitingFactor=false;if(!s.telegramOnly)s.loginMethod=s.loginMethod+"_2fa";grant(s);});
      }else {
        committed=authenticated(s.player)&&store.unlinkTelegram(approval.account(),approval.link());
        if(committed){savedSessions.invalidate(s.player.getUsername());s.rememberAfterConnect=null;audit(s,"2fa_disabled");send(s.player,"2fa-disabled");}
      }
    }
    if(!committed){disconnect(s,"identity");bot.acknowledge(id,config.botText("expired",Map.of()));return;}
    bot.acknowledge(id,config.botText("approved",Map.of()));
  }
  private void twoFactor(SimpleCommand.Invocation i){
    if(!ready)return;String[] args=i.arguments();
    if(args.length<1||args.length>2){sendToSource(i.source(),message("2fa-usage"));return;}
    String op=args[0].toLowerCase(Locale.ROOT);
    if(op.equals("reset")){
      if(!(i.source() instanceof ConsoleCommandSource)){sendToSource(i.source(),message("2fa-console-only"));return;}
      if(args.length!=2||!args[1].matches("[A-Za-z0-9_]{3,16}")){sendToSource(i.source(),message("2fa-usage"));return;}
      try{workers.execute(()->{try{
        synchronized(store){if(store.resetTelegram(args[1])){savedSessions.invalidate(args[1]);closeAccount(args[1],"2fa-reset-disconnect");store.audit(args[1],"console","2fa_reset",System.currentTimeMillis());}}
        replyFields(i.source(),"2fa-reset",Map.of("%target%",args[1]));
      }catch(Exception e){sendToSource(i.source(),message("error"));}});}catch(RejectedExecutionException e){sendToSource(i.source(),message("busy"));}return;
    }
    if(!(i.source() instanceof Player p)||!authenticated(p)){sendToSource(i.source(),message("2fa-usage"));return;}
    var s=sessions.get(p);if(s==null||!allowInput(s))return;
    if((args.length!=1&&!(op.equals("confirm")&&args.length==2))||!Set.of("link","confirm","disable","status").contains(op)){send(p,"2fa-usage");return;}
    if((op.equals("link")||op.equals("confirm"))&&(!canEnroll(p)||!freshPrimary(s))){send(p,canEnroll(p)?"2fa-fresh":"no-permission");return;}
    if((op.equals("link")||op.equals("confirm"))&&!config.enrollmentEnabled){send(p,"2fa-enrollment-disabled");return;}
    if(!op.equals("status")&&!telegramAvailable()){send(p,"telegram-unavailable");return;}
    if(!s.changing.compareAndSet(false,true))return;
    execute(s,()->{try{
      if(!authenticated(p))return;if(store.alternative(p.getUsername())!=null){send(p,"social-other");return;}var link=store.telegram(p.getUsername());
      if(op.equals("status")){send(p,link==null?"2fa-status-off":"2fa-status-on");return;}
      if(op.equals("disable")){if(link==null){send(p,"2fa-status-off");return;}startTelegramApproval(s,"disable",link);send(p,"telegram-disable-pending");return;}
      if(!canEnroll(p)||!freshPrimary(s)){send(p,"no-permission");return;}
      if(link!=null){send(p,"2fa-status-on");return;}
      if(op.equals("link")){
        String token;
        synchronized(s){if(!current(s)||!canEnroll(p)||!freshPrimary(s))return;token=telegramTickets.link(s,config.enrollmentSeconds*1000L);if(token==null){send(p,"busy");return;}
          s.linkToken=token;s.linkConfirmNonce=UUID.randomUUID().toString();s.setupAccount=s.account;s.telegramSetup=new TelegramSetup(token,s.linkConfirmNonce,s.account,telegramTickets.linkGeneration(token,s),0);}
        replyFields(p,"telegram-numeric-link",Map.of("%code%",token,"%bot%",bot.username(),"%link%","https://t.me/"+bot.username()+"?start="+token,"%setup_seconds%",Integer.toString(config.enrollmentSeconds)));return;
      }
      var setup=s.telegramSetup;
      if(setup==null||args.length!=2||!Objects.equals(args[1],setup.confirmNonce())){send(p,"2fa-expired");return;}
      long chat=telegramTickets.finishLink(setup.code(),s,setup.generation(),setup.user());
      if(chat==0){send(p,"2fa-expired");return;}
      synchronized(store){if(!current(s)||!canEnroll(p)||!freshPrimary(s)||s.telegramSetup!=setup||!store.bindTelegram(setup.account(),chat)){disconnect(s,"identity");return;}savedSessions.invalidate(p.getUsername());s.rememberAfterConnect=null;s.clearSetup();}
      audit(s,"2fa_enabled");send(p,"2fa-enabled");bot.send(chat,config.botText("linked",Map.of("%player%",p.getUsername())),null,()->{});
    }finally{s.changing.set(false);}});
  }
  private void replyFields(CommandSource source,String key,Map<String,String> fields){
    if(source instanceof Player p){
      if(key.equals("telegram-numeric-link")){showLinkDialog(p,"Telegram",fields.get("%code%"),fields.get("%link%"));return;}
      if(key.equals("telegram-numeric-confirm")){showLinkConfirmation(p,"Telegram",fields.get("%telegram_id%"),config.primary("twofactor"),fields.get("%confirm_nonce%"));return;}
    }
    sendToSource(source,formatFields(source,key,fields));
  }
  private Component formatFields(CommandSource source,String key,Map<String,String> fields){String text=config.message(key);for(var f:fields.entrySet())text=text.replace(f.getKey(),f.getValue());return render(text,source instanceof Player p?p.getUsername():"Console",0);}
  void sendToSource(CommandSource source,Component text){
    if(source instanceof Player p){var s=sessions.get(p);if(s==null||!current(s))return;if(!authenticated(p)){showDialog(s,LegacyComponentSerializer.legacyAmpersand().serialize(text));return;}showEnrollmentDialog(p,()->DialogForm.createMessage(config,text));}
    else source.sendMessage(text);
  }
  void showLinkDialog(Player p,String provider,String code,String url){showEnrollmentDialog(p,()->DialogForm.createLink(config,provider,code,url));}
  void showLinkConfirmation(Player p,String provider,String user,String command,String nonce){showEnrollmentDialog(p,()->DialogForm.createLinkConfirmation(config,provider,user,command,nonce));}
  private void showEnrollmentDialog(Player p,java.util.function.Supplier<net.kyori.adventure.nbt.CompoundBinaryTag> form){
    var s=sessions.get(p);if(dialogs==null||s==null||!s.nativeUi||!authenticated(p))return;
    try{dialogs.show(p,form.get(),reason->{logger.warn("Menu send failed ({})",reason);if(current(s))disconnect(s,"menu-error");});}catch(RuntimeException e){logger.warn("Menu unavailable ({})",e.getClass().getSimpleName());if(current(s))disconnect(s,"menu-error");}
  }
  static Component clickableTelegramLink(Component message,String label,String url){
    return message.replaceText(b->b.matchLiteral(label).replacement(Component.text(label)
        .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(url))
        .decorate(net.kyori.adventure.text.format.TextDecoration.UNDERLINED)));
  }
  static Component telegramCopyButton(Component label,Component hint,String code){
    return label.clickEvent(net.kyori.adventure.text.event.ClickEvent.copyToClipboard(code))
        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(hint));
  }
  static Component linkConfirmButton(Component label,Component hint,String command,String nonce){
    return label.clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/"+command+" confirm "+nonce)).hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(hint));
  }
  record TelegramSetup(String code,String confirmNonce,AccountStore.Account account,String generation,long user) {}
  TelegramSetup setupForCode(ConnectionSession s,String code){var setup=s.telegramSetup;return setup!=null&&setup.code().equals(code)?setup:null;}
  TelegramSetup acceptTelegramOffer(ConnectionSession s,String code,TelegramTickets.Offer<ConnectionSession> offer){
    synchronized(s){var original=setupForCode(s,code);if(offer==null||offer.owner()!=s||original==null||!original.generation().equals(offer.generation())||!current(s))return null;
      var accepted=new TelegramSetup(original.code(),original.confirmNonce(),original.account(),original.generation(),offer.user());s.telegramSetup=accepted;return accepted;}
  }
  boolean attempt(ConnectionSession s){return accountLimits.allow(AccountStore.canonical(s.player.getUsername()))&&ipLimits.allow(s.player.getRemoteAddress().getAddress().getHostAddress());}
  void execute(ConnectionSession s,CheckedRunnable task){
    execute(s,workers,task);
  }
  private void execute(ConnectionSession s,ThreadPoolExecutor pool,CheckedRunnable task){
    try{pool.execute(()->{try{if(current(s))task.run();}catch(Exception e){logger.warn("Authentication operation failed ({})",e.getClass().getSimpleName());disconnect(s,"error");}finally{s.state.end();}});}
    catch(RejectedExecutionException e){s.state.end();disconnect(s,"busy");}
  }
  private void changePassword(Player p,String[] args){
    var s=sessions.get(p);if(!authenticated(p)||s==null||s.account==null)return;
    if(!config.changeEnabled){send(p,"change-disabled");return;}
    if(args.length!=3&&args.length!=1){send(p,"change-usage");return;}
    if(!Passwords.supported(args[0])||(args.length==3&&!config.validNewPassword(args[1]))){send(p,"invalid");return;}
    if(args.length==3&&!args[1].equals(args[2])){send(p,"mismatch");return;}
    // Separate atomic guard because authenticated sessions deliberately cannot begin a login job.
    if(!s.changing.compareAndSet(false,true))return;
    if(!attempt(s)){s.changing.set(false);send(p,"limit");return;}
    execute(s,()->{try{
      var a=store.find(p.getUsername());if(a==null)return;
      if(checkLockout(s))return;
      if(!Passwords.verify(args[0],a.hash())){failedCredential(s,"password_failed","wrong");return;}
      if(args.length==1){if(current(s)){s.changeExpectedHash=a.hash();s.changeDeadline=System.currentTimeMillis()+config.changeTimeout*1000L;s.newPassword.clear();send(p,"new-password");}return;}
      String hash=Passwords.hash(args[1]);if(!current(s))return;
      synchronized(store){if(current(s)&&a.equals(s.account)&&a.equals(store.find(p.getUsername()))&&store.changePassword(p.getUsername(),a.hash(),hash)){savedSessions.invalidate(p.getUsername());s.account=store.find(p.getUsername());send(p,"changed");}
      else disconnect(s,"error");}
    }finally{s.changing.set(false);}});
  }
  private void confirmPasswordChange(Player p,String[] args,boolean confirm){
    var s=sessions.get(p);if(s==null||!authenticated(p))return;
    if(!config.changeEnabled){send(p,"change-disabled");return;}
    if(s.changeExpectedHash==null||System.currentTimeMillis()>=s.changeDeadline){s.clearChange();send(p,"change-usage");return;}
    if(args.length!=1||!config.validNewPassword(args[0])){send(p,"invalid");return;}
    if(!confirm){s.newPassword.stage(args[0]);send(p,"confirm-password");return;}
    String password=s.newPassword.confirm(args[0]);if(password==null){send(p,"mismatch");return;}
    if(!s.changing.compareAndSet(false,true))return;
    if(!attempt(s)){s.changing.set(false);send(p,"limit");return;}
    String expected=s.changeExpectedHash;s.clearChange();
    execute(s,()->{try{
      String hash=Passwords.hash(password);if(!current(s))return;
      synchronized(store){if(current(s)&&s.account.equals(store.find(p.getUsername()))&&store.changePassword(p.getUsername(),expected,hash)){savedSessions.invalidate(p.getUsername());s.account=store.find(p.getUsername());send(p,"changed");}
      else disconnect(s,"identity");}
    }finally{s.changing.set(false);}});
  }
  private boolean owner(CommandSource source){return source instanceof Player p&&ready&&authenticated(p)&&config.administratorNames.contains(p.getUsername());}
  boolean canReset(CommandSource source){return (AdminAccess.canReset(source,config)||config!=null&&config.resetPlayers&&owner(source))&&(!(source instanceof Player p)||authenticated(p));}
  private void reset(SimpleCommand.Invocation invocation){
    if(!ready)return;
    if(!canReset(invocation.source())){sendToSource(invocation.source(),message("no-permission"));return;}
    String[] args=invocation.arguments();
    if(args.length!=1||!args[0].matches("[A-Za-z0-9_]{3,16}")){sendToSource(invocation.source(),message("reset-usage"));return;}
    try{workers.execute(()->{try{
      if(!canReset(invocation.source()))return;
      var a=store.find(args[0]);if(a==null){sendToSource(invocation.source(),message("reset-not-found"));return;}
      String temporary=UUID.randomUUID().toString();String hash=Passwords.hash(temporary);
      if(!canReset(invocation.source()))return;
      boolean reset=store.resetPassword(args[0],hash,true,()->{coordinator.cancel(args[0]);savedSessions.invalidate(args[0]);Player online=activeNames.get(AccountStore.canonical(args[0]));if(online!=null){var s=sessions.get(online);if(s!=null)disconnect(s,"changed");}});
      if(reset)sendToSource(invocation.source(),render(config.message("reset-success").replace("%target%",args[0]).replace("%password%",temporary),invocation.source() instanceof Player p?p.getUsername():"Console",0));
      else sendToSource(invocation.source(),message("reset-not-found"));
    }catch(Exception e){sendToSource(invocation.source(),message("error"));}});}catch(RejectedExecutionException e){sendToSource(invocation.source(),message("busy"));}
  }
  private void premium(SimpleCommand.Invocation i){
    if(!ready||!(i.source() instanceof Player p)||!authenticated(p))return;
    var s=sessions.get(p);if(!allowInput(s))return;String op=i.arguments().length==0?"status":i.arguments()[0].toLowerCase(Locale.ROOT);
    if(i.arguments().length>1||!Set.of("status","enable","disable").contains(op)){send(p,"premium-usage");return;}
    execute(s,lookupWorkers,()->{
      if(!authenticated(p))return;
      if(op.equals("status")){send(p,!config.premiumEnabled?"premium-disabled":store.premiumOptIn(p.getUsername())==null?"premium-off":"premium-on");return;}
      // Changing the login method requires a recent password, not an IP or bot-only login.
      if(!freshPrimary(s)||!(s.loginMethod.equals("password")||op.equals("disable")&&s.loginMethod.equals("premium"))){send(p,"premium-fresh");return;}
      if(op.equals("disable")){synchronized(store){if(!current(s)||!s.account.equals(store.find(p.getUsername())))return;store.disablePremium(p.getUsername());coordinator.cancel(p.getUsername());savedSessions.invalidate(p.getUsername());s.rememberAfterConnect=null;}send(p,"premium-off");return;}
      if(!config.premiumEnabled){send(p,"premium-disabled");return;}
      if(!config.premiumEnrollmentEnabled){send(p,"premium-enrollment-disabled");return;}
      if(coordinator.request(s.account,config.premiumEnrollmentSeconds,config.maxPending,()->authenticated(p)&&current(s)&&freshPrimary(s)&&s.loginMethod.equals("password"))){
        // Verification is completed on the next genuine online session AND requires the password again.
        disconnectText(s,render(config.message("premium-reconnect").replace("%seconds%",Integer.toString(config.premiumEnrollmentSeconds)),p.getUsername(),0));
      }else send(p,"premium-unavailable");
    });
  }
  private boolean canDelete(CommandSource source){return ready&&(source instanceof ConsoleCommandSource||source instanceof Player p&&authenticated(p)&&(p.hasPermission(config.deletePermission)||owner(p)));}
  private void delete(SimpleCommand.Invocation i){
    if(!ready)return;
    if(!canDelete(i.source())){sendToSource(i.source(),message("no-permission"));return;}
    String[] args=i.arguments();
    if(args.length!=1&&!(args.length==2&&args[0].equalsIgnoreCase("confirm"))){sendToSource(i.source(),message("delete-usage"));return;}
    try{workers.execute(()->{try{
      if(!canDelete(i.source()))return;
      if(args.length==2){
        var expected=deletions.consume(i.source(),args[1]);if(expected==null){sendToSource(i.source(),message("delete-expired"));return;}
        synchronized(store){
          if(!canDelete(i.source()))return;
          boolean deleted=store.deleteAccount(expected,()->{coordinator.cancel(expected.name());savedSessions.invalidate(expected.name());closeAccount(expected.name(),"account-deleted");});
          sendToSource(i.source(),message(deleted?"delete-success":"delete-expired"));
        }
      }else{
        if(!args[0].matches("[A-Za-z0-9_]{3,16}")){sendToSource(i.source(),message("delete-usage"));return;}
        var expected=store.find(args[0]);if(expected==null){sendToSource(i.source(),message("reset-not-found"));return;}
        String token=deletions.issue(i.source(),expected,config.deleteConfirmSeconds);if(token==null){sendToSource(i.source(),message("busy"));return;}
        String text=config.message("delete-confirm").replace("%target%",expected.name()).replace("%seconds%",Integer.toString(config.deleteConfirmSeconds));
        if(i.source() instanceof Player p)showEnrollmentDialog(p,()->DialogForm.createCommandConfirmation(config,text,"/"+config.primary("delete")+" confirm "+token));
        else sendToSource(i.source(),Component.text(text+" /"+config.primary("delete")+" confirm "+token));
      }
    }catch(Exception e){sendToSource(i.source(),message("error"));logger.warn("Account deletion failed ({})",e.getClass().getSimpleName());}});}catch(RejectedExecutionException e){sendToSource(i.source(),message("busy"));}
  }
  Component message(String key){return config==null?Component.text("HybridAuth unavailable / Вход недоступен"):render(config.message(key),"",0);}
  private Component render(String text,String name,long remaining){return LegacyComponentSerializer.legacyAmpersand().deserialize(config.render(text,name,remaining));}
  long remaining(ConnectionSession s){return Math.max(0,(config.timeoutSeconds*1000L-(System.currentTimeMillis()-s.started)+999)/1000);}
  private void send(Player player,String key){var s=sessions.get(player);if(s==null)return;if(s.state.isAuthenticated()&&Set.of("success","premium","session-restored").contains(key))return;String text=config.message(key);if(!text.isEmpty())sendToSource(player,render(text,player.getUsername(),remaining(s)));}
  Config settings(){return config;}
  void display(ConnectionSession s){
    if(!current(s)||s.state.isAuthenticated())return;
    prompt(s);
  }
  void publishDisplay(ConnectionSession s,ScheduledTask task){s.display=task;if(!current(s)||s.state.isAuthenticated())task.cancel();}
  private void cancelDisplay(ConnectionSession s){if(s.display!=null)s.display.cancel();}
  void limboClosed(ConnectionSession s){if(!s.state.isAuthenticated()){s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);}}
  void disconnect(ConnectionSession s,String reason){s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);s.player.disconnect(render(config.message(reason),s.player.getUsername(),remaining(s)));}
  private void cancelTelegram(ConnectionSession s){synchronized(s){if(alternatives!=null)alternatives.cancel(s);if(telegramTickets!=null)telegramTickets.cancel(s);if(s.telegramTimeout!=null)s.telegramTimeout.cancel();s.approvalToken=null;}}
  private void cancelTimeout(ConnectionSession s){if(s.timeout!=null)s.timeout.cancel();cancelDisplay(s);}
  @Subscribe public void reload(ProxyReloadEvent event){try{ProxySafety.requireSafeLogging(proxy.getConfiguration());}catch(Exception e){ready=false;proxy.shutdown(message("unsafe-config"));}}
  @Subscribe public void shutdown(ProxyShutdownEvent event){
    ready=false;List<ConnectionSession> all;synchronized(registryLock){all=List.copyOf(sessions.values());sessions.clear();activeNames.clear();}
    all.forEach(s->{s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);s.player.disconnect(message("error"));});
    if(alternatives!=null)alternatives.close();if(bot!=null)bot.close();if(telegramTickets!=null)telegramTickets.clear();
    if(lookupWorkers!=null)lookupWorkers.shutdownNow();
    if(workers!=null){workers.shutdownNow();try{workers.awaitTermination(5,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
    if(premiumLookup!=null)premiumLookup.close();
    if(probes!=null)probes.clear();
    if(savedSessions!=null)savedSessions.clear();
    if(lobby!=null)lobby.dispose();if(store!=null)try{store.close();}catch(Exception e){logger.warn("Failed to close account storage");}
  }
  void socialWarning(String text){logger.warn(text);}
  void forget(String name){savedSessions.invalidate(name);}
  ConnectionSession session(Player p){return sessions.get(p);}
  boolean socialInput(ConnectionSession s){return allowInput(s);}
  void socialWork(Runnable task){if(!ready)return;try{workers.execute(task);}catch(RejectedExecutionException e){logger.warn("Social authentication worker queue full");}}
  ScheduledTask socialTimer(Runnable task,int seconds){return proxy.getScheduler().buildTask(this,task).delay(seconds,TimeUnit.SECONDS).schedule();}
  void socialSpawn(ConnectionSession s){if(s.limbo==null)lobby.spawnPlayer(s.player,new LimboHandler(this,s));else{prompt(s);telegramSpawned(s);}}
  void socialAudit(ConnectionSession s,String event) throws Exception {audit(s,event);}
  void closeAccount(String name,String reason){Player player=activeNames.get(AccountStore.canonical(name));var s=player==null?null:sessions.get(player);if(s!=null)disconnect(s,reason);}
  void disconnectText(ConnectionSession s,Component text){s.state.close();s.clearSecrets();cancelTimeout(s);releasePending(s);cancelTelegram(s);s.player.disconnect(text);}
  @FunctionalInterface interface CheckedRunnable{void run() throws Exception;}
  static final class ConnectionSession {
    final Player player;final AuthSession state;volatile AccountStore.Account account;volatile LimboPlayer limbo;volatile ScheduledTask timeout;
    volatile int lobbyChecks;
    volatile LoginCoordinator.Enrollment premiumEnrollment;
    volatile PendingLogins.Lease lease;volatile PacketBudget inputBudget;
    volatile String pendingNotice;
    volatile boolean rememberedLogin;
    boolean requiresLinkedProof;
    volatile boolean primaryVerified,awaitingFactor,twoFactorVerified,telegramOnly,historyLogged,lockLogged;
    volatile String socialProvider;volatile AccountStore.AlternativeLink alternative;
    volatile long primaryAt;volatile String loginMethod="password";volatile AccountStore.TelegramLink factor;
    volatile String linkToken,linkConfirmNonce,approvalToken;volatile AccountStore.Account setupAccount,approvalAccount;volatile AccountStore.TelegramLink approvalLink;volatile ScheduledTask telegramTimeout;
    volatile TelegramSetup telegramSetup;
    volatile AccountStore.Account rememberAfterConnect;
    final long started=System.currentTimeMillis();volatile ScheduledTask display;volatile long lastReminder=-1;
    volatile boolean nativeUi;volatile String dialogNonce;
    volatile boolean dialogErrorLogged;
    final java.util.concurrent.atomic.AtomicBoolean changing=new java.util.concurrent.atomic.AtomicBoolean();
    final PasswordConfirmation registration=new PasswordConfirmation(),newPassword=new PasswordConfirmation();
    volatile String changeExpectedHash;volatile long changeDeadline;
    void clearChange(){changeExpectedHash=null;changeDeadline=0;newPassword.clear();}
    synchronized void clearSetup(){telegramSetup=null;linkToken=null;linkConfirmNonce=null;setupAccount=null;}
    void clearSecrets(){premiumEnrollment=null;dialogNonce=null;rememberAfterConnect=null;registration.clear();clearChange();clearSetup();}
    ConnectionSession(Player player,AuthSession state){this.player=player;this.state=state;}
  }
}





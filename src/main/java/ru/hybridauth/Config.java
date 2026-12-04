package ru.hybridauth;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.elytrium.limboapi.api.chunk.Dimension;

final class Config {
  private final Properties values=new Properties();
  private final boolean english;
  private final Properties translations = new Properties();
  private final Map<String, String> commandPlaceholders;
  final Set<String> administratorNames;
  private final Map<String,List<String>> commands=new LinkedHashMap<>();
  static final List<String> COMMANDS=List.of("register","login","confirm","changepassword","newpassword","confirmpassword","reset","logout","twofactor","history","discord","vk","premium","delete");
  record SocialSettings(boolean enabled,boolean passwordless,boolean enrollment,boolean requirePermission,String permission,String token,long groupId,String apiVersion,int linkSeconds,int confirmSeconds,int freshSeconds,int capacity){@Override public String toString(){return "SocialSettings[credentials redacted]";}}
  private final Map<String,SocialSettings> socialSettings=new HashMap<>();
  final int linkGuessRate,linkGuessBurst;
  final boolean lockoutEnabled,historyEnabled,enrollmentEnabled;
  final int lockoutFailures,lockoutWindow,lockoutSeconds,historyDays,historyMax,enrollmentSeconds,factorFreshSeconds;
  final String historyPermission,factorPermission;
  final boolean telegramEnabled,telegramRequirePermission,telegramPasswordless;final String telegramToken;final int telegramQueue,telegramConfirmSeconds;
  final String destination,resetPermission,lobbyName,deletePermission;
  final int premiumEnrollmentSeconds,deleteConfirmSeconds;
  final boolean dialogEnabled;
  final boolean limboFilterEnabled, challengeLinkedAccounts, premiumEnrollmentEnabled;
  final boolean failedProbeFallback;
  final int fallbackSeconds;
  final int dialogWidth;
  final int maxPending,packetRate,packetBurst,profileWorkers,profileQueue,profileTimeout,profileCacheSeconds,profileCacheSize,correctionRate;
  final boolean sessionsEnabled;final int sessionSeconds,sessionCapacity;
  final boolean sessionsExcludeAdmins;final String sessionsExcludePermission;
  final boolean premiumEnabled,registrationEnabled,changeEnabled,resetPlayers,reminderEnabled,actionbarEnabled,titleEnabled,freeze;
  final int timeoutSeconds,maxAttempts,workers,queueSize,rateWindowSeconds,rateAccount,rateIp,
      connectionRate,connectionWindow,limiterSize,passwordMin,passwordMax,changeTimeout,reminderSeconds,worldTime,viewDistance;
  final double spawnX,spawnY,spawnZ;final float spawnYaw,spawnPitch;
  final Dimension dimension;

  Config(Path directory) throws IOException {
    Files.createDirectories(directory);Path file=directory.resolve("config.properties");
    Properties defaults=new Properties();
    try(var in=Config.class.getResourceAsStream("/config.properties")) {
      if(in==null)throw new IOException("Missing bundled configuration");
      defaults.load(new InputStreamReader(in,StandardCharsets.UTF_8));
    }
    if(!Files.exists(file))try(var in=Config.class.getResourceAsStream("/config.properties")){Files.copy(Objects.requireNonNull(in),file);}
    Properties existing=new Properties();try(var reader=Files.newBufferedReader(file,StandardCharsets.UTF_8)){existing.load(reader);}
    values.putAll(defaults);values.putAll(existing);
    String language = get("language").strip().toLowerCase(Locale.ROOT);
    if (!language.equals("ru") && !language.equals("en")) {
      throw new IOException("Use language=ru or language=en");
    }
    english = language.equals("en");
    if (english) {
      try (var in = Config.class.getResourceAsStream("/messages-en.properties")) {
        if (in == null) throw new IOException("Missing English messages");
        translations.load(new InputStreamReader(in, StandardCharsets.UTF_8));
      }
    }
    administratorNames=Set.copyOf(Arrays.stream(values.getProperty("admin.names","").split(",")).map(String::trim).filter(s->!s.isEmpty()).toList());
    if(administratorNames.stream().anyMatch(s->!s.matches("[A-Za-z0-9_]{3,16}")))throw new IOException("Invalid admin.names");
    var missing=defaults.stringPropertyNames().stream().filter(k->!existing.containsKey(k)).sorted().toList();
    if(!missing.isEmpty()) {
      StringBuilder append=new StringBuilder("\n# Новые настройки HybridAuth (добавлены автоматически)\n");
      for(String key:missing)append.append(key).append('=').append(defaults.getProperty(key).replace("\\","\\\\").replace("\n","\\n").replace("\r","\\r")).append('\n');
      Files.writeString(file,append,StandardCharsets.UTF_8,StandardOpenOption.APPEND);
    }
    deletePermission=get("admin.delete-permission");premiumEnrollmentSeconds=number("premium.enrollment-seconds",30,600);deleteConfirmSeconds=number("admin.delete-confirm-seconds",10,300);
    if(deletePermission.isBlank())throw new IOException("Empty admin.delete-permission");
    destination=get("destination");resetPermission=get("admin.reset-permission");lobbyName=localized("lobby.name","Авторизация");
    if(destination.isBlank()||resetPermission.isBlank())throw new IOException("Empty destination or admin.reset-permission");
    premiumEnabled=bool("premium.enabled");registrationEnabled=bool("registration.enabled");changeEnabled=bool("password-change.enabled");resetPlayers=bool("admin.player-reset-enabled");
    limboFilterEnabled=bool("limbofilter.enabled");
    challengeLinkedAccounts=bool("limbofilter.challenge-linked");
    premiumEnrollmentEnabled=bool("premium.enrollment-enabled");
    // Native menus are mandatory. Keep old properties files compatible even if
    // an earlier release had dialog.enabled=false; never restore chat login.
    dialogEnabled=true;dialogWidth=number("dialog.width",100,500);
    failedProbeFallback=bool("premium.failed-probe-fallback");fallbackSeconds=number("premium.fallback-seconds",10,3600);
    maxPending=number("security.max-pending-logins",1,10000);packetRate=number("security.input-per-second",1,100);packetBurst=number("security.input-burst",1,500);
    sessionsEnabled=bool("sessions.enabled");sessionSeconds=number("sessions.duration-seconds",1,604800);sessionCapacity=number("sessions.max-entries",1,100000);
    sessionsExcludeAdmins=bool("sessions.exclude-admins");sessionsExcludePermission=get("sessions.exclude-permission");
    lockoutEnabled=bool("lockout.enabled");lockoutFailures=number("lockout.failures",1,100);lockoutWindow=number("lockout.window-seconds",1,86400);lockoutSeconds=number("lockout.duration-seconds",1,86400);
    historyEnabled=bool("history.enabled");historyDays=number("history.retention-days",1,3650);historyMax=number("history.max-rows",100,1000000);historyPermission=get("history.permission");
    enrollmentEnabled=bool("telegram.enrollment-enabled");factorPermission=get("telegram.permission");enrollmentSeconds=number("telegram.link-timeout-seconds",30,900);factorFreshSeconds=number("telegram.fresh-auth-seconds",30,900);
    telegramEnabled=bool("telegram.enabled");telegramRequirePermission=bool("telegram.require-permission");telegramQueue=number("telegram.queue-size",8,1024);telegramConfirmSeconds=number("telegram.confirm-timeout-seconds",10,300);
    telegramPasswordless=bool("telegram.passwordless");
    linkGuessRate=number("link-code.guesses-per-second",1,100);linkGuessBurst=number("link-code.guess-burst",1,1000);
    String env=System.getenv("HYBRIDAUTH_TELEGRAM_TOKEN");telegramToken=env==null||env.isBlank()?get("telegram.token").strip():env.strip();
    if(telegramEnabled&&!telegramToken.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,200}"))throw new IOException("Set HYBRIDAUTH_TELEGRAM_TOKEN or telegram.token before enabling Telegram");
    if(historyPermission.isBlank()||factorPermission.isBlank())throw new IOException("Empty security permission");
    for(String provider:List.of("discord","vk")){
      boolean enabled=bool(provider+".enabled");String credential=System.getenv("HYBRIDAUTH_"+provider.toUpperCase(Locale.ROOT)+"_TOKEN");if(credential==null||credential.isBlank())credential=get(provider+".token").strip();
      String group=get(provider+".group-id");long groupId=0;try{if(!group.isBlank())groupId=Long.parseLong(group);}catch(NumberFormatException e){throw new IOException("Invalid social group ID");}
      String permission=get(provider+".permission"),version=get(provider+".api-version");
      if(permission.isBlank()||!version.matches("5\\.[0-9]{1,4}")||(enabled&&(credential.isBlank()||(provider.equals("vk")&&groupId<=0))))throw new IOException("Configure "+provider+" token/group/permission before enabling");
      socialSettings.put(provider,new SocialSettings(enabled,bool(provider+".passwordless"),bool(provider+".enrollment-enabled"),bool(provider+".require-permission"),permission,credential,groupId,version,number(provider+".link-timeout-seconds",30,900),number(provider+".confirm-timeout-seconds",10,300),number(provider+".fresh-auth-seconds",30,900),number(provider+".queue-size",8,1024)));
    }
    profileWorkers=number("profile.workers",1,16);profileQueue=number("profile.queue-size",1,1024);profileTimeout=number("profile.timeout-ms",100,10000);
    profileCacheSeconds=number("profile.cache-seconds",0,3600);profileCacheSize=number("profile.cache-max-entries",100,100000);correctionRate=number("lobby.corrections-per-second",1,20);
    reminderEnabled=bool("display.reminder-enabled");actionbarEnabled=bool("display.actionbar-enabled");titleEnabled=bool("display.title-enabled");freeze=bool("lobby.freeze-player");
    timeoutSeconds=number("timeout-seconds",5,3600);maxAttempts=number("max-attempts",1,100);
    workers=number("workers",1,32);queueSize=number("queue-size",1,4096);
    rateWindowSeconds=number("rate-window-seconds",1,86400);rateAccount=number("rate-account",1,10000);rateIp=number("rate-ip",1,10000);
    connectionRate=number("connection-rate",1,10000);connectionWindow=number("connection-window-seconds",1,86400);limiterSize=number("limiter-max-entries",100,100000);
    passwordMin=number("password.min-length",1,128);passwordMax=number("password.max-length",passwordMin,128);
    changeTimeout=number("password-change.confirm-timeout-seconds",5,3600);reminderSeconds=number("display.reminder-seconds",1,300);
    worldTime=number("lobby.world-time",0,24000);viewDistance=number("lobby.view-distance",2,10);
    spawnX=decimal("lobby.spawn-x",-1000000,1000000);spawnY=decimal("lobby.spawn-y",-60,300);spawnZ=decimal("lobby.spawn-z",-1000000,1000000);
    spawnYaw=(float)decimal("lobby.spawn-yaw",-360,360);spawnPitch=(float)decimal("lobby.spawn-pitch",-90,90);
    try{dimension=Dimension.valueOf(get("lobby.dimension").toUpperCase(Locale.ROOT));}catch(IllegalArgumentException e){throw new IOException("Invalid lobby.dimension",e);}
    Set<String> seen=new HashSet<>();
    for(String key:COMMANDS){
      List<String> aliases=Arrays.stream(get("commands."+key).split(",",-1)).map(String::strip).map(s->s.toLowerCase(Locale.ROOT)).toList();
      for(String alias:aliases)if(!alias.matches("[a-z0-9_-]{1,32}")||!seen.add(alias))throw new IOException("Invalid or duplicate command alias: "+alias);
      commands.put(key,aliases);
    }
    var placeholders = new LinkedHashMap<String, String>();
    for (String command : COMMANDS) placeholders.put("%cmd_" + command + "%", primary(command));
    commandPlaceholders = Collections.unmodifiableMap(placeholders);
  }
  private String localized(String key, String fallback) {
    if (!english) return values.getProperty("ru." + key, values.getProperty(key, fallback));
    return values.getProperty("en." + key, translations.getProperty(key, fallback));
  }
  String providerName(String provider) {
    return switch (provider) {
      case "telegram" -> "Telegram";
      case "vk" -> english ? "VK" : "ВК";
      default -> "Discord";
    };
  }
  private String get(String key){return values.getProperty(key,"");}
  private boolean bool(String key) throws IOException {String s=get(key).strip();if(!s.equalsIgnoreCase("true")&&!s.equalsIgnoreCase("false"))throw new IOException("Invalid boolean: "+key);return Boolean.parseBoolean(s);}
  private int number(String key,int min,int max) throws IOException {try{int n=Integer.parseInt(get(key).strip());if(n<min||n>max)throw new NumberFormatException();return n;}catch(NumberFormatException e){throw new IOException("Invalid configuration: "+key);}}
  private double decimal(String key,double min,double max) throws IOException {try{double n=Double.parseDouble(get(key));if(!Double.isFinite(n)||n<min||n>max)throw new NumberFormatException();return n;}catch(NumberFormatException e){throw new IOException("Invalid configuration: "+key);}}
  boolean validNewPassword(String password){return Passwords.supported(password)&&password.length()>=passwordMin&&password.length()<=passwordMax;}
  List<String> aliases(String key){return commands.get(key);}
  String primary(String key){return aliases(key).getFirst();}
  boolean isCommand(String text,String key){return aliases(key).contains((text.startsWith("/") ? text.substring(1) : text).toLowerCase(Locale.ROOT));}
  String message(String key){return localized("message."+key,"");}
  String botText(String key,Map<String,String> fields){String text=localized("telegram.text."+key,"");for(var e:fields.entrySet())text=text.replace(e.getKey(),e.getValue());return text;}
  SocialSettings social(String provider){return socialSettings.get(provider);}
  String socialText(String provider,String key,Map<String,String> fields){String text=localized(provider+".text."+key,localized("social.text."+key,""));return socialReplace(text,provider,fields);}
  String socialMessage(String provider,String key,Map<String,String> fields){String text=localized("message."+provider+"."+key,message("social-"+key));return socialReplace(text,provider,fields);}
  private String socialReplace(String text,String provider,Map<String,String> fields){text=text.replace("%provider%",providerName(provider)).replace("%command%",primary(provider));for(var e:fields.entrySet())text=text.replace(e.getKey(),e.getValue());return text;}
  String render(String text,String player,long time){
    String result=text.replace("%prefix%",message("prefix")).replace("%player%",player).replace("%time%",Long.toString(time))
        .replace("%min%",Integer.toString(passwordMin)).replace("%max%",Integer.toString(passwordMax)).replace("%attempts%",Integer.toString(maxAttempts));
    if (result.contains("%cmd_")) {
      for (var entry : commandPlaceholders.entrySet()) result = result.replace(entry.getKey(), entry.getValue());
    }
    return result.replace("%change_time%",Integer.toString(changeTimeout));
  }
}


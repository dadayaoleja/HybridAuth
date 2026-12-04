package ru.hybridauth;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Dedicated long poll and bounded outbox; HTTP never runs on Velocity/password workers. */
final class TelegramBot implements AutoCloseable {
  interface Api extends AutoCloseable {JsonElement call(String method,JsonObject body) throws Exception;default void close(){}}
  private final Api api;private final Consumer<JsonObject> updates;private final Consumer<String> warning;
  private final ExecutorService poll=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"hybridauth-telegram-poll");t.setDaemon(true);return t;});
  private final ThreadPoolExecutor outbox;
  private volatile boolean running,available;private volatile String username="";
  TelegramBot(String token,int queue,Consumer<JsonObject> updates,Consumer<String> warning){this(new HttpApi(token),queue,updates,warning);}
  TelegramBot(Api api,int queue,Consumer<JsonObject> updates,Consumer<String> warning){this.api=api;this.updates=updates;this.warning=warning;outbox=new ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(queue),r->{Thread t=new Thread(r,"hybridauth-telegram-send");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());}
  void start(){running=true;poll.execute(()->{
    long offset=0;boolean initialized=false;long lastWarning=0;
    while(running){try{
      if(!initialized){var me=api.call("getMe",new JsonObject()).getAsJsonObject();username=me.get("username").getAsString();var hook=api.call("getWebhookInfo",new JsonObject()).getAsJsonObject();if(hook.has("url")&&!hook.get("url").getAsString().isEmpty())throw new IllegalStateException("Webhook configured");initialized=true;}
      var body=new JsonObject();body.addProperty("offset",offset);body.addProperty("timeout",25);body.addProperty("limit",100);var types=new JsonArray();types.add("message");types.add("callback_query");body.add("allowed_updates",types);
      available=true;
      var result=api.call("getUpdates",body).getAsJsonArray();
      for(var element:result){var update=element.getAsJsonObject();long id=update.get("update_id").getAsLong();if(id<offset)continue;offset=id+1;try{updates.accept(update);}catch(RuntimeException ignored){/* Invalid input cannot kill polling or log a payload. */}}
    }catch(Exception e){available=false;if(!running)break;long now=System.nanoTime();if(lastWarning==0||now-lastWarning>TimeUnit.SECONDS.toNanos(60)){warning.accept("Telegram unavailable ("+diagnostic(e)+"): check token, network, webhook and duplicate bot instances; enrolled logins remain blocked");lastWarning=now;}
      try{Thread.sleep(3000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}
    }}available=false;
  });}
  static String diagnostic(Exception e){String message=e.getMessage();return message!=null&&message.matches("Telegram API [A-Za-z]+ HTTP [0-9]{3}")?message:e.getClass().getSimpleName();}
  boolean available(){return running&&available;}
  String username(){return username;}
  boolean send(long chat,String text,JsonObject keyboard,Runnable failure){
    var body=new JsonObject();body.addProperty("chat_id",chat);body.addProperty("text",text);body.addProperty("protect_content",true);if(keyboard!=null)body.add("reply_markup",keyboard);
    return enqueue("sendMessage",body,failure);
  }
  boolean acknowledge(String query,String text){var body=new JsonObject();body.addProperty("callback_query_id",query);body.addProperty("text",text);return enqueue("answerCallbackQuery",body,()->{});}
  boolean removeButtons(long chat,long message){var body=new JsonObject();body.addProperty("chat_id",chat);body.addProperty("message_id",message);var keyboard=new JsonObject();keyboard.add("inline_keyboard",new JsonArray());body.add("reply_markup",keyboard);return enqueue("editMessageReplyMarkup",body,()->{});}
  static JsonObject keyboard(String token,String yes,String no){var a=new JsonObject();a.addProperty("text",yes);a.addProperty("callback_data","y:"+token);var b=new JsonObject();b.addProperty("text",no);b.addProperty("callback_data","n:"+token);var row=new JsonArray();row.add(a);row.add(b);var rows=new JsonArray();rows.add(row);var out=new JsonObject();out.add("inline_keyboard",rows);return out;}
  private boolean enqueue(String method,JsonObject body,Runnable failure){
    if(!running){failure.run();return false;}
    try{outbox.execute(()->{try{api.call(method,body);}catch(Exception e){failure.run();}});return true;}catch(RejectedExecutionException e){failure.run();return false;}
  }
  @Override public void close(){running=false;available=false;poll.shutdownNow();outbox.shutdownNow();api.close();}
  static final class HttpApi implements Api {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final String base;
    HttpApi(String token){if(!token.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,200}"))throw new IllegalArgumentException("Invalid Telegram token format");base="https://api.telegram.org/bot"+token+"/";}
    public JsonElement call(String method,JsonObject body) throws Exception {
      var request=HttpRequest.newBuilder(URI.create(base+method)).timeout(Duration.ofSeconds(method.equals("getUpdates")?35:8)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString(),StandardCharsets.UTF_8)).build();
      var response=BoundedHttp.send(client,request,2_000_000);
      if(response.statusCode()!=200)throw new java.io.IOException("Telegram API "+method+" HTTP "+response.statusCode());
      var result=JsonParser.parseString(new String(response.body(),StandardCharsets.UTF_8)).getAsJsonObject();if(!result.has("ok")||!result.get("ok").getAsBoolean())throw new java.io.IOException("Telegram API rejected request");return result.get("result");
    }
    public void close(){client.shutdownNow();}
  }
}


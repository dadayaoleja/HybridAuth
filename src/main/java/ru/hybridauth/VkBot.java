package ru.hybridauth;
import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Community Bots Long Poll, never a user token. Private peers only. */
final class VkBot implements SocialClient {
  interface Api extends AutoCloseable {JsonObject request(String method,Map<String,String> fields) throws Exception;JsonObject poll(JsonObject server) throws Exception;default void close(){}}
  private final Api api;private final long group;private final Consumer<Event> events;private final Consumer<String> warning;
  private final ExecutorService poller=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"hybridauth-vk-poll");t.setDaemon(true);return t;});
  private final ThreadPoolExecutor outbox;private volatile boolean running=true,available;
  VkBot(Config.SocialSettings c,Consumer<Event> events,Consumer<String> warning){this(new HttpApi(c.token(),c.apiVersion()),c.groupId(),c.capacity(),events,warning);}
  VkBot(Api api,long group,int capacity,Consumer<Event> events,Consumer<String> warning){this.api=api;this.group=group;this.events=events;this.warning=warning;outbox=new ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(capacity),r->{var t=new Thread(r,"hybridauth-vk-send");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());}
  void start(){poller.execute(()->{JsonObject server=null;long lastWarning=0;while(running){try{
    if(server==null)server=api.request("groups.getLongPollServer",Map.of("group_id",Long.toString(group))).getAsJsonObject("response");
    available=true;var result=api.poll(server);
    if(result.has("failed")){int fail=result.get("failed").getAsInt();if(fail==1&&result.has("ts"))server.add("ts",result.get("ts"));else server=null;continue;}
    server.add("ts",result.get("ts"));for(var u:result.getAsJsonArray("updates"))try{acceptUpdate(u.getAsJsonObject());}catch(RuntimeException ignored){}
  }catch(Exception e){available=false;server=null;long now=System.nanoTime();if(lastWarning==0||now-lastWarning>TimeUnit.SECONDS.toNanos(60)){warning.accept("VK unavailable: check community token, Long Poll settings and network");lastWarning=now;}try{Thread.sleep(3000);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}}}available=false;});}
  void acceptUpdate(JsonObject update){
    if(!update.has("group_id")||update.get("group_id").getAsLong()!=group)return;
    String type=update.get("type").getAsString();var obj=update.getAsJsonObject("object");
    if(type.equals("message_new")){
      var m=obj.getAsJsonObject("message");long user=m.get("from_id").getAsLong(),peer=m.get("peer_id").getAsLong();if(user<=0||peer!=user||m.has("out")&&m.get("out").getAsInt()!=0)return;
      String text=m.has("text")?m.get("text").getAsString():"";events.accept(new Event(user,text,null,t->send(user,t,null,"","",()->{})));
    }else if(type.equals("message_event")){
      long user=obj.get("user_id").getAsLong(),peer=obj.get("peer_id").getAsLong();if(user<=0||peer!=user)return;
      String action=obj.getAsJsonObject("payload").get("action").getAsString(),id=obj.get("event_id").getAsString();
      events.accept(new Event(user,null,action,text->{var data=new JsonObject();data.addProperty("type","show_snackbar");data.addProperty("text",text.length()>80?text.substring(0,80):text);enqueue(()->api.request("messages.sendMessageEventAnswer",Map.of("event_id",id,"user_id",Long.toString(user),"peer_id",Long.toString(peer),"event_data",data.toString())),()->{});}));
    }
  }
  public boolean available(){return running&&available;}
  public String linkUrl(){return "https://vk.com/im?sel=-"+group;}
  public String linkCommand(String code){return code;}
  static JsonObject keyboard(String ticket,String yes,String no){var buttons=new JsonArray();var row=new JsonArray();for(boolean approve:List.of(true,false)){var payload=new JsonObject();payload.addProperty("action",(approve?"y:":"n:")+ticket);var action=new JsonObject();action.addProperty("type","callback");action.addProperty("label",approve?yes:no);action.addProperty("payload",payload.toString());var b=new JsonObject();b.add("action",action);b.addProperty("color",approve?"positive":"negative");row.add(b);}buttons.add(row);var out=new JsonObject();out.addProperty("inline",true);out.add("buttons",buttons);return out;}
  public void send(long user,String text,String ticket,String yes,String no,Runnable failure){
    if(!available()){failure.run();return;}var fields=new HashMap<String,String>();fields.put("peer_id",Long.toString(user));fields.put("message",text);fields.put("random_id",Integer.toString(ThreadLocalRandom.current().nextInt(1,Integer.MAX_VALUE)));fields.put("dont_parse_links","1");if(ticket!=null)fields.put("keyboard",keyboard(ticket,yes,no).toString());enqueue(()->api.request("messages.send",fields),failure);
  }
  private interface Task {void run() throws Exception;}
  private void enqueue(Task task,Runnable failure){if(!running){failure.run();return;}try{outbox.execute(()->{try{task.run();}catch(Exception e){failure.run();}});}catch(RejectedExecutionException e){failure.run();}}
  public void close(){running=false;available=false;poller.shutdownNow();outbox.shutdownNow();api.close();}
  static final class HttpApi implements Api {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();private final String token,version;
    HttpApi(String token,String version){this.token=token;this.version=version;}
    public JsonObject request(String method,Map<String,String> fields) throws Exception {
      var params=new LinkedHashMap<>(fields);params.put("access_token",token);params.put("v",version);
      var request=HttpRequest.newBuilder(URI.create("https://api.vk.com/method/"+method)).timeout(Duration.ofSeconds(8)).header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form(params))).build();var result=send(request);if(result.has("error")||!result.has("response"))throw new java.io.IOException("VK API rejected request");return result;
    }
    static boolean safePollServer(URI uri){String host=uri.getHost();return "https".equals(uri.getScheme())&&uri.getUserInfo()==null&&uri.getFragment()==null&&(uri.getPort()==-1||uri.getPort()==443)&&host!=null&&(host.equals("lp.vk.com")||host.endsWith(".vk.com")||host.equals("lp.vk.ru")||host.endsWith(".vk.ru"));}
    public JsonObject poll(JsonObject server) throws Exception {URI uri=URI.create(server.get("server").getAsString());if(!safePollServer(uri)||uri.getQuery()!=null)throw new java.io.IOException("Unexpected VK Long Poll server");var fields=Map.of("act","a_check","key",server.get("key").getAsString(),"ts",server.get("ts").getAsString(),"wait","25");return send(HttpRequest.newBuilder(URI.create(uri+"?"+form(fields))).timeout(Duration.ofSeconds(35)).GET().build());}
    private static String form(Map<String,String> fields){return fields.entrySet().stream().map(e->URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));}
    private JsonObject send(HttpRequest request) throws Exception {var response=BoundedHttp.send(client,request,2_000_000);if(response.statusCode()!=200)throw new java.io.IOException("VK HTTP request failed");return JsonParser.parseString(new String(response.body(),StandardCharsets.UTF_8)).getAsJsonObject();}
    public void close(){client.shutdownNow();}
  }
}

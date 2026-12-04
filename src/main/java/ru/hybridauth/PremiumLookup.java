package ru.hybridauth;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;

/** A profile lookup only selects the handshake; it NEVER authenticates a player. */
final class PremiumLookup implements AutoCloseable {
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
      .followRedirects(HttpClient.Redirect.NEVER).build();
  private final URI endpoint;
  private final Duration timeout;
  PremiumLookup(){this(URI.create("https://api.mojang.com/users/profiles/minecraft/"),Duration.ofSeconds(5));}
  PremiumLookup(URI endpoint,Duration timeout){this.endpoint=endpoint;this.timeout=timeout;}

  UUID lookup(String name) throws IOException, InterruptedException {
    if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new IOException("Invalid name");
    var request = HttpRequest.newBuilder(endpoint.resolve(name)).timeout(timeout).GET().build();
    var future=client.sendAsync(request,HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8),8192));
    try {
      var response=future.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
      return parse(response.statusCode(),response.body(),name);
    }catch(TimeoutException|ExecutionException e){throw new IOException("Profile request failed or timed out",e);}
    finally{if(!future.isDone())future.cancel(true);}
  }
  @Override public void close(){client.shutdownNow();}

  static UUID parse(int status,String body,String expectedName) throws IOException {
    if(body.length()>8192) throw new IOException("Profile response too large");
    if(status==204 || status==404) return null;
    if(status!=200) throw new IOException("Profile service unavailable: "+status);
    try {
      var json=JsonParser.parseString(body).getAsJsonObject();
      String name=json.get("name").getAsString(), id=json.get("id").getAsString();
      if(!name.equalsIgnoreCase(expectedName)||!id.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException();
      return UUID.fromString(id.replaceFirst("(........)(....)(....)(....)(............)","$1-$2-$3-$4-$5"));
    } catch(RuntimeException e) {throw new IOException("Malformed profile response");}
  }
}

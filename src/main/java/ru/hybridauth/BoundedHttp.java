package ru.hybridauth;
import java.io.IOException;
import java.net.http.*;
import java.util.concurrent.*;

/** Deadline covers headers AND the full size-limited body; cancelling closes stalled exchanges. */
final class BoundedHttp {
  static HttpResponse<byte[]> send(HttpClient client,HttpRequest request,int maxBytes) throws IOException,InterruptedException {
    var future=client.sendAsync(request,HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(),maxBytes));
    try{return future.get(request.timeout().orElseThrow().toMillis(),TimeUnit.MILLISECONDS);}
    catch(InterruptedException e){Thread.currentThread().interrupt();throw e;}
    catch(ExecutionException|TimeoutException e){throw new IOException("Remote response failed or timed out");}
    finally{if(!future.isDone())future.cancel(true);}
  }
}

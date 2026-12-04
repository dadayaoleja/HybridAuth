package ru.hybridauth;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;

/** Bounded metadata cache only. Cached profiles are never proof of an authenticated session. */
final class CachedProfiles implements LoginCoordinator.Lookup {
  private record Entry(UUID uuid,long expiry) {}
  private final LoginCoordinator.Lookup upstream;private final long ttl;private final int capacity;private final LongSupplier clock;
  private final Map<String,Entry> cache=new LinkedHashMap<>(16,0.75f,true);
  private final Map<String,CompletableFuture<UUID>> flights=new HashMap<>();
  CachedProfiles(LoginCoordinator.Lookup upstream,long ttl,int capacity,LongSupplier clock){this.upstream=upstream;this.ttl=ttl;this.capacity=capacity;this.clock=clock;}
  @Override public UUID lookup(String name) throws Exception {
    String key=AccountStore.canonical(name);CompletableFuture<UUID> future;boolean producer;
    synchronized(this){
      Entry e=cache.get(key);if(e!=null&&clock.getAsLong()<e.expiry())return e.uuid();if(e!=null)cache.remove(key);
      future=flights.get(key);producer=future==null;
      if(producer){if(flights.size()>=capacity)throw new java.io.IOException("Profile queue full");future=new CompletableFuture<>();flights.put(key,future);}
    }
    if(!producer){try{return future.get();}catch(ExecutionException e){if(e.getCause() instanceof Exception cause)throw cause;if(e.getCause() instanceof Error cause)throw cause;throw new IllegalStateException(e.getCause());}}
    try{
      UUID uuid=upstream.lookup(name);
      synchronized(this){if(ttl>0){cache.put(key,new Entry(uuid,clock.getAsLong()+ttl));while(cache.size()>capacity)cache.remove(cache.keySet().iterator().next());}}
      future.complete(uuid);return uuid;
    }catch(Exception|Error e){future.completeExceptionally(e);throw e;}
    finally{synchronized(this){flights.remove(key,future);}}
  }
}

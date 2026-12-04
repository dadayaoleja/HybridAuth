package ru.hybridauth;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.LongSupplier;

/** Short-lived successful-password proof. No cleartext password, no sliding expiry. */
final class SavedSessions {
  private record Entry(String ip,UUID premium,UUID backend,String generation,byte[] fingerprint,long expiry) {}
  private final Map<String,Entry> entries=new LinkedHashMap<>(16,0.75f,true);
  private final long ttl;private final int capacity;private final LongSupplier clock;
  SavedSessions(long ttl,int capacity,LongSupplier clock){this.ttl=ttl;this.capacity=capacity;this.clock=clock;}
  synchronized void remember(AccountStore.Account account,String ip){
    if(account==null||account.hash()==null)return;
    long now=clock.getAsLong();entries.entrySet().removeIf(e->now>=e.getValue().expiry());
    entries.put(AccountStore.canonical(account.name()),new Entry(ip,account.uuid(),account.backendUuid(),account.generation(),fingerprint(account.hash()),now+ttl));
    while(entries.size()>capacity)entries.remove(entries.keySet().iterator().next());
  }
  synchronized boolean matches(AccountStore.Account account,String ip){
    if(account==null||account.hash()==null)return false;String name=AccountStore.canonical(account.name());Entry e=entries.get(name);
    if(e==null)return false;
    if(clock.getAsLong()>=e.expiry()||!Objects.equals(e.generation(),account.generation())||!Objects.equals(e.premium(),account.uuid())||!Objects.equals(e.backend(),account.backendUuid())||!MessageDigest.isEqual(e.fingerprint(),fingerprint(account.hash()))){entries.remove(name);return false;}
    return e.ip().equals(ip);
  }
  synchronized void invalidate(String name){entries.remove(AccountStore.canonical(name));}
  synchronized void clear(){entries.clear();}
  private static byte[] fingerprint(String hash){try{return MessageDigest.getInstance("SHA-256").digest(hash.getBytes(StandardCharsets.UTF_8));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}

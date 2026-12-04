package ru.hybridauth;
import java.util.*;
import java.util.concurrent.TimeUnit;
/** One-use, short-lived destructive action confirmations, scoped to the exact command source. */
final class ExpiringConfirmations<K,V> {
  private record Entry<V>(String token,V value,long deadline) {}
  private final Map<K,Entry<V>> entries=new HashMap<>();private final int capacity;
  ExpiringConfirmations(int capacity){this.capacity=capacity;}
  synchronized String issue(K owner,V value,int seconds){
    entries.entrySet().removeIf(e->System.nanoTime()-e.getValue().deadline()>=0);
    if(entries.size()>=capacity&&!entries.containsKey(owner))return null;
    String token=UUID.randomUUID().toString();entries.put(owner,new Entry<>(token,value,System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds)));return token;
  }
  synchronized V consume(K owner,String token){var e=entries.get(owner);if(e==null)return null;if(System.nanoTime()-e.deadline()>=0){entries.remove(owner);return null;}if(!e.token().equals(token))return null;entries.remove(owner);return e.value();}
  synchronized void cancel(K owner){entries.remove(owner);}
}

package ru.hybridauth;

import java.util.*;
import java.util.function.LongSupplier;

/** A failed probe allows ONE password-only reconnect, never automatic authentication. */
final class FailedPremiumProbes {
  final class Ticket {
    final String key;final long created;
    Ticket(String key,long created){this.key=key;this.created=created;}
    void closed(){failed(this);}
  }
  private final Map<String,Ticket> pending=new HashMap<>();
  private final Map<String,Long> retries=new HashMap<>();
  private final long ttl;private final int capacity;private final LongSupplier clock;
  FailedPremiumProbes(long ttl,int capacity,LongSupplier clock){this.ttl=ttl;this.capacity=capacity;this.clock=clock;}
  synchronized Ticket begin(String key){clean();if(pending.size()>=capacity||pending.containsKey(key))return null;var t=new Ticket(key,clock.getAsLong());pending.put(key,t);return t;}
  private synchronized void failed(Ticket t){if(pending.remove(t.key,t)&&clock.getAsLong()-t.created<ttl){clean();if(retries.size()<capacity)retries.put(t.key,clock.getAsLong()+ttl);}}
  synchronized void verified(String key){pending.remove(key);retries.remove(key);}
  synchronized boolean consume(String key){Long expiry=retries.remove(key);return expiry!=null&&clock.getAsLong()<expiry;}
  synchronized void clear(){pending.clear();retries.clear();}
  private void clean(){long now=clock.getAsLong();pending.entrySet().removeIf(e->now-e.getValue().created>=ttl);retries.entrySet().removeIf(e->now>=e.getValue());}
}

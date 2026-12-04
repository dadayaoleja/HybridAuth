package ru.hybridauth;

import java.util.*;
import java.util.function.LongSupplier;

/** Failed credentials only; shared IP failures are never cleared by another account's success. */
final class FailureLockout {
  private record Entry(long started,int failures,long until) {}
  private final Map<String,Entry> entries=new HashMap<>();
  private final int threshold,capacity;private final long window,duration;private final LongSupplier clock;
  private long lastPrune;private boolean pruned;
  FailureLockout(int threshold,long window,long duration,int capacity,LongSupplier clock){this.threshold=threshold;this.window=window;this.duration=duration;this.capacity=capacity;this.clock=clock;}
  synchronized long blockedMillis(String name,String ip){
    long now=clock.getAsLong();prune(now);
    String n="n:"+AccountStore.canonical(name),i="i:"+ip;
    long left=Math.max(left(active(n,now),now),left(active(i,now),now));
    if(left==0&&entries.size()>=capacity&&(!entries.containsKey(n)||!entries.containsKey(i)))return duration;
    return left;
  }
  synchronized void failed(String name,String ip){long now=clock.getAsLong();prune(now);fail("n:"+AccountStore.canonical(name),now);fail("i:"+ip,now);}
  synchronized void succeeded(String name){entries.remove("n:"+AccountStore.canonical(name));}
  private void fail(String key,long now){
    Entry old=active(key,now);if(old==null&&entries.size()>=capacity)return;
    if(old!=null&&old.until>now)return;
    int count=old==null?1:old.failures+1;
    entries.put(key,new Entry(old==null?now:old.started,count,count>=threshold?now+duration:0));
  }
  private long left(Entry e,long now){return e==null?0:Math.max(0,e.until-now);}
  private boolean expired(Entry e,long now){return e.until>0?now>=e.until:now-e.started>=window;}
  private Entry active(String key,long now){var e=entries.get(key);if(e!=null&&expired(e,now)){entries.remove(key);return null;}return e;}
  private void prune(long now){if(pruned&&now-lastPrune<1000)return;pruned=true;lastPrune=now;entries.entrySet().removeIf(e->expired(e.getValue(),now));}
}

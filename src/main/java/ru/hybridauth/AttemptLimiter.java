package ru.hybridauth;

import java.util.*;
import java.util.function.LongSupplier;

/** Fixed windows; fail closed when the bounded table is full. No per-disconnect reset. */
final class AttemptLimiter {
  private record Window(long start,int count) {}
  private final Map<String,Window> windows=new HashMap<>();
  private final int max,size;private final long duration;private final LongSupplier clock;
  AttemptLimiter(int max,long duration,int size,LongSupplier clock){this.max=max;this.duration=duration;this.size=size;this.clock=clock;}
  synchronized boolean allow(String key) {
    long now=clock.getAsLong();Window w=windows.get(key);
    if(w!=null&&now-w.start()<duration) {
      if(w.count()>=max)return false;
      windows.put(key,new Window(w.start(),w.count()+1));return true;
    }
    if(windows.size()>=size) windows.entrySet().removeIf(e->now-e.getValue().start()>=duration);
    if(w==null&&windows.size()>=size)return false;
    windows.put(key,new Window(now,1));return true;
  }
}

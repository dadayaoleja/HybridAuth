package ru.hybridauth;
import java.util.function.LongSupplier;

/** Per-connection token bucket, independent of password-failure counters. */
final class PacketBudget {
  private final double rate,burst;private final LongSupplier clock;
  private double tokens;private long last;
  PacketBudget(int rate,int burst,LongSupplier clock){this.rate=rate;this.burst=burst;this.clock=clock;tokens=burst;last=clock.getAsLong();}
  synchronized boolean take(){
    long now=clock.getAsLong();if(now>last){tokens=Math.min(burst,tokens+(now-last)/1_000_000_000d*rate);last=now;}
    if(tokens<1)return false;tokens-=1;return true;
  }
}

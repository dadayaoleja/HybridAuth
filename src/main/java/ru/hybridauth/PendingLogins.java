package ru.hybridauth;
import java.util.concurrent.atomic.*;

final class PendingLogins {
  private final int limit;private final AtomicInteger count=new AtomicInteger();
  PendingLogins(int limit){this.limit=limit;}
  Lease acquire(){for(;;){int n=count.get();if(n>=limit)return null;if(count.compareAndSet(n,n+1))return new Lease();}}
  int count(){return count.get();}
  final class Lease implements AutoCloseable {
    private final AtomicBoolean released=new AtomicBoolean();
    @Override public void close(){if(released.compareAndSet(false,true))count.decrementAndGet();}
  }
}

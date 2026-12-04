package ru.hybridauth;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class HardeningTest {
  @Test void inputBurstRefillsAndCannotUseBackwardClockToGetTokens(){
    AtomicLong now=new AtomicLong();var budget=new PacketBudget(2,3,now::get);
    assertTrue(budget.take());assertTrue(budget.take());assertTrue(budget.take());assertFalse(budget.take());
    now.set(500_000_000L);assertTrue(budget.take());assertFalse(budget.take());now.set(0);assertFalse(budget.take());
  }
  @Test void admissionLimitIsBoundedAndLeaseIsReleasedExactlyOnce(){
    var admission=new PendingLogins(1);var lease=admission.acquire();assertNotNull(lease);assertNull(admission.acquire());
    lease.close();lease.close();assertEquals(0,admission.count());assertNotNull(admission.acquire());
  }
  @Test void profileRequestsAreCachedCoalescedAndExpire() throws Exception {
    AtomicLong now=new AtomicLong();AtomicInteger calls=new AtomicInteger();CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
    var cache=new CachedProfiles(name->{calls.incrementAndGet();entered.countDown();release.await();return java.util.UUID.fromString("12345678-1234-1234-1234-123456789012");},100,2,now::get);
    try(var ex=Executors.newFixedThreadPool(2)){
      var a=ex.submit(()->cache.lookup("Steve"));assertTrue(entered.await(2,TimeUnit.SECONDS));
      var b=ex.submit(()->cache.lookup("STEVE"));release.countDown();assertEquals(a.get(),b.get());assertEquals(1,calls.get());
      cache.lookup("steve");assertEquals(1,calls.get());now.set(101);cache.lookup("steve");assertEquals(2,calls.get());
    }
  }
  @Test void failedProfileLookupIsNotCached() throws Exception {
    AtomicInteger calls=new AtomicInteger();var cache=new CachedProfiles(n->{if(calls.incrementAndGet()==1)throw new java.io.IOException();return null;},100,2,()->0L);
    assertThrows(Exception.class,()->cache.lookup("Steve"));assertNull(cache.lookup("Steve"));assertNull(cache.lookup("Steve"));assertEquals(2,calls.get());
  }
  @Test void movementCorrectionsAreThrottledAndIgnoreStationaryPlayer(){
    AtomicLong now=new AtomicLong();var guard=new MovementGuard(0.5,65,0.5,5,now::get);
    assertFalse(guard.shouldCorrect(0.5,65,0.5));assertTrue(guard.shouldCorrect(4,65,4));assertFalse(guard.shouldCorrect(4,65,4));
    now.set(200_000_000L);assertTrue(guard.shouldCorrect(4,65,4));assertThrows(IllegalArgumentException.class,()->guard.shouldCorrect(Double.NaN,65,0));
  }
}

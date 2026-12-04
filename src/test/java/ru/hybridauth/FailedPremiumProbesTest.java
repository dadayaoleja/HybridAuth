package ru.hybridauth;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
class FailedPremiumProbesTest {
  @Test void failureGivesOnePasswordRetryForSameNameAndIpOnly(){
    var cache=new FailedPremiumProbes(1000,10,()->0L);var ticket=cache.begin("name/ip1");ticket.closed();
    assertFalse(cache.consume("name/ip2"));assertTrue(cache.consume("name/ip1"));assertFalse(cache.consume("name/ip1"));
  }
  @Test void verifiedLoginNeverDowngradesOnDisconnect(){
    var cache=new FailedPremiumProbes(1000,10,()->0L);var t=cache.begin("name/ip");cache.verified("name/ip");t.closed();assertFalse(cache.consume("name/ip"));
  }
  @Test void expiryCapacityAndOldCallbacksCannotReviveRetry(){
    AtomicLong now=new AtomicLong();var cache=new FailedPremiumProbes(100,1,now::get);var old=cache.begin("a");assertNull(cache.begin("b"));
    now.set(101);var fresh=cache.begin("a");old.closed();assertFalse(cache.consume("a"));fresh.closed();assertTrue(cache.consume("a"));
  }
}

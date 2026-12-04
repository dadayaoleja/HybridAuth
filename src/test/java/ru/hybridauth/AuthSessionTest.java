package ru.hybridauth;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
class AuthSessionTest {
  @Test void closedSessionCannotRecreateRememberedProof(){
    var s=new AuthSession(60_000,()->0L);s.authenticate();var cache=new java.util.concurrent.atomic.AtomicBoolean();
    assertTrue(s.whileAuthenticated(()->cache.set(true)));s.close();cache.set(false);
    assertFalse(s.whileAuthenticated(()->cache.set(true)));assertFalse(cache.get());
  }
  @Test void closedSessionCannotBeRevivedByLateHashResult(){
    var s=new AuthSession(60_000,()->0L);assertTrue(s.begin());s.close();assertFalse(s.authenticate());assertFalse(s.isAuthenticated());assertFalse(s.begin());
  }
  @Test void oneJobAtATimeAndNoReauthentication(){
    var s=new AuthSession(60_000,()->0L);assertTrue(s.begin());assertFalse(s.begin());s.end();assertTrue(s.begin());assertTrue(s.authenticate());assertTrue(s.isAuthenticated());assertFalse(s.begin());
  }
  @Test void timeoutCannotBeBypassedBySlowJob(){
    AtomicLong clock=new AtomicLong();var s=new AuthSession(60_000,clock::get);assertTrue(s.begin());clock.set(60_001);assertFalse(s.authenticate());assertFalse(s.isAuthenticated());
  }
}

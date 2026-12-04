package ru.hybridauth;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
class SavedSessionsTest {
  private final UUID id=AccountStore.offlineUuid("Steve");
  private AccountStore.Account account(String hash){return new AccountStore.Account("steve",hash,null,id);}
  @Test void remembersExactIpIdentityAndHashButDoesNotExtendExpiry(){
    AtomicLong now=new AtomicLong();var sessions=new SavedSessions(100,2,now::get);var a=account("salted-hash");
    sessions.remember(a,"ip1");assertTrue(sessions.matches(a,"ip1"));assertFalse(sessions.matches(a,"ip2"));
    now.set(99);assertTrue(sessions.matches(a,"ip1"));now.set(100);assertFalse(sessions.matches(a,"ip1"));
  }
  @Test void resetChangeOrPremiumBindingRevokesOldRememberedProof(){
    var sessions=new SavedSessions(100,2,()->0L);sessions.remember(account("old"),"ip");
    assertFalse(sessions.matches(account("new"),"ip"));assertFalse(sessions.matches(new AccountStore.Account("steve","old",UUID.randomUUID(),id),"ip"));
    sessions.remember(account("old"),"ip");sessions.invalidate("STEVE");assertFalse(sessions.matches(account("old"),"ip"));
  }
  @Test void passwordlessAccountsCannotCreateSessionAndCacheIsBounded(){
    var sessions=new SavedSessions(100,1,()->0L);sessions.remember(account(null),"ip");assertFalse(sessions.matches(account(null),"ip"));
    sessions.remember(account("hash"),"ip");var other=new AccountStore.Account("alex","hash",null,AccountStore.offlineUuid("alex"));sessions.remember(other,"ip");
    assertFalse(sessions.matches(account("hash"),"ip"));assertTrue(sessions.matches(other,"ip"));sessions.clear();assertFalse(sessions.matches(other,"ip"));
  }
}

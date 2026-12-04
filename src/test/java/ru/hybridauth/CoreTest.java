package ru.hybridauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
  @TempDir Path dir;
  @Test void passwordsHaveSaltAndRejectWrongPassword() {
    String a = Passwords.hash("correct-password"), b = Passwords.hash("correct-password");
    assertNotEquals(a,b); assertTrue(Passwords.verify("correct-password",a));
    assertFalse(Passwords.verify("wrong-password",a)); assertFalse(Passwords.verify("correct-password","broken"));assertFalse(Passwords.verify("correct-password",a+"$".repeat(4096)));
  }
  @Test void passwordBoundaries() {
    assertTrue(Passwords.valid("a".repeat(8))); assertTrue(Passwords.valid("a".repeat(128)));
    assertFalse(Passwords.valid("a".repeat(7))); assertFalse(Passwords.valid("a".repeat(129)));
    assertFalse(Passwords.valid("password space")); assertFalse(Passwords.valid("password\t"));
  }
  @Test void storePersistsAndCanonicalizesAndKeepsIdentity() throws Exception {
    Path db=dir.resolve("auth.db"); UUID id=UUID.randomUUID();
    try(AccountStore s=new AccountStore(db)) {
      s.registerOffline("Steve","hash"); assertEquals("hash",s.find("STEVE").hash());
      assertThrows(Exception.class,()->s.registerOffline("steve","another"));
      assertThrows(Exception.class,()->s.savePremium("steve",id));
      s.savePremium("Alex",id); s.savePremium("ALEX",id);
      assertThrows(Exception.class,()->s.savePremium("Alex",UUID.randomUUID()));
      assertNull(s.find("' OR 1=1 --"));
    }
    try(AccountStore s=new AccountStore(db)) {assertEquals(id,s.find("alex").uuid()); assertEquals("hash",s.find("Steve").hash());}
  }
  @Test void concurrentRegistrationHasOneWinner() throws Exception {
    try(AccountStore s=new AccountStore(dir.resolve("race.db"))) {
      ExecutorService ex=Executors.newFixedThreadPool(2);
      try {
        Callable<Boolean> op=()->{try{s.registerOffline("SameName","hash");return true;}catch(Exception e){return false;}};
        var a=ex.submit(op); var b=ex.submit(op); assertNotEquals(a.get(),b.get());
      } finally {ex.shutdownNow();}
    }
  }
  @Test void throttlesSurviveReconnectExpireAndBoundMemory() {
    AtomicLong now=new AtomicLong(); AttemptLimiter l=new AttemptLimiter(2,100,2,now::get);
    assertTrue(l.allow("ip"));assertTrue(l.allow("ip"));assertFalse(l.allow("ip"));
    assertTrue(l.allow("other"));assertFalse(l.allow("third"));
    now.set(101);assertTrue(l.allow("third")); assertTrue(l.allow("ip"));
  }
  @Test void sqliteWorksInsideIsolatedPluginClassLoader() throws Exception {
    // Velocity uses plugin classloaders, whereas DriverManager discovers providers through the context loader.
    java.sql.DriverManager.getDrivers();
    var urls=new java.net.URL[]{AccountStore.class.getProtectionDomain().getCodeSource().getLocation(),
        org.sqlite.JDBC.class.getProtectionDomain().getCodeSource().getLocation(),
        org.slf4j.Logger.class.getProtectionDomain().getCodeSource().getLocation()};
    try(var loader=new java.net.URLClassLoader(urls,ClassLoader.getPlatformClassLoader())) {
      Class<?> type=loader.loadClass("ru.hybridauth.AccountStore");
      var constructor=type.getDeclaredConstructor(Path.class);constructor.setAccessible(true);
      try(var store=(AutoCloseable)constructor.newInstance(dir.resolve("isolated.db"))){assertNotNull(store);}
    }
  }
  @Test void revokedCachedPasswordCannotCommitLoginAndResetUsesLatestHash() throws Exception {
    try(var s=new AccountStore(dir.resolve("reset.db"))) {
      s.registerOffline("Steve","old");var stale=s.find("steve");
      assertTrue(s.changePassword("steve","old","changed"));
      java.util.concurrent.atomic.AtomicBoolean revoked=new java.util.concurrent.atomic.AtomicBoolean();
      assertTrue(s.resetPassword("steve","reset",()->revoked.set(true)));assertTrue(revoked.get());
      assertFalse(s.commitLogin("steve",stale.hash(),()->fail("old password granted access")));
      assertEquals("reset",s.find("steve").hash());
      java.util.concurrent.atomic.AtomicBoolean granted=new java.util.concurrent.atomic.AtomicBoolean();
      assertTrue(s.commitLogin("steve","reset",()->granted.set(true)));assertTrue(granted.get());
    }
  }
  @Test void linkedPremiumUuidCannotBindToAnotherNewName() throws Exception {
    try(var s=new AccountStore(dir.resolve("binding.db"))){
      UUID id=UUID.randomUUID();s.registerOffline("First","hash");s.linkVerifiedPremium("First",id);
      assertThrows(Exception.class,()->s.linkVerifiedPremium("Renamed",id));assertNull(s.find("Renamed"));
    }
  }
  @Test void identityChangeRevokesPreviouslyReadPasswordProof() throws Exception {
    try(var s=new AccountStore(dir.resolve("identity.db"))){
      s.registerOffline("Steve","hash");var old=s.find("Steve");s.linkVerifiedPremium("Steve",UUID.randomUUID());
      assertFalse(s.commitLogin(old,()->fail("Stale identity granted access")));
    }
  }
  @Test void resetBetweenRegistrationAndGrantCannotReplaceProvedHash() throws Exception {
    try(var s=new AccountStore(dir.resolve("register-reset.db"))){
      var proof=s.registerPassword("Steve","proved-hash");
      assertEquals("proved-hash",proof.hash());assertTrue(s.resetPassword("Steve","reset-hash",()->{}));
      assertFalse(s.commitLogin(proof,()->fail("Registration used administrator's replacement password as proof")));
    }
  }
}

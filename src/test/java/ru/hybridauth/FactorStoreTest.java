package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
class FactorStoreTest {
  @TempDir Path dir;
  @Test void telegramCannotBeSkippedOrLostByPasswordReset() throws Exception {
    try(var db=new AccountStore(dir.resolve("db"))){
      db.registerOffline("Steve","hash");var a=db.find("Steve");var granted=new AtomicBoolean();
      assertTrue(db.bindTelegram(a,42));var link=db.telegram("STEVE");
      assertFalse(db.bindTelegram(a,43));assertFalse(db.commitAuthentication(a,null,()->granted.set(true)));
      assertTrue(db.commitAuthentication(a,link,()->granted.set(true)));assertTrue(granted.get());
      db.resetPassword("Steve","new",()->{});assertEquals(link,db.telegram("Steve"));
      assertFalse(db.commitAuthentication(a,link,()->{}));
      assertFalse(db.unlinkTelegram(db.find("Steve"),new AccountStore.TelegramLink(43,link.version())));
      assertTrue(db.unlinkTelegram(db.find("Steve"),link));
      assertTrue(db.commitAuthentication(db.find("Steve"),null,()->{}));
    }
  }
  @Test void premiumAndRelinkingInvalidateOldApprovalsAcrossRestarts() throws Exception {
    Path file=dir.resolve("db");AccountStore.TelegramLink original;
    try(var db=new AccountStore(file)){
      db.savePremium("Steve",java.util.UUID.randomUUID());var a=db.find("Steve");
      assertTrue(db.bindTelegram(a,42));original=db.telegram("Steve");assertFalse(db.commitAuthentication(a,null,()->{}));
      assertTrue(db.commitAuthentication(a,original,()->{}));
    }
    try(var db=new AccountStore(file)){
      assertEquals(original,db.telegram("steve"));assertTrue(db.resetTelegram("Steve"));
      assertTrue(db.bindTelegram(db.find("Steve"),42));assertNotEquals(original,db.telegram("Steve"));
      assertFalse(db.commitAuthentication(db.find("Steve"),original,()->{}));
    }
  }
  @Test void historyIsBoundedRetainedAndPersists() throws Exception {
    Path file=dir.resolve("db");
    try(var db=new AccountStore(file)){
      db.configureHistory(true,1000,2,10000);
      db.audit("Steve","a","password_failed",9500);db.audit("Steve","b","login_password",9600);db.audit("Alex","c","telegram_denied",9700);
      assertEquals(1,db.history("STEVE",50).size());assertEquals("b",db.history("Steve",1).getFirst().ip());
      db.configureHistory(true,1000,2,11000);assertTrue(db.history("Steve",50).isEmpty());
      db.audit("Steve","d","login_premium",11000);
    }
    try(var db=new AccountStore(file)){assertEquals("login_premium",db.history("Steve",50).getFirst().event());}
  }
}

package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class LoginCoordinatorTest {
 @TempDir Path dir;
 @Test void everybodyStartsOfflineRegardlessOfMojangNameOrClaimedUuid() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){
   s.registerOffline("Steve","hash");var c=new LoginCoordinator(s,n->{fail("No lookup before explicit opt in");return null;});
   for(String name:new String[]{"Steve","NewPlayer"}){
    assertFalse(c.decide(name).premium());assertFalse(c.decide(name,UUID.randomUUID()).premium());
    c.validate(name,false,UUID.randomUUID());assertThrows(Exception.class,()->c.validate(name,true,UUID.randomUUID()));
   }assertFalse(s.find("Steve").premium());assertNull(s.find("NewPlayer"));
  }
 }
 @Test void enrollmentRequiresPasswordSnapshotAndExactVerifiedSessionAndKeepsBackendUuid() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){
   s.registerOffline("Steve","hash");var old=s.find("Steve");UUID uuid=UUID.randomUUID();var c=new LoginCoordinator(s,n->uuid);
   assertTrue(c.request(old,120,10));var e=c.enrollment("Steve");assertTrue(c.decide("Steve",AccountStore.offlineUuid("Steve")).premium());
   assertNull(s.premiumOptIn("Steve"));assertThrows(Exception.class,()->c.validate("Steve",false,uuid));
   assertThrows(Exception.class,()->c.validate("Steve",true,UUID.randomUUID()));c.validate("Steve",true,uuid);
   assertFalse(c.complete(e,"Steve",UUID.randomUUID()));assertTrue(c.complete(e,"Steve",uuid));assertFalse(c.complete(e,"Steve",uuid));
   assertEquals(uuid,s.premiumOptIn("Steve"));assertEquals(old.backendUuid(),s.find("Steve").backendUuid());assertEquals("hash",s.find("Steve").hash());
   assertThrows(Exception.class,()->c.validate("Steve",false,uuid));c.validate("Steve",true,uuid);
   s.disablePremium("Steve");assertFalse(c.decide("Steve").premium());
  }
 }
 @Test void passwordResetAndDeleteRecreateInvalidateEnrollment() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){
   s.registerOffline("Steve","hash");var c=new LoginCoordinator(s,n->UUID.randomUUID());var a=s.find("Steve");
   assertTrue(c.request(a,120,10));var e=c.enrollment("Steve");s.resetPassword("Steve","new",true,()->{});assertFalse(c.complete(e,"Steve",e.uuid()));
   a=s.find("Steve");assertTrue(c.request(a,120,10));e=c.enrollment("Steve");s.deleteAccount(a,()->{});s.registerOffline("Steve","new");assertNull(c.enrollment("Steve"));assertFalse(c.complete(e,"Steve",e.uuid()));
  }
 }
 @Test void disconnectedRequesterCannotPublishAfterSlowLookup() throws Exception {
  try(var s=new AccountStore(dir.resolve("closed.db"))){s.registerOffline("Steve","hash");boolean[] permitted={true};var c=new LoginCoordinator(s,n->{permitted[0]=false;return UUID.randomUUID();});assertFalse(c.request(s.find("Steve"),120,10,()->permitted[0]));assertNull(c.enrollment("Steve"));}
 }
 @Test void linkedBotCannotBeBypassedOrOverwrittenByPremiumEnrollment() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){s.registerOffline("Steve","hash");var a=s.find("Steve");var c=new LoginCoordinator(s,n->UUID.randomUUID());assertTrue(c.request(a,120,10));var e=c.enrollment("Steve");assertTrue(s.bindTelegram(a,42));assertFalse(c.complete(e,"Steve",e.uuid()));assertNull(s.premiumOptIn("Steve"));assertFalse(c.request(a,120,10));}
 }
 @Test void legacyPremiumWithoutPasswordCannotBeClaimedAndDoesNotAutomaticallyOptIn() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){UUID id=UUID.randomUUID();s.savePremium("Owner",id);var c=new LoginCoordinator(s,n->id);
   assertFalse(c.decide("Owner").premium());assertThrows(LoginCoordinator.PasswordSetupRequiredException.class,()->c.validate("Owner",false,id));assertFalse(c.canUsePassword("Owner"));
   assertTrue(s.resetPassword("Owner","backup",true,()->{}));c.validate("Owner",false,id);assertFalse(c.decide("Owner").premium());
  }
 }
 @Test void disabledPremiumDoesNotLookupOrAcceptOnlineAndPasswordRegistrationNeverOverwrites() throws Exception {
  try(var s=new AccountStore(dir.resolve("a.db"))){s.registerOffline("Steve","hash");var c=new LoginCoordinator(s,n->{fail();return null;},false);assertFalse(c.request(s.find("Steve"),120,10));assertFalse(c.decide("Steve").premium());assertThrows(Exception.class,()->c.validate("Steve",true,UUID.randomUUID()));assertThrows(Exception.class,()->s.registerPassword("Steve","other"));}
 }
}

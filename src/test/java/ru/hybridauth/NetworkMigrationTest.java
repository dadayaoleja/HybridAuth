package ru.hybridauth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class NetworkMigrationTest {
 @TempDir Path dir;
 @Test void ownerPasswordMigrationPreservesExistingBackendUuidWithoutEnablingPremium()throws Exception{
  UUID id=UUID.fromString("48fd6421-9db4-46e3-a5bd-60c0386a8ac9");
  try(var store=new AccountStore(dir.resolve("accounts.db"))){
   store.savePremium("The_Cobra",id);
   assertTrue(store.resetPassword("The_Cobra",Passwords.hash("OwnerMigrationTestOnly!"),true,()->{}));
   assertEquals(id,store.find("The_Cobra").backendUuid());assertNull(store.premiumOptIn("The_Cobra"));
   assertFalse(new LoginCoordinator(store,name->id,true).decide("The_Cobra").premium());
   assertTrue(Passwords.verify("OwnerMigrationTestOnly!",store.find("The_Cobra").hash()));
  }
 }
 @Test void deletingCredentialsAndRegisteringAgainRetainsInventoryIdentity()throws Exception{
  UUID id=UUID.fromString("48fd6421-9db4-46e3-a5bd-60c0386a8ac9");
  try(var store=new AccountStore(dir.resolve("reset.db"))){
   store.savePremium("The_Cobra",id);store.resetPassword("The_Cobra",Passwords.hash("OldOwnerPassword!"),true,()->{});
   assertTrue(store.deleteAccount(store.find("The_Cobra"),()->{}));assertNull(store.find("The_Cobra"));
   var fresh=store.registerPassword("The_Cobra",Passwords.hash("NewOwnerPassword!"));
   assertEquals(id,fresh.backendUuid());assertNull(fresh.uuid());assertNull(store.premiumOptIn("The_Cobra"));
   assertTrue(Passwords.verify("NewOwnerPassword!",fresh.hash()));assertFalse(Passwords.verify("OldOwnerPassword!",fresh.hash()));
  }
 }}


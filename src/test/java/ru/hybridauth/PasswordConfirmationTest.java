package ru.hybridauth;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PasswordConfirmationTest {
  @Test void longestPasswordUsesTwoShortCommandsAndClearsAfterSuccess(){
    String password="a".repeat(128);var flow=new PasswordConfirmation();flow.stage(password);
    assertTrue(("/register "+password).length()<=256);assertTrue(("/confirm "+password).length()<=256);
    assertNull(flow.confirm("wrong-pass"));assertEquals(password,flow.confirm(password));assertNull(flow.confirm(password));
  }
  @Test void clearRevokesPendingConfirmation(){var flow=new PasswordConfirmation();flow.stage("password");flow.clear();assertNull(flow.confirm("password"));}
}

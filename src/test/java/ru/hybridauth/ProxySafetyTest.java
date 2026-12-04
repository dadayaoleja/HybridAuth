package ru.hybridauth;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ProxySafetyTest {
  public static class SafeConfig { public boolean isLogCommandExecutions(){return false;} public boolean isForwardCommandsIfRateLimited(){return false;} }
  public static class UnsafeConfig extends SafeConfig { public boolean isLogCommandExecutions(){return true;} }
  public static class UnsafeForward extends SafeConfig { public boolean isForwardCommandsIfRateLimited(){return true;} }
  @Test void refusePasswordCommandLoggingAndUnknownConfiguration(){
    assertDoesNotThrow(()->ProxySafety.requireSafeLogging(new SafeConfig()));
    assertThrows(Exception.class,()->ProxySafety.requireSafeLogging(new UnsafeConfig()));
    assertThrows(Exception.class,()->ProxySafety.requireSafeLogging(new Object()));
  }
  @Test void rateLimitedPasswordsMustNotBeForwardedToBackend(){assertThrows(Exception.class,()->ProxySafety.requireSafeLogging(new UnsafeForward()));}
}

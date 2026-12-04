package ru.hybridauth;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;
class PremiumLookupTest {
  @Test void onlyConfirmedAbsenceSelectsOffline() throws Exception {
    assertNull(PremiumLookup.parse(404,"","Steve")); assertNull(PremiumLookup.parse(204,"","Steve"));
    for(int status:new int[]{429,500,403,302})assertThrows(IOException.class,()->PremiumLookup.parse(status,"","Steve"));
  }
  @Test void malformedOrWrongProfileIsDenied() {
    for(String body:new String[]{"{}","broken","{\"name\":\"SomeoneElse\",\"id\":\"123456781234123412341234567890ab\"}","x".repeat(8193)})
      assertThrows(IOException.class,()->PremiumLookup.parse(200,body,"Steve"));
  }
  @Test void parsesUuid() throws Exception {
    assertEquals("12345678-1234-1234-1234-1234567890ab",PremiumLookup.parse(200,"{\"name\":\"STEVE\",\"id\":\"123456781234123412341234567890ab\"}","Steve").toString());
  }
}

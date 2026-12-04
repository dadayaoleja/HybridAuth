package ru.hybridauth;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;
class TelegramTicketsTest {
  @Test void callbackIsOneUseAndCannotBeStolenByOtherTelegram(){
    var clock=new AtomicLong();var t=new TelegramTickets<Object>(4,clock::get);Object connection=new Object();
    String token=t.challenge(connection,42,"login",1000);assertEquals(32,token.length());assertTrue(("y:"+token).length()<64);
    assertNull(t.answer(token,43));var c=t.answer(token,42);assertSame(connection,c.owner());assertEquals("login",c.purpose());assertNull(t.answer(token,42));
  }
  @Test void expiredDisconnectedAndReplacedRequestsDoNotApplyToNewConnection(){
    var clock=new AtomicLong();var t=new TelegramTickets<Object>(4,clock::get);Object a=new Object(),b=new Object();
    String old=t.challenge(a,42,"login",1000),replacement=t.challenge(a,42,"login",1000);
    assertNull(t.answer(old,42));t.cancel(a);assertNull(t.answer(replacement,42));
    String token=t.challenge(b,42,"login",1000);clock.set(1000);assertNull(t.answer(token,42));
  }
  @Test void linkNeedsBothPrivateBotMessageAndExactGameConnection(){
    var clock=new AtomicLong();var t=new TelegramTickets<Object>(4,clock::get);Object a=new Object(),b=new Object();String token=t.link(a,1000);
    assertEquals(0,t.finishLink(token,a));assertNull(t.offerLink(token,-1));assertSame(a,t.offerLink(token,42));assertNull(t.offerLink(token,43));
    assertEquals(0,t.finishLink(token,b));assertEquals(42,t.finishLink(token,a));assertEquals(0,t.finishLink(token,a));
  }
  @Test void capacityAndExpiryBoundMemory(){var clock=new AtomicLong();var t=new TelegramTickets<Object>(1,clock::get);Object a=new Object();assertNotNull(t.link(a,1000));assertNull(t.challenge(new Object(),42,"login",1000));clock.set(1001);assertNotNull(t.challenge(new Object(),42,"login",1000));t.clear();assertNotNull(t.link(a,1000));}
}

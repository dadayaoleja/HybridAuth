package ru.hybridauth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class SecurityFeaturesTest {
  @TempDir Path dir;
  @Test void lockoutSurvivesReconnectExpiresAndKeepsIpFailures(){
    var clock=new AtomicLong();var l=new FailureLockout(2,1000,2000,10,clock::get);
    l.failed("steve","a");assertEquals(0,l.blockedMillis("steve","a"));
    l.failed("steve","a");assertEquals(2000,l.blockedMillis("STEVE","b"));
    assertEquals(2000,l.blockedMillis("alex","a"));l.succeeded("steve");
    assertEquals(0,l.blockedMillis("steve","b"));assertTrue(l.blockedMillis("alex","a")>0);
    clock.set(2001);assertEquals(0,l.blockedMillis("steve","a"));
  }
  @Test void failureWindowAndCapacityAreBounded(){
    var clock=new AtomicLong();var l=new FailureLockout(2,1000,2000,2,clock::get);
    l.failed("one","ip");assertTrue(l.blockedMillis("new","new")>0);
    clock.set(1001);assertEquals(0,l.blockedMillis("new","new"));
    l.failed("one","ip");assertEquals(0,l.blockedMillis("one","ip"));
  }
}

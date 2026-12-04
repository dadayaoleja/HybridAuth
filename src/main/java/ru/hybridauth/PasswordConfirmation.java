package ru.hybridauth;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Short-lived confirmation state; never persisted or logged. */
final class PasswordConfirmation {
  private String pending;
  synchronized void stage(String password){if(!Passwords.supported(password))throw new IllegalArgumentException();pending=password;}
  synchronized String confirm(String repeated){
    if(pending==null||!MessageDigest.isEqual(pending.getBytes(StandardCharsets.UTF_8),repeated.getBytes(StandardCharsets.UTF_8)))return null;
    String result=pending;pending=null;return result;
  }
  synchronized void clear(){pending=null;}
}

package ru.hybridauth;

import java.io.IOException;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Client supplied UUIDs and name lookups are never evidence of account ownership. */
final class LoginCoordinator {
  static final class PasswordSetupRequiredException extends IOException {
    PasswordSetupRequiredException(){super("Legacy account requires administrator password setup");}
  }
  record Decision(boolean premium,UUID expectedUuid) {}
  record Enrollment(AccountStore.Account account,UUID uuid,long deadline) {}
  @FunctionalInterface interface Lookup {UUID lookup(String name) throws Exception;}
  private final AccountStore store;private final Lookup lookup;private final boolean premiumEnabled;
  private final Map<String,Enrollment> enrollments=new java.util.concurrent.ConcurrentHashMap<>();
  LoginCoordinator(AccountStore store,Lookup lookup){this(store,lookup,true);}
  LoginCoordinator(AccountStore store,Lookup lookup,boolean premiumEnabled){this.store=store;this.lookup=lookup;this.premiumEnabled=premiumEnabled;}
  Enrollment enrollment(String name) throws Exception {
    var e=enrollments.get(AccountStore.canonical(name));
    if(e!=null&&(System.nanoTime()-e.deadline()>=0||!e.account().equals(store.find(name)))){enrollments.remove(AccountStore.canonical(name));e=null;}
    return e;
  }
  boolean request(AccountStore.Account expected,int seconds,int capacity) throws Exception {return request(expected,seconds,capacity,()->true);}
  boolean request(AccountStore.Account expected,int seconds,int capacity,java.util.function.BooleanSupplier permitted) throws Exception {
    if(!premiumEnabled||expected==null||expected.hash()==null)return false;
    UUID uuid=lookup.lookup(expected.name());if(uuid==null)return false;
    synchronized(store){
      if(!permitted.getAsBoolean()||!expected.equals(store.find(expected.name()))||store.telegram(expected.name())!=null||store.alternative(expected.name())!=null||(expected.uuid()!=null&&!uuid.equals(expected.uuid())))return false;
      enrollments.entrySet().removeIf(e->System.nanoTime()-e.getValue().deadline()>=0);
      if(enrollments.size()>=capacity&&!enrollments.containsKey(expected.name()))return false;
      enrollments.put(expected.name(),new Enrollment(expected,uuid,System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds)));return true;
    }
  }
  void cancel(String name){enrollments.remove(AccountStore.canonical(name));}
  Decision decide(String name) throws Exception {
    if(!premiumEnabled)return new Decision(false,null);
    UUID opted=store.premiumOptIn(name);if(opted!=null)return new Decision(true,opted);
    var e=enrollment(name);return new Decision(e!=null,e==null?null:e.uuid());
  }
  Decision decide(String name,UUID ignoredClaimedUuid) throws Exception {return decide(name);}
  boolean canUsePassword(String name) throws Exception {var a=store.find(name);return a==null||a.hash()!=null;}
  void validate(String name,boolean onlineMode,UUID verifiedUuid) throws Exception {
    var a=store.find(name);if(a!=null&&a.hash()==null)throw new PasswordSetupRequiredException();
    var d=decide(name);
    if(onlineMode&&(!d.premium()||!d.expectedUuid().equals(verifiedUuid)))throw new IOException("Identity verification failed");
    if(!onlineMode&&d.premium())throw new IOException("Online verification required");
  }
  boolean complete(Enrollment expected,String name,UUID verifiedUuid) throws Exception {
    synchronized(store){
    if(expected==null||enrollment(name)!=expected||!expected.uuid().equals(verifiedUuid))return false;
    boolean ok=store.enablePremium(expected.account(),verifiedUuid);if(ok)cancel(name);return ok;}
  }
}

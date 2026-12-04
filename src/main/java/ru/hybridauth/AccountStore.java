package ru.hybridauth;

import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;

final class AccountStore implements AutoCloseable {
  record Account(String name,String hash,UUID uuid,UUID backendUuid,String generation) {
    Account(String name,String hash,UUID uuid,UUID backendUuid){this(name,hash,uuid,backendUuid,"");}
    boolean premium(){return uuid!=null;}
  }
  record TelegramLink(long chat,String version) {}
  record AlternativeLink(String provider,long user,String version) {}
  record History(long time,String ip,String event) {}
  private final Connection connection;
  private boolean historyEnabled;private long historyRetention,historyCount,historyWrites;private int historyMax;
  AccountStore(Path file) throws SQLException {
    // DriverManager service discovery does not see Velocity's isolated plugin classloader.
    connection=new org.sqlite.JDBC().connect("jdbc:sqlite:"+file.toAbsolutePath(),new Properties());
    try(var s=connection.createStatement()) {
      s.execute("PRAGMA journal_mode=WAL");s.execute("PRAGMA busy_timeout=5000");
      s.execute("CREATE TABLE IF NOT EXISTS accounts (name TEXT PRIMARY KEY, hash TEXT, uuid TEXT UNIQUE, CHECK ((hash IS NOT NULL AND uuid IS NULL) OR (hash IS NULL AND uuid IS NOT NULL)))");
      s.execute("CREATE TABLE IF NOT EXISTS backend_identities (name TEXT PRIMARY KEY, uuid TEXT NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS account_generations (name TEXT PRIMARY KEY, generation TEXT NOT NULL)");
      s.execute("INSERT OR IGNORE INTO account_generations SELECT name,hex(randomblob(24)) FROM accounts");
      s.execute("CREATE TRIGGER IF NOT EXISTS account_generation_insert AFTER INSERT ON accounts BEGIN INSERT OR REPLACE INTO account_generations VALUES (NEW.name,hex(randomblob(24))); END");
      s.execute("CREATE TABLE IF NOT EXISTS premium_opt_ins (name TEXT PRIMARY KEY, uuid TEXT UNIQUE NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS premium_passwords (name TEXT PRIMARY KEY REFERENCES accounts(name), hash TEXT NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS premium_links (name TEXT PRIMARY KEY REFERENCES accounts(name), uuid TEXT UNIQUE NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS telegram_links (name TEXT PRIMARY KEY REFERENCES accounts(name), chat INTEGER NOT NULL, version TEXT NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS alternative_links (name TEXT PRIMARY KEY REFERENCES accounts(name), provider TEXT NOT NULL, user INTEGER NOT NULL, version TEXT NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS login_history (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, name TEXT NOT NULL, ip TEXT NOT NULL, event TEXT NOT NULL)");
      s.execute("CREATE INDEX IF NOT EXISTS history_name_id ON login_history(name,id DESC)");
      s.execute("CREATE INDEX IF NOT EXISTS history_time ON login_history(time)");
    }
  }
  static String canonical(String name){return name.toLowerCase(Locale.ROOT);}
  static UUID offlineUuid(String name){return UUID.nameUUIDFromBytes(("OfflinePlayer:"+canonical(name)).getBytes(StandardCharsets.UTF_8));}
  synchronized Account find(String name) throws SQLException {
    try(var q=connection.prepareStatement("SELECT a.name,COALESCE(p.hash,a.hash),COALESCE(a.uuid,l.uuid),COALESCE(b.uuid,a.uuid),g.generation FROM accounts a JOIN account_generations g ON a.name=g.name LEFT JOIN premium_passwords p ON a.name=p.name LEFT JOIN premium_links l ON a.name=l.name LEFT JOIN backend_identities b ON a.name=b.name WHERE a.name=?")) {
      q.setString(1,canonical(name));try(var r=q.executeQuery()) {
        if(!r.next())return null;String uuid=r.getString(3);
        return new Account(r.getString(1),r.getString(2),uuid==null?null:UUID.fromString(uuid),r.getString(4)==null?offlineUuid(name):UUID.fromString(r.getString(4)),r.getString(5));
      }
    }
  }
  synchronized void registerOffline(String name,String hash) throws SQLException {
    Objects.requireNonNull(hash);
    try(var q=connection.prepareStatement("INSERT INTO accounts(name,hash) VALUES (?,?)")) {
      q.setString(1,canonical(name));q.setString(2,hash);q.executeUpdate();
    }
  }
  synchronized void savePremium(String name,UUID uuid) throws SQLException {
    Objects.requireNonNull(uuid); Account old=find(name);
    if(old!=null){if(!uuid.equals(old.uuid()))throw new SQLException("Identity collision");return;}
    try(var q=connection.prepareStatement("SELECT name FROM premium_links WHERE uuid=?")){
      q.setString(1,uuid.toString());try(var r=q.executeQuery()){if(r.next())throw new SQLException("Premium UUID already bound");}
    }
    try(var q=connection.prepareStatement("INSERT INTO accounts(name,uuid) VALUES (?,?)")) {
      q.setString(1,canonical(name));q.setString(2,uuid.toString());q.executeUpdate();
    }
  }
  synchronized void linkVerifiedPremium(String name,UUID uuid) throws SQLException {
    Account old=find(name);
    if(old==null||old.premium()){savePremium(name,uuid);return;}
    try(var q=connection.prepareStatement("SELECT name FROM accounts WHERE uuid=? UNION SELECT name FROM premium_links WHERE uuid=?")){
      q.setString(1,uuid.toString());q.setString(2,uuid.toString());try(var r=q.executeQuery()){if(r.next())throw new SQLException("Premium UUID already bound");}
    }
    try(var q=connection.prepareStatement("INSERT INTO premium_links(name,uuid) VALUES (?,?)")){q.setString(1,canonical(name));q.setString(2,uuid.toString());q.executeUpdate();}
  }
  synchronized UUID premiumOptIn(String name) throws SQLException {
    try(var q=connection.prepareStatement("SELECT uuid FROM premium_opt_ins WHERE name=?")){q.setString(1,canonical(name));try(var r=q.executeQuery()){return r.next()?UUID.fromString(r.getString(1)):null;}}
  }
  synchronized boolean enablePremium(Account expected,UUID verified) throws SQLException {
    if(expected==null||expected.hash()==null||!expected.equals(find(expected.name()))||telegram(expected.name())!=null||alternative(expected.name())!=null)return false;
    if(expected.uuid()!=null&&!expected.uuid().equals(verified))return false;
    connection.setAutoCommit(false);
    try {
      linkVerifiedPremium(expected.name(),verified);
      try(var q=connection.prepareStatement("INSERT INTO premium_opt_ins(name,uuid) VALUES (?,?) ON CONFLICT(name) DO UPDATE SET uuid=excluded.uuid")){q.setString(1,expected.name());q.setString(2,verified.toString());q.executeUpdate();}
      connection.commit();return true;
    }catch(SQLException e){connection.rollback();throw e;}finally{connection.setAutoCommit(true);}
  }
  synchronized void disablePremium(String name) throws SQLException {
    try(var q=connection.prepareStatement("DELETE FROM premium_opt_ins WHERE name=?")){q.setString(1,canonical(name));q.executeUpdate();}
  }
  synchronized boolean deleteAccount(Account expected,Runnable revoke) throws SQLException {
    if(expected==null||!expected.equals(find(expected.name())))return false;
    connection.setAutoCommit(false);
    try {
      try(var q=connection.prepareStatement("INSERT OR IGNORE INTO backend_identities(name,uuid) VALUES (?,?)")){q.setString(1,expected.name());q.setString(2,expected.backendUuid().toString());q.executeUpdate();}
      for(String table:List.of("premium_opt_ins","premium_passwords","premium_links","telegram_links","alternative_links","login_history","account_generations","accounts")){
        try(var q=connection.prepareStatement("DELETE FROM "+table+" WHERE name=?")){q.setString(1,expected.name());q.executeUpdate();}
      }
      connection.commit();
      try(var q=connection.createStatement();var rows=q.executeQuery("SELECT COUNT(*) FROM login_history")){historyCount=rows.getLong(1);}
    }catch(SQLException e){connection.rollback();throw e;}finally{connection.setAutoCommit(true);}
    // Still holding the same monitor used by authentication grants and all binding writes.
    revoke.run();return true;
  }
  synchronized Account registerPassword(String name,String hash) throws SQLException {
    Account old=find(name);
    if(old==null){registerOffline(name,hash);return find(name);}
    if(old.hash()!=null||!old.premium())throw new SQLException("Account already has a password");
    if(!changePassword(name,null,hash))throw new SQLException("Account changed");
    return find(name);
  }
  synchronized boolean changePassword(String name,String expectedHash,String newHash) throws SQLException {
    Objects.requireNonNull(newHash);Account a=find(name);
    if(a==null||!Objects.equals(a.hash(),expectedHash))return false;
    if(a.premium()){
      try(var q=connection.prepareStatement("INSERT INTO premium_passwords(name,hash) VALUES (?,?) ON CONFLICT(name) DO UPDATE SET hash=excluded.hash")){
        q.setString(1,canonical(name));q.setString(2,newHash);q.executeUpdate();return true;
      }
    }
    try(var q=connection.prepareStatement("UPDATE accounts SET hash=? WHERE name=? AND hash=? AND uuid IS NULL")) {
      q.setString(1,newHash);q.setString(2,canonical(name));q.setString(3,expectedHash);return q.executeUpdate()==1;
    }
  }
  /** Password revocation and granting access share the same monitor/serialization as all writes. */
  synchronized boolean commitLogin(String name,String verifiedHash,Runnable grant) throws SQLException {
    Account latest=find(name);
    if(latest==null||verifiedHash==null||!Objects.equals(latest.hash(),verifiedHash))return false;
    grant.run();return true;
  }
  synchronized boolean commitLogin(Account expected,Runnable grant) throws SQLException {
    Account latest=find(expected.name());
    if(!expected.equals(latest))return false;
    return commitLogin(expected.name(),expected.hash(),grant);
  }
  synchronized boolean resetPassword(String name,String newHash,Runnable revoke) throws SQLException {
    return resetPassword(name,newHash,false,revoke);
  }
  synchronized boolean resetPassword(String name,String newHash,boolean allowPremium,Runnable revoke) throws SQLException {
    Account latest=find(name);if(latest==null||(latest.premium()&&!allowPremium))return false;
    if(!changePassword(name,latest.hash(),newHash))return false;
    disablePremium(name);
    revoke.run();return true;
  }
  synchronized TelegramLink telegram(String name) throws SQLException {
    try(var q=connection.prepareStatement("SELECT chat,version FROM telegram_links WHERE name=?")){q.setString(1,canonical(name));try(var r=q.executeQuery()){return r.next()?new TelegramLink(r.getLong(1),r.getString(2)):null;}}
  }
  /** First factor and exact link version are rechecked under the same lock as revocation. */
  synchronized boolean commitAuthentication(Account expected,TelegramLink approved,Runnable grant) throws SQLException {
    if(expected==null||!expected.equals(find(expected.name()))||alternative(expected.name())!=null||!Objects.equals(approved,telegram(expected.name())))return false;
    grant.run();return true;
  }
  synchronized boolean bindTelegram(Account expected,long chat) throws SQLException {
    if(chat<=0||expected==null||!expected.equals(find(expected.name()))||telegram(expected.name())!=null||alternative(expected.name())!=null)return false;
    try(var q=connection.prepareStatement("INSERT INTO telegram_links(name,chat,version) VALUES(?,?,?)")){q.setString(1,expected.name());q.setLong(2,chat);q.setString(3,UUID.randomUUID().toString());q.executeUpdate();disablePremium(expected.name());return true;}
  }
  synchronized boolean unlinkTelegram(Account expected,TelegramLink approved) throws SQLException {
    if(expected==null||approved==null||!expected.equals(find(expected.name()))||!approved.equals(telegram(expected.name())))return false;
    return resetTelegram(expected.name());
  }
  synchronized boolean resetTelegram(String name) throws SQLException {try(var q=connection.prepareStatement("DELETE FROM telegram_links WHERE name=?")){q.setString(1,canonical(name));return q.executeUpdate()==1;}}
  synchronized AlternativeLink alternative(String name) throws SQLException {try(var q=connection.prepareStatement("SELECT provider,user,version FROM alternative_links WHERE name=?")){q.setString(1,canonical(name));try(var r=q.executeQuery()){return r.next()?new AlternativeLink(r.getString(1),r.getLong(2),r.getString(3)):null;}}}
  synchronized boolean bindAlternative(Account expected,String provider,long user) throws SQLException {
    if(!Set.of("discord","vk").contains(provider)||user<=0||expected==null||!expected.equals(find(expected.name()))||telegram(expected.name())!=null||alternative(expected.name())!=null)return false;
    try(var q=connection.prepareStatement("INSERT INTO alternative_links(name,provider,user,version) VALUES(?,?,?,?)")){q.setString(1,expected.name());q.setString(2,provider);q.setLong(3,user);q.setString(4,UUID.randomUUID().toString());q.executeUpdate();disablePremium(expected.name());return true;}
  }
  synchronized boolean commitAlternative(Account expected,AlternativeLink approved,Runnable grant) throws SQLException {
    if(expected==null||approved==null||!expected.equals(find(expected.name()))||telegram(expected.name())!=null||!approved.equals(alternative(expected.name())))return false;grant.run();return true;
  }
  synchronized boolean unlinkAlternative(Account expected,AlternativeLink approved) throws SQLException {if(expected==null||approved==null||!expected.equals(find(expected.name()))||!approved.equals(alternative(expected.name())))return false;return resetAlternative(expected.name(),approved.provider());}
  synchronized boolean resetAlternative(String name,String provider) throws SQLException {try(var q=connection.prepareStatement("DELETE FROM alternative_links WHERE name=? AND provider=?")){q.setString(1,canonical(name));q.setString(2,provider);return q.executeUpdate()==1;}}
  synchronized void configureHistory(boolean enabled,long retention,int max,long now) throws SQLException {
    historyEnabled=enabled;historyRetention=retention;historyMax=max;
    if(enabled)pruneHistory(now);
  }
  synchronized void audit(String name,String ip,String event,long now) throws SQLException {
    if(!historyEnabled)return;
    if(!Set.of("password_failed","telegram_denied","social_denied","blocked","login_password","login_premium","login_session","login_telegram","login_discord","login_vk","login_password_discord","login_premium_discord","login_password_vk","login_premium_vk","login_password_2fa","login_premium_2fa","2fa_enabled","2fa_disabled","2fa_reset").contains(event))throw new IllegalArgumentException("Unknown audit event");
    try(var q=connection.prepareStatement("INSERT INTO login_history(time,name,ip,event) VALUES(?,?,?,?)")){q.setLong(1,now);q.setString(2,canonical(name));q.setString(3,ip);q.setString(4,event);q.executeUpdate();}
    historyCount++;historyWrites++;
    // Age cleanup is batched; size is a hard cap even under sustained traffic.
    if(historyCount>historyMax){try(var q=connection.prepareStatement("DELETE FROM login_history WHERE id IN (SELECT id FROM login_history ORDER BY id ASC LIMIT ?)")){q.setLong(1,historyCount-historyMax);historyCount-=q.executeUpdate();}}
    if(historyWrites%64==0)pruneHistory(now);
  }
  private void pruneHistory(long now) throws SQLException {
    try(var q=connection.prepareStatement("DELETE FROM login_history WHERE time<?")){q.setLong(1,now-historyRetention);q.executeUpdate();}
    try(var q=connection.prepareStatement("DELETE FROM login_history WHERE id IN (SELECT id FROM login_history ORDER BY id DESC LIMIT -1 OFFSET ?)")){q.setInt(1,historyMax);q.executeUpdate();}
    try(var s=connection.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM login_history")){historyCount=r.getLong(1);}
  }
  synchronized List<History> history(String name,int limit) throws SQLException {
    var rows=new ArrayList<History>();
    try(var q=connection.prepareStatement("SELECT time,ip,event FROM login_history WHERE name=? ORDER BY id DESC LIMIT ?")){q.setString(1,canonical(name));q.setInt(2,Math.min(50,Math.max(1,limit)));try(var r=q.executeQuery()){while(r.next())rows.add(new History(r.getLong(1),r.getString(2),r.getString(3)));}}
    return List.copyOf(rows);
  }
  @Override public synchronized void close() throws SQLException {connection.close();}
}


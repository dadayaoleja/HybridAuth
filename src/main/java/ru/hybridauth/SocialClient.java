package ru.hybridauth;
import java.util.function.Consumer;
interface SocialClient extends AutoCloseable {
  record Event(long user,String text,String action,Consumer<String> reply) {}
  boolean available();
  String linkUrl();
  String linkCommand(String code);
  void send(long user,String text,String ticket,String yes,String no,Runnable failure);
  @Override void close();
}

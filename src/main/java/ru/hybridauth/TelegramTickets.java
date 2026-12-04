package ru.hybridauth;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/** Short-lived, one-use capabilities tied to an exact connection and Telegram private user ID. */
final class TelegramTickets<T> {
  record Challenge<T>(T owner,long chat,String purpose,long deadline) {}
  record Offer<T>(T owner,String generation,long user) {}
  private static final class Link<T> {
    final T owner;final long deadline;final String generation=UUID.randomUUID().toString();long chat;
    Link(T owner,long deadline){this.owner=owner;this.deadline=deadline;}
  }
  private final Map<String,Challenge<T>> challenges=new HashMap<>();
  private final Map<String,Link<T>> links=new HashMap<>();
  private final int capacity;private final LongSupplier clock;private final SecureRandom random;
  private final PacketBudget linkGuesses;
  TelegramTickets(int capacity,LongSupplier clock){this(capacity,clock,5,20);}
  TelegramTickets(int capacity,LongSupplier clock,int guessRate,int guessBurst){this(capacity,clock,guessRate,guessBurst,new SecureRandom());}
  TelegramTickets(int capacity,LongSupplier clock,int guessRate,int guessBurst,SecureRandom random){this.capacity=capacity;this.clock=clock;this.random=random;linkGuesses=new PacketBudget(guessRate,guessBurst,()->clock.getAsLong()*1_000_000);}
  synchronized String link(T owner,long lifetime){
    prune();var previous=new HashSet<String>();links.entrySet().removeIf(e->{if(e.getValue().owner==owner){previous.add(e.getKey());return true;}return false;});if(size()>=capacity)return null;
    for(int tries=0;tries<100;tries++){String code=String.format(Locale.ROOT,"%06d",random.nextInt(1_000_000));if(!links.containsKey(code)&&!previous.contains(code)){links.put(code,new Link<>(owner,clock.getAsLong()+lifetime));return code;}}return null;
  }
  synchronized String linkGeneration(String code,T owner){var l=links.get(code);return l!=null&&l.owner==owner?l.generation:null;}
  synchronized Offer<T> offer(String token,long chat){prune();if(token==null||!token.matches("[0-9]{6}")||!linkGuesses.take())return null;var l=links.get(token);if(l==null||chat<=0||l.chat!=0)return null;l.chat=chat;return new Offer<>(l.owner,l.generation,chat);}
  synchronized T offerLink(String token,long chat){var offer=offer(token,chat);return offer==null?null:offer.owner;}
  synchronized long finishLink(String token,T owner){prune();var l=links.get(token);if(l==null||l.owner!=owner||l.chat<=0)return 0;links.remove(token);return l.chat;}
  synchronized long finishLink(String token,T owner,String generation,long expectedUser){prune();var l=links.get(token);if(l==null||l.owner!=owner||expectedUser<=0||l.chat!=expectedUser||!l.generation.equals(generation))return 0;links.remove(token);return l.chat;}
  synchronized String challenge(T owner,long chat,String purpose,long lifetime){prune();challenges.entrySet().removeIf(e->e.getValue().owner==owner&&e.getValue().purpose.equals(purpose));if(chat<=0||size()>=capacity)return null;String token=token();challenges.put(token,new Challenge<>(owner,chat,purpose,clock.getAsLong()+lifetime));return token;}
  synchronized Challenge<T> answer(String token,long chat){prune();var c=challenges.get(token);if(c==null||c.chat!=chat)return null;challenges.remove(token);return c;}
  synchronized void cancelChallenge(String token,T owner){var c=challenges.get(token);if(c!=null&&c.owner==owner)challenges.remove(token);}
  synchronized void cancel(T owner){links.entrySet().removeIf(e->e.getValue().owner==owner);challenges.entrySet().removeIf(e->e.getValue().owner==owner);}
  synchronized void clear(){links.clear();challenges.clear();}
  private int size(){return links.size()+challenges.size();}
  private void prune(){long now=clock.getAsLong();links.entrySet().removeIf(e->now>=e.getValue().deadline);challenges.entrySet().removeIf(e->now>=e.getValue().deadline);}
  private String token(){byte[] bytes=new byte[24];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
}

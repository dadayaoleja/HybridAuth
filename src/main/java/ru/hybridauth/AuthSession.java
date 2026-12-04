package ru.hybridauth;

import java.util.function.LongSupplier;

/** State belongs to a single connection, never to an IP address or a reusable username. */
final class AuthSession {
  private final long deadline;private final LongSupplier clock;
  private boolean closed,authenticated,busy;private int failures;
  AuthSession(long timeoutMillis,LongSupplier clock){this.clock=clock;deadline=clock.getAsLong()+timeoutMillis;}
  synchronized boolean begin(){if(!active()||authenticated||busy)return false;busy=true;return true;}
  synchronized void end(){busy=false;}
  synchronized boolean authenticate(){if(!active())return false;authenticated=true;busy=false;return true;}
  synchronized boolean active(){return !closed&&(authenticated||clock.getAsLong()<deadline);}
  synchronized boolean isAuthenticated(){return !closed&&authenticated;}
  synchronized boolean whileAuthenticated(Runnable action){if(closed||!authenticated)return false;action.run();return true;}
  synchronized boolean fail(int max){return ++failures>=max;}
  synchronized void close(){closed=true;busy=false;authenticated=false;}
}

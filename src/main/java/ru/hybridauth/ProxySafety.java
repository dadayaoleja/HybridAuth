package ru.hybridauth;

/** Concrete Velocity config exposes this switch, but ProxyConfig's public interface does not. */
final class ProxySafety {
  static void requireSafeLogging(Object config) throws ReflectiveOperationException {
    Object enabled=config.getClass().getMethod("isLogCommandExecutions").invoke(config);
    if(!Boolean.FALSE.equals(enabled))throw new IllegalStateException("Set advanced.log-command-executions=false: otherwise Velocity logs passwords");
    Object forwards=config.getClass().getMethod("isForwardCommandsIfRateLimited").invoke(config);
    if(!Boolean.FALSE.equals(forwards))throw new IllegalStateException("Set advanced.forward-commands-if-rate-limited=false: otherwise password commands can reach a backend");
  }
}

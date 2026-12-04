# Connecting game servers

[Русский](backends.md) · English

HybridAuth signs players in on Velocity, then connects them to the server named by `destination`. Set up forwarding so the backend receives the player's UUID, address, and profile from the proxy.

| Backend | Forwarding |
| --- | --- |
| Paper, Folia, Purpur | Use modern forwarding. In `config/paper-global.yml`, enable `proxies.velocity.enabled`, set the shared secret, and match `proxies.velocity.online-mode` to the proxy. |
| Fabric | Use modern forwarding with a compatible FabricProxy-Lite build. |
| Forge, NeoForge | Use modern forwarding with a compatible Proxy Compatible Forge release. Check your game version and mod set. |
| Sponge | Select modern forwarding if your release supports it. |
| Spigot | Use BungeeGuard on a restricted network. Spigot lacks modern forwarding. Use Paper if the same proxy needs modern forwarding for other backends. |

Velocity uses one forwarding mode per proxy. For modern forwarding, set `player-info-forwarding-mode = "modern"` in `velocity.toml` and use the same secret on each backend. Set `online-mode=false` on the game server and restrict connections to the proxy address. When the proxy and backend share a host, prefer a private or loopback bind where possible.

To check the setup, register a test player, sign in, and verify that the player reaches the destination. Reconnect and verify that the UUID stays the same. If you enable Minecraft account verification, repeat with a licensed account. Test each backend configuration separately.

[Velocity forwarding guide](https://docs.papermc.io/velocity/player-information-forwarding/) · [Securing backend servers](https://docs.papermc.io/velocity/security/) · [Proxy Compatible Forge](https://github.com/adde0109/Proxy-Compatible-Forge)

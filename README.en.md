# HybridAuth


<img src="docs/hybridauth-icon.png" alt="HybridAuth" width="128">
[Русский](README.md) · English

HybridAuth handles sign-in for Minecraft Java servers behind Velocity. Players enter their password in a built-in Minecraft dialog and stay in Limbo until they sign in. You can also enable verified Minecraft accounts, saved sessions, and confirmation through Telegram, Discord, or VK.

## Requirements

- **Proxy:** Velocity with native dialog packet support. The build uses Velocity API `4.3.2-20261110.152832-4` and LimboAPI `1.1.26`.
- **Players:** Minecraft Java 1.21.6–1.21.11 or 26.1–26.3. Clients need no mod for the login dialog.
- **Java:** JDK 25 for the proxy and the Maven build.
- **Game servers:** Paper, Folia, Purpur, Fabric, Forge, NeoForge, Sponge, and Spigot can sit behind Velocity with the right forwarding setup. See [backend setup](docs/backends.en.md).

Install HybridAuth on Velocity. BungeeCord, Waterfall, direct Bukkit logins, and Bedrock would require separate implementations.

## Install

1. Download the JAR from [Releases](https://github.com/x-peria15-svg/HybridAuth/releases). Put the JAR and a compatible LimboAPI build in Velocity's `plugins/` directory.
2. Before starting Velocity, edit the `[advanced]` section of `velocity.toml`. Set `log-command-executions = false` and `forward-commands-if-rate-limited = false`.
3. Configure forwarding on Velocity and the game servers. Restrict backend ports so players connect through the proxy.
4. Start Velocity. In `plugins/hybridauth/config.properties`, set `destination` to a server registered with the proxy. The default name is `lobby`.
5. Restart Velocity after editing the config. Check registration and returning-player sign-in using test accounts.

[Sign-in and integration settings](docs/configuration.en.md)

## Use English or Russian

Set `language=en` for English or `language=ru` for Russian, then restart Velocity. This setting applies to the whole proxy, including dialogs, player messages, and bot replies. Russian is the default.

Existing `message.*` overrides still apply in Russian. For English, add keys such as `en.message.dialog-login-button=Continue`. Use `en.telegram.text.*` or `en.social.text.*` for bot replies. The [English catalog](src/main/resources/messages-en.properties) lists the available keys. The [main config](src/main/resources/config.properties) lists command aliases, permissions, timeouts, and other settings.

| Command | Use |
| --- | --- |
| `/changepassword` | Change a password. |
| `/authlogout` | Remove the saved session. |
| `/premium` | Manage automatic sign-in with a verified Minecraft account. |
| `/authtelegram`, `/authdiscord`, `/authvk` | Link or manage a provider. |
| `/authhistory` | View sign-in history with the required permission. |
| `/ha-reset`, `/ha-delete` | Administer HybridAuth accounts. |

The Minecraft text field shows characters as you type. Keep your screen private when entering a password.

![HybridAuth registration dialog in Minecraft Java 26.3 with Russian selected](docs/registration.png)

## Build and update

Run `mvn -B clean verify` with JDK 25. Maven runs the tests and writes the plugin JAR to `target/`. Before updating an existing proxy, stop it and back up the HybridAuth data directory. Test the upgrade against a copy of that data.

Set bot tokens in `HYBRIDAUTH_TELEGRAM_TOKEN`, `HYBRIDAUTH_DISCORD_TOKEN`, and `HYBRIDAUTH_VK_TOKEN`. Keep tokens, forwarding secrets, and the SQLite database out of your repository.

For bug reports, include the Minecraft, Velocity, LimboAPI, and backend versions. Report security issues through [private vulnerability reporting](SECURITY.md). Licensed under [Apache-2.0](LICENSE).

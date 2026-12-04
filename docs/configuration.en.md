# HybridAuth configuration

[Русский](configuration.md)

Edit `plugins/hybridauth/config.properties` on the proxy. The [bundled config](../src/main/resources/config.properties) lists defaults and individual keys. Restart Velocity after editing. Missing keys are added at startup and existing settings are preserved.

## Password sign-in

```properties
limbofilter.enabled=false
premium.enabled=false
sessions.enabled=false
registration.enabled=true
password-change.enabled=true
```

Turn off the Telegram, Discord, or VK integrations you do not use. Before turning off a provider with linked accounts, let players unlink through the running bot or reset their links from the console. Otherwise, those accounts are blocked from signing in. Legacy accounts without a password hash may need an administrator to reset the password.

| Setting | What it does |
| --- | --- |
| `limbofilter.enabled` | Sends offline connections to a captcha through LimboFilter. With `false`, HybridAuth does not invoke LimboFilter. Disable its own automatic filtering separately if it is configured to run on its own. |
| `limbofilter.challenge-linked` | Also challenges offline accounts with a Telegram or Discord link when captcha is enabled. By default, these accounts use link verification and bot confirmation. |
| `premium.enabled` | Enables automatic sign-in with a verified Minecraft account. Turning it off keeps saved opt-ins in the database. |
| `premium.enrollment-enabled` | Allows new opt-ins. Existing opt-ins still work while `premium.enabled=true`. |
| `premium.enrollment-seconds` | Time to reconnect with a licensed client when enrolling, from 30 to 600 seconds. |
| `registration.enabled`, `password-change.enabled` | Control new accounts and password changes independently. |
| `sessions.enabled`, `sessions.duration-seconds` | Control saved sign-in by username and IP. Disable sessions to require a password every time. |
| `telegram.enabled`, `discord.enabled`, `vk.enabled` | Start each bot independently. Each provider has separate enrollment, permissions, timeouts, and a `passwordless` setting. |
| `lockout.enabled`, `history.enabled` | Control failed-attempt lockouts and sign-in history. |
| `display.reminder-enabled`, `display.actionbar-enabled`, `display.title-enabled` | Toggle sign-in reminders, action-bar text, and titles. |
| `language`, `message.*`, `en.message.*`, `dialog.width`, `lobby.*` | Set the language, wording, form width, and Limbo appearance. |
| `commands.*`, `admin.*`, `destination` | Set command names, admin permissions, and the destination server. |

The Minecraft dialog and the login check before backend transfer are required. The old `dialog.enabled` key is kept for compatibility. It does not enable password entry in chat.

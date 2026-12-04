# Настройки HybridAuth

[English](configuration.en.md)

Рабочий файл — `plugins/hybridauth/config.properties` на прокси. [Полный шаблон](../src/main/resources/config.properties) содержит все ключи и значения по умолчанию. Прокси читает конфиг при запуске. Отсутствующие параметры добавляются автоматически, существующие значения сохраняются.

## Вход только по паролю

```properties
limbofilter.enabled=false
premium.enabled=false
sessions.enabled=false
registration.enabled=true
password-change.enabled=true
```

Выключи `telegram.enabled`, `discord.enabled` и `vk.enabled`, если интеграции не используются. Если у игроков уже есть привязки, сначала дай им отключить привязку в работающем боте либо сбрось её из консоли. Иначе вход для этих аккаунтов будет заблокирован. Старым аккаунтам без хеша пароля может потребоваться сброс пароля администратором.

## Переключатели

| Ключ | Что меняет |
| --- | --- |
| `limbofilter.enabled` | Отправляет offline-подключения на капчу через установленный LimboFilter. При `false` HybridAuth не вызывает LimboFilter. Если LimboFilter сам отправляет игроков на капчу, отключи его автозапуск по его настройкам. |
| `limbofilter.challenge-linked` | При включённой капче требует её и от offline-аккаунтов с привязанным Telegram или Discord. По умолчанию эти аккаунты проходят проверку привязки и подтверждение бота. |
| `premium.enabled` | Отключает или включает лицензионный автовход на всём прокси. Отключение сохраняет существующие opt-in в базе. |
| `premium.enrollment-enabled` | Разрешает новые подключения автовхода. При `false` существующие opt-in продолжают работать, пока `premium.enabled=true`. |
| `premium.enrollment-seconds` | Время на повторный вход с лицензионного клиента при подключении автовхода, 30–600 секунд. |
| `registration.enabled`, `password-change.enabled` | Разрешают регистрацию новых игроков и смену пароля независимо. |
| `sessions.enabled`, `sessions.duration-seconds` | Включают и ограничивают сохранённый вход по нику и IP. Отключи сеансы, если нужен пароль при каждом входе. |
| `telegram.enabled`, `discord.enabled`, `vk.enabled` | Запускают нужного бота. У каждого отдельно настраиваются новые привязки, права, таймауты и режим `passwordless`. |
| `lockout.enabled`, `history.enabled` | Управляют блокировкой после ошибок и журналом входов. |
| `display.reminder-enabled`, `display.actionbar-enabled`, `display.title-enabled` | Управляют подсказками, строкой действия и заголовком. |
| `language`, `message.*`, `en.message.*`, `dialog.width`, `lobby.*` | Настраивают язык, тексты, ширину формы и оформление Limbo. |
| `commands.*`, `admin.*`, `destination` | Настраивают имена команд, административные права и сервер назначения. |

Встроенный диалог и проверка входа перед переходом на игровой сервер обязательны. `dialog.enabled` сохранён для совместимости со старым конфигом. Парольный чат этим ключом не включается.

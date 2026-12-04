# Подключение игровых ядер

HybridAuth выполняет авторизацию в Limbo на Velocity. После входа он соединяет игрока с сервером `destination`. Серверу назначения нужен совместимый с Velocity способ принять профиль, UUID и адрес игрока.

| Ядро | Настройка |
| --- | --- |
| Paper, Folia, Purpur | Modern forwarding. В `config/paper-global.yml` включите `proxies.velocity.enabled`, укажите общий secret и согласуйте `proxies.velocity.online-mode` с прокси. |
| Fabric | Modern forwarding через FabricProxy-Lite для версии вашего сервера. |
| Forge и NeoForge | Modern forwarding через совместимый релиз Proxy Compatible Forge. Наличие релиза и совместимость модов проверяйте для конкретной версии игры. |
| Sponge | Modern forwarding в конфигурации Sponge, если выбранный релиз его поддерживает. |
| Spigot | Используйте BungeeGuard и защищённую сеть. Spigot не принимает modern forwarding. Для общей сети с ядрами, требующими modern, проще использовать Paper вместо Spigot. |

Velocity применяет один режим forwarding ко всему экземпляру прокси. Для modern задайте `player-info-forwarding-mode = "modern"` и сохраните секрет в файле Velocity. Для проксируемого игрового сервера задайте `online-mode=false` и ограничьте вход только адресом прокси. При размещении на одной машине предпочтительны локальные привязки портов. Секреты из примеров следует генерировать заново для каждой сети.

Проверка после настройки: новый игрок видит диалог, после входа попадает в выбранное лобби, а UUID остаётся одинаковым при переподключении. Повторите с лицензионным аккаунтом, если включён соответствующий режим. Таблица отражает способы подключения Velocity. Для каждого ядра нужен отдельный игровой тест.

[Настройка forwarding](https://docs.papermc.io/velocity/player-information-forwarding/) · [Защита backend-серверов](https://docs.papermc.io/velocity/security/) · [Proxy Compatible Forge](https://github.com/adde0109/Proxy-Compatible-Forge)

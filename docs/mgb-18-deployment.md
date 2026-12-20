# Выкладка Magnetto MCP

На VPS развёрнута тестовая сборка `90af07f9eb75abc92e4af4fe08cdf59d1bfe08cc` из ветки `MGB-18`, основанной на `MGB-17`. [Запуск GitHub Actions](https://github.com/tishin-serg/magnetto/actions/runs/50638913452)

- `mvnw.cmd -B verify` прошёл 183 теста. MCP прошёл три теста и проверку реального транспорта Streamable HTTP.
- На VPS MCP обнаружил 11 инструментов. Поиск одного фильма вернул по одному совпадению в домашней и S3-медиатеках, обе ссылки сформированы.
- Плагин Magnetto подключён в личном ChatGPT через отдельный Secure MCP Tunnel. В новом веб-чате инструмент `search_library` нашёл фильм в домашней медиатеке и вернул размер 3,14 ГБ. Для проверки использовался поиск.
- Адаптер `magnetto-mcp.service` и туннель `magnetto-mcp-tunnel.service` включены при загрузке сервера. Оба слушают только loopback. Туннель ждёт запуска адаптера перед подключением. После перезапуска сервисов `/readyz` вернул `ready`, а `/actuator/health` бота вернул `UP`.
- Служебные настройки лежат в каталоге `/etc/magnetto` на VPS. Образ предыдущей сборки сохранён под тегом `torrentbot-bot-app:rollback-mgb-18`.

# Жорик 2.0

Персональный голосовой ИИ-ассистент для Android (русский язык, мужской голос).

Архитектура и статус функций: см. `docs/`.

Стек: Kotlin, Jetpack Compose, Room, Foreground Service, Android Keystore.

## GitHub-команды Жорика

- **`/jorik-test`** — запускает только read-only проверки подключения к Groq API и работы OpenCode с Groq. Команда не запускает coding task, не изменяет файлы репозитория, не создаёт ветки, коммиты или Pull Request.
- **`/jorik <задача>`** — передаёт описание задачи coding agent. Агент выполняет работу в отдельной ветке вида `agent/<short-task-slug>`, проверяет diff, коммитит изменения и открывает Pull Request в default branch. Автоматическое слияние запрещено: PR должен быть проверен и слит человеком.

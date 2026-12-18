# Жорик 2.0

Персональный голосовой ИИ-ассистент для Android (русский язык, мужской голос).

Архитектура и статус функций: см. `docs/`.

Стек: Kotlin, Jetpack Compose, Room, Foreground Service, Android Keystore.

## GitHub-команды Жорика

- `/jorik-test` — выполняет только read‑only проверки Groq API и OpenCode, без изменений репозитория.
- `/jorik` — выполнение задачи coding agent в отдельной ветке `agent/<short-task-slug>` с созданием PR в default branch; автоматическое слияние запрещено.

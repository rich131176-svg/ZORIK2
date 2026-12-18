# Жорик: Tavily proxy (Cloudflare Workers)

Этот небольшой Worker выносит запросы к Tavily с Android-телефона на серверную сторону. Автоматическое развёртывание выполняется только при наличии всех четырёх GitHub Actions secrets. Ключ Tavily хранится только в Cloudflare Worker Secrets и не попадает в APK или ответы API.

## Требуемые секреты

В Cloudflare Dashboard → Workers & Pages → zhorik-tavily-proxy → Settings → Variables and Secrets добавьте:

- `TAVILY_API_KEY` — действующий ключ Tavily.
- `ZHORIK_PROXY_TOKEN` — длинный случайный токен, который будет использовать приложение для авторизации на прокси.

Оба значения задаются как **Secret**, не как обычные переменные. Не добавляйте их в Git.

## Автоматическое развёртывание через GitHub Actions

В репозитории GitHub откройте **Settings → Secrets and variables → Actions** и добавьте четыре Repository secrets:

- `CLOUDFLARE_API_TOKEN` — Cloudflare API Token для нужного аккаунта с правами Workers Scripts: Edit и Account Settings: Read.
- `CLOUDFLARE_ACCOUNT_ID` — Account ID Cloudflare.
- `TAVILY_API_KEY` — действующий ключ Tavily.
- `ZHORIK_PROXY_TOKEN` — длинный случайный токен для приложения.

После добавления секретов повторно запустите последний workflow **Tavily proxy validation** через Actions → нужный run → Re-run jobs. Он сначала выполнит проверки, затем создаст временный JSON-файл с правами доступа только для runner и развернёт Worker вместе с обоими зашифрованными secrets одной операцией. Файл удаляется после завершения шага. Если секреты ещё не добавлены, шаги развёртывания будут пропущены, а проверка кода всё равно выполнится. Развёртывание разрешено только для доверенного push в ветку `stage-5-cloudflare-proxy`, но никогда для pull request.

## Развёртывание вручную (альтернатива)

Из каталога `infra/tavily-proxy`:

```sh
npm install --save-dev wrangler
npx wrangler secret put TAVILY_API_KEY
npx wrangler secret put ZHORIK_PROXY_TOKEN
npx wrangler deploy
```

Cloudflare выдаст URL вида `https://zhorik-tavily-proxy.<account>.workers.dev`. Endpoint поиска: `/search`.

## Проверка

```sh
curl -i 'https://zhorik-tavily-proxy.<account>.workers.dev/search' \
  -H 'Authorization: Bearer <ZHORIK_PROXY_TOKEN>' \
  -H 'Content-Type: application/json' \
  --data '{"query":"OpenAI official website"}'
```

Успешный ответ содержит `results` с полями `title`, `url`, `published_date`, `content`.

## Подключение Android-клиента

После развёртывания Worker и проверки curl:

1. Откройте в Жорике **Настройки → Поиск в интернете (Tavily)**.
2. В поле URL укажите полный адрес, например `https://zhorik-tavily-proxy.<account>.workers.dev/search`.
3. Введите значение секрета `ZHORIK_PROXY_TOKEN`.
4. Нажмите **Сохранить настройки прокси**.

Приложение хранит URL и токен через `SecretStore` (AES-GCM с ключом Android Keystore). При настроенном прокси запросы идут только через Worker; прямой запрос к Tavily с телефона не используется. Если прокси не настроен, сохраняется прежний прямой режим.

Токен вводится пользователем после установки приложения, он не вшивается в APK. Для публичного распространения приложения рекомендуется заменить общий статический токен на отдельную авторизацию пользователей с ограничением частоты запросов и ротацией токенов.

## Безопасность

- Только POST на `/search`.
- Обязательная Bearer-аутентификация отдельным секретом.
- Ограничение поискового запроса 500 символами.
- Тайм-аут обращения к Tavily 20 секунд.
- Не возвращаются upstream HTML-страницы, заголовки CloudFront или секреты.
- Ответы не кэшируются.

Worker нельзя считать готовым к эксплуатации, пока оба секрета не заданы и endpoint не прошёл проверку. Не публикуйте proxy token в репозитории, APK открытым текстом или скриншотах.


Deployment note: the Worker deployment workflow runs on pushes to `stage-5-cloudflare-proxy` when files under this directory change; pull requests run validation only.

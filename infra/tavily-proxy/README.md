# Жорик: Tavily proxy (Cloudflare Workers)

Этот небольшой Worker выносит запросы к Tavily с Android-телефона на серверную сторону. Ключ Tavily хранится только в Cloudflare Worker Secrets и не попадает в APK или ответы API.

## Требуемые секреты

В Cloudflare Dashboard → Workers & Pages → zhorik-tavily-proxy → Settings → Variables and Secrets добавьте:

- `TAVILY_API_KEY` — действующий ключ Tavily.
- `ZHORIK_PROXY_TOKEN` — длинный случайный токен, который будет использовать приложение для авторизации на прокси.

Оба значения задаются как **Secret**, не как обычные переменные. Не добавляйте их в Git.

## Развёртывание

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

## Безопасность

- Только POST на `/search`.
- Обязательная Bearer-аутентификация отдельным секретом.
- Ограничение поискового запроса 500 символами.
- Тайм-аут обращения к Tavily 20 секунд.
- Не возвращаются upstream HTML-страницы, заголовки CloudFront или секреты.
- Ответы не кэшируются.

Worker нельзя считать готовым к эксплуатации, пока оба секрета не заданы и endpoint не прошёл проверку. Не публикуйте proxy token в репозитории, APK открытым текстом или скриншотах.

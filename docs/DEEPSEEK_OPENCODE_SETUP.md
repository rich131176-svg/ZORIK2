# Coding agents for Жорик (ZORIK2)

The repository keeps two independent coding-agent providers:

- **Groq**: existing default/free-tier workflow. Use `/jorik-test` and `/jorik task`.
- **DeepSeek**: separate API workflow. Use `/jorik-deepseek-test` for a no-token authentication/model-list check, or `/jorik-deepseek task` to run a coding task.

## DeepSeek setup

The workflow expects a GitHub Actions repository secret named exactly `DEEPSEEK_API_KEY`. Store the key only in GitHub Settings → Secrets and variables → Actions. Never commit it, paste it into issue comments, print it in logs, or send it in chat.

The repository previously had a DeepSeek setup in PR #14. GitHub does not reveal secret values through the repository API, so the current presence of the Actions secret cannot be confirmed by read-only repository inspection. The `/jorik-deepseek-test` command checks whether Actions can access the secret and calls `GET https://api.deepseek.com/models`. This validates key acceptance and model availability without generating tokens or spending API balance. It does not prove that the account has a positive balance.

## Model and endpoint

OpenCode uses the official OpenAI-compatible endpoint `https://api.deepseek.com` and model ID `deepseek/deepseek-flash`. DeepSeek currently documents the API model name as `deepseek-flash`, served by the current V4.1 Flash release. See https://api-docs.deepseek.com/quick_start/pricing/ and https://api-docs.deepseek.com/.

Groq remains the default model in `opencode.json`. DeepSeek is an additional provider and does not replace Groq or alter the Android app.

## Safe workflow

For DeepSeek tasks, the workflow creates an isolated `agent/deepseek-*` branch. OpenCode edits files but is not allowed to run Git operations. The workflow validates changed paths and whitespace, then commits, pushes, and opens a PR. It never merges automatically.

A successful `/jorik-deepseek-test` is a no-billing connectivity check. A real coding task calls the model and is billed according to DeepSeek's current API pricing and account balance. Do not run a task until the no-token test succeeds and spending is explicitly accepted.

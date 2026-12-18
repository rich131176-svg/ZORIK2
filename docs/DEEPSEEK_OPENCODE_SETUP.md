# DeepSeek in GitHub Codespaces with OpenCode

This repository supports OpenCode locally in Codespaces and a separate GitHub Actions coding agent. The API key is never stored in Git.

## 1. Codespaces secret (local use)

Create a personal GitHub Codespaces secret named `DEEPSEEK_API_KEY` and give it access to `rich131176-svg/ZORIK2`. Paste the key only into GitHub's secret-value field. Never put it in a source file, commit, terminal command, screenshot, or chat.

If the secret was added while a Codespace was already running, stop that Codespace and start it again.

## 2. Verify the Codespaces secret without displaying it

```bash
if [ -n "${DEEPSEEK_API_KEY:-}" ]; then
  echo "DEEPSEEK_API_KEY is available"
else
  echo "DEEPSEEK_API_KEY is missing"
fi
```

## 3. Local OpenCode

Install OpenCode CLI v2:

```bash
curl -fsSL https://opencode.ai/v2/install | bash
```

Start it from the repository root with `opencode`. Connect DeepSeek with `/connect` if needed and select an available DeepSeek model with `/models`.

The root `opencode.json` declares `DEEPSEEK_API_KEY` as the DeepSeek provider credential environment variable. The actual key remains in the Codespaces secret store.

## 4. One-time setup for remote coding tasks

After this pull request is merged:

1. Open the repository's **Settings → Secrets and variables → Actions**.
2. Create a repository Actions secret named exactly `DEEPSEEK_API_KEY`, using the same DeepSeek API key. This is separate from the Codespaces secret. The key is entered directly into GitHub and is never sent to ChatGPT or committed.
3. No other setup is needed for routine tasks.

The workflow `.github/workflows/deepseek-agent.yml` accepts a comment beginning with `/jorik ` from the repository owner. It runs OpenCode on a GitHub-hosted runner, works on a new branch, runs relevant checks, and opens a pull request. It is not allowed to push to or merge the default branch.

## 5. Notes

- This setup is for the coding agent, not a DeepSeek provider inside the Android APK.
- API requests are billed by DeepSeek according to the account's current API pricing and balance.
- Never commit the API key. If it is exposed, revoke it and create a replacement.

# DeepSeek in GitHub Codespaces with OpenCode

This repository can be opened in OpenCode and edited with the DeepSeek API. The API key is deliberately **not** stored in Git.

## 1. Codespaces secret

Create a personal GitHub Codespaces secret with this exact name:

`DEEPSEEK_API_KEY`

Give it access to `rich131176-svg/ZORIK2`. Paste the API key only into GitHub's secret-value field. Never put it in a source file, commit, terminal command, screenshot, or chat.

If the secret was added while a Codespace was already running, stop that Codespace and start it again.

## 2. Verify the secret without displaying it

In the Codespaces terminal run:

```bash
if [ -n "${DEEPSEEK_API_KEY:-}" ]; then
  echo "DEEPSEEK_API_KEY is available"
else
  echo "DEEPSEEK_API_KEY is missing: check the secret name and repository access, then stop and restart this Codespace"
fi
```

Do not run `echo "$DEEPSEEK_API_KEY"`: that would print the secret.

## 3. Install and start OpenCode

Install the current OpenCode CLI (v2):

```bash
curl -fsSL https://opencode.ai/v2/install | bash
```

Then start it from the repository root:

```bash
opencode
```

The root `opencode.json` declares `DEEPSEEK_API_KEY` as the DeepSeek provider credential environment variable. The actual key remains in the Codespaces secret store. The model is intentionally not pinned in the config: choose an available DeepSeek model from OpenCode's live catalog with `/models`.

If DeepSeek is not already connected, use `/connect`, choose **DeepSeek**, and follow the credential prompt. Do not paste the key into chat or Git.

## 4. First safe task

Ask OpenCode to inspect the repository and report:
- the current branch and working-tree state;
- the app architecture and build commands;
- any failing tests or build issues.

Do not ask it to merge changes into `main` or create a release until the proposed diff has been reviewed.

## Notes

- This setup is for the **coding agent in Codespaces**, not a DeepSeek provider inside the Android app.
- API requests are billed by DeepSeek according to the account's current API pricing and balance.
- The API key must never be committed. If it is ever exposed, revoke it and create a replacement.

# DeepSeek in GitHub Codespaces with OpenCode

This repository can be opened in OpenCode and edited with the DeepSeek API. The API key is deliberately **not** stored in Git.

## 1. Codespaces secret

Create a personal GitHub Codespaces secret with this exact name:

`DEEPSEEK_API_KEY`

Give it access to `rich131176-svg/ZORIK2`. Paste the API key only into GitHub's secret-value field. Never put it in a source file, commit, terminal command, screenshot, or chat.

If the secret was added while a Codespace was already running, stop that Codespace and start it again. GitHub documents that newly added Codespaces secrets become available to an existing Codespace after it is stopped and restarted.

## 2. Verify the secret without displaying it

In the Codespaces terminal run:

```bash
if [ -n "${DEEPSEEK_API_KEY:-}" ]; then
  echo "DEEPSEEK_API_KEY is available"
else
  echo "DEEPSEEK_API_KEY is missing: check the secret name, repository access, then stop and restart this Codespace"
fi
```

Do not run `echo "$DEEPSEEK_API_KEY"`: that would print the secret.

## 3. Install and start OpenCode

In the Codespaces terminal:

```bash
curl -fsSL https://opencode.ai/install | bash
```

Then start it from the repository root:

```bash
opencode
```

The root `opencode.json` selects `deepseek/deepseek-v4.1-flash` from OpenCode's provider catalog and declares `DEEPSEEK_API_KEY` as the provider credential environment variable. DeepSeek's direct API model name is `deepseek-flash`; OpenCode uses its own catalog model ID. The key itself remains in the Codespaces secret store.

If OpenCode asks for a provider login despite the environment variable being present, use `/connect`, choose **DeepSeek**, and follow its credential prompt. Then use `/models` to select `deepseek/deepseek-v4.1-flash`.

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

# Agent Smoke Test 2 – Coding‑Agent Workflow

This document describes the automated workflow that runs when a coding‑agent task is executed in the repository.

## 1. Task Intake

1. **User opens an issue** or otherwise triggers a coding‑agent request.
2. The request is parsed for:
   - The exact file(s) the user wants to modify (strict allow‑list).
   - Any additional constraints (e.g., *do not switch branches*, *no git commands*).
3. The parsed intent is handed to the **coding‑agent**.

## 2. Isolated Branch Creation

- The workflow creates a temporary branch named `agent/<short‑task‑slug>` (e.g., `agent/fix‑null‑pointer`).
- All subsequent tool actions (read, edit, write, etc.) are performed on this branch only.
- The agent **must not** switch branches or run any git commands; the workflow handles that automatically.

## 3. Allowed‑File Scope Validation

- The agent receives a strict allow‑list of file paths (the ones quoted in back‑ticks by the user).
- The agent is permitted to read **any** file, but may **write or edit only** the files explicitly listed.
- Any attempt to modify a non‑allowed path results in the workflow aborting the task.

## 4. Automated Pull Request Creation

1. After the agent finishes its edits, the workflow:
   - Commits the changes on the isolated branch.
   - Opens a **pull request** targeting the repository's default branch.
2. The PR includes:
   - A description summarising the task and the files changed.
   - Labels such as `agent‑generated` for easy filtering.
3. Human reviewers are expected to review the PR before it is merged.

## 5. What the Agent Must Not Do

- Run any `git` commands (checkout, commit, push, merge, etc.).
- Modify files outside the allow‑list.
- Create additional branches or delete the isolated branch.
- Directly push changes to the main branch.

---
*This workflow ensures reproducibility, safety, and a clear audit trail for all coding‑agent contributions.*

# Agent Smoke Test Documentation

This document outlines the automated workflow that validates an OpenCode agent's ability to edit a repository safely. It covers three main stages:

1. **Task Intake** – how a user‑provided task description is received and parsed.
2. **Isolated Branch Creation** – the generation of a temporary `agent/<short‑task‑slug>` branch where the agent makes its edits.
3. **Pull Request Review** – how the workflow validates the changes before a PR is opened.

---

## 1. Task Intake

- The user submits a request specifying the exact file(s) to modify, often with a back‑ticked path and clear instructions.
- The agent validates the request, ensuring:
  - Only the listed files are touched.
  - No git‑changing commands (e.g., `git commit`, `git push`) are executed.
  - No external secrets or credentials are exposed.
- The request is parsed into a concise plan, and any ambiguous points are resolved with a `question` tool before proceeding.

---

## 2. Isolated Branch Creation

- An **isolated branch** named `agent/<short‑task‑slug>` is created automatically by the surrounding workflow (the agent never runs git commands directly).
- All file reads, writes, and tool executions happen **only on this branch**.
- The branch is a short‑lived workspace; after the agent finishes its edits, the workflow runs any required checks (e.g., linting, tests).
- If the agent attempts to modify a disallowed path, the workflow aborts and reports an error.

---

## 3. Pull Request Review

- Once the agent’s changes are written, the workflow:
  1. Runs the repository’s CI checks on the isolated branch.
  2. Generates a **pull request** against the target base branch.
  3. Adds a comment summarizing the agent’s actions and any open questions that were answered.
- Human reviewers can inspect the diff, verify that only the intended files were touched, and approve or reject the PR.
- After approval, the PR is merged by the workflow, and the temporary branch is deleted.

---

## Summary

The smoke‑test workflow guarantees that an OpenCode agent:
- Receives a clear, constrained task.
- Operates exclusively on an isolated branch.
- Produces a PR that can be safely reviewed and merged.

This ensures reproducible, auditable changes while preventing accidental repository modifications.

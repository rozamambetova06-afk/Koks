# Absolute — product and implementation plan

## North star
Absolute should feel like one capable assistant, not a collection of disconnected utilities. The user gives a goal in Russian; Absolute clarifies only essential missing details, makes a plan, performs permitted work, checks outcomes, and remembers durable project context with user control.

## What exists in the current baseline
- Native Android Activity UI.
- Pemius chat-completions request using the configured model.
- Local chat history.
- Speech recognition through Android's installed recognizer.
- Android Text-to-Speech playback.
- API key encrypted with Android Keystore.
- GitHub Actions debug APK workflow.

## Important current gaps
- The chat request is text-only; attachments are not implemented.
- There is no model tool-call loop or local tool executor.
- There is no in-app GitHub authorization or repository client.
- There is no backend credential broker.
- There is no user-controlled long-term memory system.
- There is no verified build-status/artifact screen.
- The current UI is a single Activity and needs a maintainable feature structure.

## Target experience
### Chat
- Fast first response, with streaming when the selected provider supports it.
- Stop generation, retry, edit/resend, copy, share, and message feedback.
- Conversation search, pinning, archive, export, and deletion.
- Clear model/provider selection and transparent usage/cost information where available.

### Attachments and multimodal
- Attach photos, videos, PDFs, and common documents from Android's system pickers.
- Show previews, filenames, sizes, upload progress, and remove controls before sending.
- Resize/compress images appropriately; avoid silently uploading large videos.
- Send media only through a provider/model endpoint that explicitly supports that media type.
- If the configured endpoint is text-only, explain the limitation instead of pretending the model saw the attachment.

### Voice
- Push-to-talk and hands-free mode as separate user-controlled modes.
- Interrupt speech playback immediately.
- Configurable voice, speed, and auto-speak.
- Graceful fallback when speech services are unavailable.

### Agent / tools
- Typed tool definitions with JSON input/output schemas.
- Model-driven loop: model response -> validate tool call -> permission check -> execute -> append result -> continue.
- Per-tool allow/ask/deny policy; dangerous actions always require confirmation.
- Execution timeouts, maximum steps, cancellation, progress events, and audit history.
- Initial tools: app navigation, notes/tasks, file inspection, GitHub read operations, then branch-scoped writes and Actions workflows.
- Do not implement shell execution on the phone as an unrestricted tool.

### GitHub workspace
- Secure account connection using a supported OAuth/GitHub App design; do not embed a PAT or client secret in the APK.
- Repository picker, file tree, file viewer, code search, and change preview.
- Work on a new branch by default.
- Show exact diff and ask before commit/push/PR creation; never force-push.
- Build tab shows Actions state, failed step, logs, and APK artifacts.
- Only display a download action when GitHub confirms the artifact exists and is accessible.

### Memory and personal workspace
- Separate short-term conversation context from durable memory.
- Save only useful durable facts and project decisions; let the user inspect, edit, and request forgetting.
- Keep provenance (where a memory came from) and avoid storing secrets or sensitive data.
- Projects contain goals, decisions, files, tasks, and recent status.
- Convert goals into plans and next actions; let the user approve reminders/schedules.

## Delivery sequence
1. Stabilize the baseline: build reproducibly, add tests, improve error/cancellation handling, and split MainActivity into maintainable components.
2. Improve chat ergonomics: stop/retry/copy/edit, conversation management, robust scrolling, and responsive input.
3. Add real attachment selection and previews; connect only to a confirmed multimodal provider endpoint.
4. Add secure backend and provider abstraction; keep secrets out of the APK.
5. Add agent runtime and safe tool execution.
6. Add GitHub workspace with branch-first workflow and explicit confirmations.
7. Add Actions monitoring and verified APK artifacts.
8. Add user-controlled long-term memory and personal workspace.
9. Polish accessibility, performance, low-bandwidth behavior, and release signing/update flow.

## Acceptance standard
A feature is complete only when the real end-to-end path works, failure and cancellation states are handled, secrets are protected, and verification evidence exists. A UI mock or a successful GitHub commit alone is not proof that the Android feature works.

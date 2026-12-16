# Absolute Development Engine — implementation status

## Added in this branch
- GitHub connection entry point in the Android chat header.
- GitHub fine-grained token is encrypted with a device-bound Android Keystore AES/GCM key.
- GitHub REST workspace client: list repositories, create branches, read/write text files, open pull requests, dispatch Actions workflows and inspect recent runs.
- Bounded agent tool executor with a JSON tool catalog. It blocks writes to main/master and requires an explicit approval flag for repository writes, pull requests and builds.
- Local structured memory store for user-approved facts, goals, preferences, project notes and tasks (up to 200 entries).
- CI workflow is configured for pushes to feature branches and pull requests, with unit-test and APK-build steps plus a downloadable artifact.

## Not yet complete or verified
- The model chat loop is still text-only and does not yet invoke the new tool executor. The GitHub screen currently verifies repository access; it is not yet a full visual project browser/editor.
- Fine-grained GitHub token entry is a temporary MVP connection method. A production release should use a backend broker / GitHub App authorization flow so users do not have to create and paste tokens.
- No end-to-end Android build has yet been confirmed for this branch. Do not distribute an APK until GitHub Actions reports success and the artifact is checked.
- The memory store has no management UI and is not yet injected into the model context.
- Image/video/document attachment picker and multimodal upload are not yet implemented.
- Full real-time voice, streaming, build-log UI, artifact download UI, task planner, scheduled reminders, and other personal-assistant modules remain to be integrated.

## Security rules
- Restrict a fine-grained token to selected repositories. Grant only the permissions needed: Metadata read, Contents read/write, Pull requests read/write, Actions read/write.
- Never put credentials in source code or logs.
- Keep all generated work on feature branches; review diffs before opening or merging a pull request.
- Require explicit user confirmation before writes, workflow dispatches, publishing, deletion or merging.

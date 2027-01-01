# Droidance Roadmap

This file records the agreed assistant-upgrade sequence.

## Batch 1 (0.6.6): reliable personal assistant (shipped)

1. **Interruptible and recoverable long tasks**
   - Durable checkpoints and task review.
   - User actions to continue, retry the failed step, or skip it.
2. **Teach once, reuse as a skill**
   - Record manual demonstrations with target app/version provenance.
   - Turn a completed demonstration into a draft skill and reusable workflow.
3. **Complete floating assistant**
   - Expand/collapse the floating panel with plan steps and reply details.
   - Text and voice follow-up commands.
   - Receive shared text/links from other apps.
4. **Proactive triggers and notification assistant**
   - Notification match rules (app/contact/keyword).
   - Charging connected/disconnected scene triggers.
   - Suggest by default; auto-run only when explicitly enabled.
5. **Version-aware app playbooks**
   - Store per-app workflow knowledge with source versions.
   - Mark playbooks stale after app upgrades for review or re-recording.

## Batch 2 (0.6.7): broader platform features (shipped)

6. **Files and document intake**
   - Android share-sheet intake for images, PDFs, JSON, plain text and tables.
   - PDFs are rendered page-by-page as images; oversized text is bounded before submission.
7. **Cross-device collaboration**
   - User-owned remote workers configured under Workbench > Approvals > MCP & agents.
   - `remote_task` tool submits, polls, approves/denies and cancels jobs over the documented HTTP protocol.
   - Worker tokens stay on-device and are redacted from model-visible output.
   - Reference server: `tools/remote_worker_server.py` (echo mode by default, opt-in shell execution and per-job approval).
8. **Unified task dashboard**
   - Workbench Tasks is the default tab with search, status filters, duration, token totals, artifacts and pending approvals.
9. **Privacy and permission console**
   - Per-app `ALLOW`, `NO_SCREEN` and `BLOCK` policies under Workbench > Approvals > Privacy.
   - `BLOCK` stops launches; `NO_SCREEN` stops accessibility and screenshot observations before model delivery, including `screen_act` screenshots and post-action captures.
   - One-tap clearing of conversations, knowledge, voice-contact dictionary, proactive rules, automations, usage stats, takeovers and diagnostics under Settings > Data management.
10. **Model and cost optimization**
   - Workbench Models shows request/token/cache/latency/success metrics per model and provider.
   - Displays the active same-provider fallback order and marks when fallback is active.
   - Groups failed turns by diagnostic code and explains common failures in plain language.

## Wake-word experience (0.6.8): visible, editable voice input (shipped)

- **Immediate wake feedback**: synthesized chime, double-pulse haptic and a floating obsidian caption card; falls back to a heads-up notification when overlay permission is unavailable.
- **Live streaming captions**: finalized prefix and translucent interim tail update while the user speaks; cancelled drafts never enter conversation history or model requests.
- **Voice editing**: cancel, retry, undo last clause, "change X to Y", "not X, but Y" and natural self-corrections ("不对，...") are resolved locally with visible diff highlights.
- **Send confirmation**: choose immediate send, a 1.5s confirmation window (default) or manual confirmation; speaking again during the countdown or tapping Edit pauses/replaces the auto-send.
- **Recovery**: empty or silent commands show a clear error cue and automatically listen once more without requiring the wake word again.


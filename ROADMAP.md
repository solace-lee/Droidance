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

## Conversational control and notification assistant (0.6.9): shipped

- **Continuous conversation**: after a reply, keep listening for about 6 seconds so follow-up requests share the same conversation without another wake word; say "结束 / 没事了" or time out to exit. Up to 8 follow-up turns is bounded per wake.
- **Multiple wake phrases and calibration**: up to 3 wake phrases are matched by one offline spotter. A guided test runs 5 prompted trials plus a 4-second quiet check, reports hits, misses and false wakes, and recommends a sensitivity adjustment.
- **Emergency stop and voice interruption**: a Quick Settings stop tile cancels UI-queued and resident tasks, hides takeovers/floating residency; the wake overlay exposes a Stop task button during execution; phrases such as "停止任务 / 取消任务 / 停下" interrupt a running wake command.
- **Notification digest and confirmed replies**: Workbench Notifications lists current notifications, summarizes selected items through the configured model without tools, drafts editable replies, and sends through the notification's RemoteInput only after confirmation. Optional message alerts respect quiet hours and an important-contacts list; tapping an alert opens the Notifications tab.

## Assistant intelligence, proactivity and memory (0.6.10): shipped

- **Fused screen perception**: accessibility text first when rich, bundled on-device Chinese/Latin OCR for sparse or blocked accessibility screens, and screenshot/VLM fallback with channel provenance.
- **App adapter packs**: versioned built-in adapters for WeChat, Alipay, Settings, Messages, Phone and Amap with page signals, safe actions and stale-version detection.
- **Semantic action verification and recovery**: post-action checks for app foreground, input readback, text/visual changes and bounded recovery guidance; irreversible actions never auto-repeat.
- **Duplicate-execution prevention**: durable operation ledger for external writes and explicit effect keys, scoped by turn unless the caller supplies a cross-turn idempotency key.
- **Local intent routing and compound voice actions**: open or foreground an installed app, open system panels, set an alarm, remember/forget, and resolve contacts locally before launching a compound message workflow.
- **Better skill and playbook retrieval**: feedback-weighted rankings, installed app/version affinity, stale-version penalties and app-adapter context injected into operator turns.
- **Event-driven waits and parallel preparation**: notification/WiFi/Bluetooth/battery events wake waiting tools immediately, and memory/session/experience projections run concurrently.
- **Evaluation closed loop**: task traces capture duration, steps and token totals; Workbench Evaluation shows aggregate pass/score/latency/token/regression metrics and can launch a case prompt again.
- **Expanded proactive triggers and automation suggestions**: WiFi, Bluetooth, daily time, low/charged battery and foreground-app rules; repeated successful tasks create reviewable suggestions, but scheduling is created only after confirmation.
- **Personalized memory center**: structured global/contact/app memory items with expiry, edit/delete UI, secret rejection, scoped context injection, voice remember/forget handling and agent tool operations.


# ICB 3.6.13 Baseline Audit — Working Register

Updated: 2026-12-14

## 1. Verified baseline

- Project: IngameClipboardBubble
- Repository: trinhlanh010100/IngameClipboardBubble
- Baseline version: 3.6.13 Preview
- Exact build commit: `deec22cbd3b56e93aed2d8e87f9ef9b835d96f9d`
- GitHub Actions run: `48931084184` (success)
- Artifact: `ICB-3.6.13-Preview`, artifact ID `16597754197`
- Artifact digest: `sha256:ee539984fe4cb268dceea16cc79ee52adcb81f0044b21316c090476a761bb218`
- PR #24 was based on `b7dd027ce87f7246e23a99b6481904eda33b2484`; 3.6.17 is a later commit `0f2709bf30e206187420be9d9b83833ce32bf73c`, not the 3.6.13 baseline.
- 3.6.13 device acceptance is not established by CI success alone.

## 2. User-approved invariants to preserve

1. Bubble single tap attempts to capture current clipboard and save exactly once.
2. Stationary long press opens manager; drag moves bubble; double tap opens Quick Panel if enabled in the agreed gesture configuration.
3. Auto-capture success must not open manual paste fallback. Failed/empty/unavailable capture must provide a clear manual fallback.
4. No black-screen flicker; never silently claim capture/save success.
5. Preserve clipboard text exactly: Unicode, case, punctuation, leading/trailing/interior whitespace. No trim, normalization, autocorrect, OCR or AI rewriting.
6. Exact-string duplicate behavior; honor the explicit duplicate setting.
7. Preserve V1 data and migration compatibility. Never overwrite stable baselines or merge without user approval.
8. V2 batch collection was rejected; do not reintroduce it.
9. Groups, multi-select, search, soft-delete/trash, restore, multi-step undo/redo, recent history, automatic and manual backups.
10. JSON preview, selection, merge/replace safeguards; malformed input/cancel must not mutate data.
11. TXT/XLSX/JSON imports and exports must preserve content and metadata; success counts must reflect persisted results.
12. Quick Panel must remain compact, usable on short screens, not overlap, and keep save destination selection inside the agreed low-friction flow.
13. User can enable/disable each configurable quick action independently and reorder visible actions.
14. Guide must match shipped behavior.

## 3. 3.6.14–3.6.17 commits after baseline

The following five commits are confirmed as descendants of 3.6.13:
- `208bf09a9cfa16332ab1061153c6c303444d2620` — quick-action customization, duplicate filters, spacing.
- `829408049fa17fe6c3fd82a761c2efe1e4d17b61` — remove redundant action-order normalization.
- `374cb6dfce410cdb04e0769389db2471809f92b5` — clarify capture failures; remove persistent duplicate save card.
- `02571863b34efdcdc24e62fd3f5a16b0a5f21dca` — expose capture failure details in history.
- `0f2709bf30e206187420be9d9b83833ce32bf73c` — remove obsolete latest-save banner guidance.

These are candidates for selective retention after source and regression audit, not blindly accepted.

## 4. Later 3.6.18–3.6.20 work discovered in repository history

Candidate improvements include:
- TXT decoder and line parsing; truthful TXT/XLSX import counts; paged import previews; parser regression tests.
- Folder icon preview/persistence, folder navigation reset, separate sequence and Unicode character-count columns.
- JSON preview pagination, no-op import reporting, import list refresh, progressive loading for large lists, backup table columns.
- One-tap pin toggle; prevent pin/favorite toggles while multi-select is active.
- Quick Panel viewport bounds, overlap/clipping fixes and short-screen handling.
- Background parsing/import work, file-size/decompression/row-count safety limits and progress feedback.
- JSON selected-item merge/replace, folder IDs/destination lookup fixes, history/trash backup inclusion, idempotent trash merge, icon/color preservation.
- Nickname parser with Unicode/edge-case tests and exact source clipboard text preservation through TXT/XLSX.
- Import/export and gesture regression tests; guide synchronization.

Do not cherry-pick all changes blindly. Review each commit/diff and preserve only changes consistent with current user decisions and proven UX.

## 5. Known regression reports from user

- Quick Panel contains redundant controls and overlapping blocks.
- Save-destination chooser is worse than the older 3.6.17-or-earlier interaction; determine exact preferred implementation by comparing source/UI history.
- Import/export screens are cluttered and need clear grouping.
- Quick-action customization does not fully allow each feature to be shown/hidden.
- One tap on ICB does not copy/capture as expected.
- User reports loss of previously working features.
- The user has not approved PR merges.

## 6. Current working branch

- Branch: `rebuild/icb-3.6.13-complete-audit`
- Start commit: `deec22cbd3b56e93aed2d8e87f9ef9b835d96f9d`
- Draft PR: #27
- No merge authorized.

## 7. Status semantics

Never mark a feature complete based only on symbol/name presence or successful compilation. Track separately:
- Requirement state: active / superseded / retired / needs decision.
- Implementation state: verified in source / partial / incorrect / absent / not enough evidence.
- Verification: unit test / lint / CI / APK artifact / device test.

## 8. Immediate audit plan

1. Inspect exact 3.6.13 source for bubble capture, Quick Panel, save destination, settings and data store.
2. Compare all descendant commits through 3.6.20, classify each change keep/fix/reject/needs device test.
3. Reconcile source with the complete requirement register and user-reported regressions.
4. Implement focused fixes on this branch, with tests and guide updates.
5. Run unit tests, lint, package a side-by-side test APK, verify artifact identity and checksum.
6. Obtain device feedback; fix and repeat until final APK acceptance.

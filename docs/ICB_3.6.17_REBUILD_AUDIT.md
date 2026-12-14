# ICB 3.6.17 rebuild and feature audit

## Development rule
- Rebuild branch starts from exact 3.6.17 commit: 0f2709bf30e206187420be9d9b83833ce32bf73c.
- This is a controlled re-baseline, not a throwaway reset. Review every change made after 3.6.17 through 3.6.19/3.6.20; port valid completed work, correct regressions, and add missing requirements.
- Do not discard a feature merely because its later implementation has a bug.
- Keep protected baseline builds and PR #25 untouched. Do not merge any PR without explicit approval.
- Every change must update the in-app guide, settings/quick-action configuration, and regression tests where relevant.
- Final APK is produced only after the audit and build/test gates pass. Device-only behavior must be clearly marked as requiring user device validation.

## Audit statuses
- NOT_REVIEWED: source and behavior not yet audited.
- IMPLEMENTED_UNVERIFIED: code appears present, but behavior has not been verified.
- NEEDS_FIX: reported regression or source defect requires correction.
- MISSING: required behavior is absent.
- VERIFIED: automated test and/or user device evidence supports completion.

## A. User-reported regressions from 3.6.20 device screenshots
| Item | Expected behavior | Initial status |
|---|---|---|
| Quick Panel excess controls/content density | Remove redundant Quick Panel elements; compact hierarchy; no overlap/clipping | NEEDS_FIX |
| Capture destination chooser | Restore the clearer, faster chooser from the best 3.6.17–3.6.19 behavior; keep it in overlay where Android permits | NEEDS_FIX |
| Import/export layout | Clearly group backup/restore, import, export, and format actions; avoid the current scattered layout | NEEDS_FIX |
| Quick-action customization | Explicit per-action show/hide toggles, persisted ordering and visibility; compact defaults | NEEDS_FIX |
| Single-tap bubble capture | One tap must attempt exact clipboard capture/save and report actual outcome; never fake success | NEEDS_FIX |
| Feature regression audit | Compare all 3.6.17–3.6.20 behavior; retain working features and restore any missing ones | NOT_REVIEWED |

## B. Previously agreed core requirements (12)
| # | Requirement | Initial status |
|---|---|---|
| 1 | Quick action visibility checkboxes: independently enable/disable each action | NEEDS_FIX — source has 4 toggles, but user's device test says customization is still insufficient |
| 2 | Folder icon state always matches the selected folder | IMPLEMENTED_UNVERIFIED — live icon selection code ported; device check pending |
| 3 | Folder navigation must not open a stale/previous folder | IMPLEMENTED_UNVERIFIED — navigation reset/back fixes ported; device check pending |
| 4 | Quick pin action in Common/All list | IMPLEMENTED_UNVERIFIED — one-tap pin action and multi-select guard ported |
| 5 | Separate sequence number and character count columns | IMPLEMENTED_UNVERIFIED — separate Unicode count columns ported |
| 6 | Backup table separates sequence, backup name, and backup status | IMPLEMENTED_UNVERIFIED — three-column backup table ported |
| 7 | Neutral/general-purpose wording; do not assume all content is game-related | IMPLEMENTED_UNVERIFIED — neutral labels and import preview wording ported |
| 8 | Audit every layout for overlapping/overdrawn UI blocks | NEEDS_FIX |
| 9 | JSON export/import preserves folder icons and appearance | IMPLEMENTED_UNVERIFIED — folder icon/color/logo merge and preview fixes ported |
| 10 | Imported content preview is readable and reviewable | IMPLEMENTED_UNVERIFIED — paginated preview and partial folder selection logic ported |
| 11 | Import flow/performance optimized, with truthful result counts | IMPLEMENTED_UNVERIFIED — parser limits, background work, persistence counts and tests ported |
| 12 | Large lists support collapse, search, and lazy/on-demand loading | IMPLEMENTED_UNVERIFIED — progressive loading/search reset fixes ported; device performance pending |

## C. Import/export and data integrity
- TXT import must decode supported UTF encodings, preserve exact text and Unicode, and visibly import rows (not merely say success).
- XLSX import/export must be checked for actual parsed/persisted row counts and safe archive handling.
- JSON import/export must preserve groups, nested folders, icons, colors, logos, favorites, pins, notes, nicknames, and selected subsets.
- Preview selection supports select all, individual selection, and deselection; partial folder selections must be represented correctly.
- Merge/replace must be explicit and safe; duplicate counts must include existing data and duplicates within the import.
- Large imports must not freeze the UI; progress and safe limits must be explained.
- A success message is allowed only after persistence succeeds. Empty/no-op imports must not claim success.
- Import must reset filters/navigation/page windows so new content is visible without stale folder state.

Initial status: NOT_REVIEWED. Audit each format separately with tests and actual APK/device validation.

## D. Bubble, clipboard, and overlay behavior
- Single tap: attempt to capture clipboard exactly; do not auto-edit or paste.
- Double tap: open Quick Panel.
- Stationary long press: open manager list.
- Hold + drag: move bubble.
- Do not replace the user's keyboard and never take input focus.
- Android may block background clipboard reads; report unavailable accurately and never pretend data was saved.
- Minimize flicker, foreground changes, automatic hiding, and overlay dismissal.
- Validate on Android 15 and in-game foreground conditions; CI cannot prove these behaviors.

Initial status: NEEDS_FIX for single-tap report. The 3.6.20 service reads ClipboardManager without launching an Activity, but Android may deny clipboard access when the game is foreground and ICB is non-focusable. This is a platform restriction, not something CI can verify or bypass safely. The app must report unavailable truthfully; device validation is mandatory. Other gesture/focus behaviors remain NOT_REVIEWED on device.

## E. Quick Panel and destination chooser
- Compact and expanded states must both expose appropriate controls without overlap.
- Use one bounded vertical viewport; avoid nested vertical scrolling and clipped controls.
- Keep destination selection within the overlay when possible; choosing a folder must not unexpectedly launch MainActivity or close the panel.
- Remove redundant blocks and improve density/hierarchy based on the best prior implementation.
- Ensure scroll gestures do not trigger unintended auto-hide/collapse.
- Verify portrait layouts and small screen heights.

Initial status: NEEDS_FIX based on supplied screenshots. Current rebuild keeps the responsive one-scroll layout and hides secondary auto-hide/duplicate settings under a collapsed “Tùy chọn khác” section. The destination label now shows the selected folder. Device confirmation remains pending.

## F. Quick actions and settings
- Each quick action can be individually shown/hidden.
- Persist visibility and order; malformed/incomplete saved configuration must not hide all actions.
- Settings must not duplicate folder controls or expose incomplete controls.
- In-app guide and labels must stay synchronized with actual controls.
- Confirm all 3.6.17–3.6.19 agreed quick-action behaviors before implementation.

Initial status: NEEDS_FIX based on user testing.

## G. Exact text and nickname recognition
- Preserve original clipboard string, Unicode, punctuation, whitespace, and line order.
- Never trim, normalize, spell-correct, OCR, or rewrite captured text.
- Nickname recognition is optional, clearly enabled/disabled, previewable/editable, and has a fixed visible Save action.
- Test names with parentheses without preceding spaces, parentheses in the middle, unmatched parentheses, whitespace, and Unicode.
- Duplicate prevention follows the explicit duplicate setting only.

Initial status: NOT_REVIEWED.

## H. Safety, backups, and migration
- Keep 3.6.17 original commit and protected known-good builds untouched.
- Do not overwrite or uninstall the user's existing baseline app.
- Migration/test APK must use a distinct applicationId suffix and be identified as test-only.
- Export JSON before replacing a test build if its signing certificate may change.
- Keep automatic recovery snapshots and verify restore/undo behavior.
- Never expose signing secrets or commit a keystore.

Initial status: migration approach requires verification before packaging.

## I. Audit and release gates
1. Build a requirement-to-code map for every row above.
2. Mark each item NOT_REVIEWED / IMPLEMENTED_UNVERIFIED / NEEDS_FIX / MISSING / VERIFIED with evidence (file/function/test/device observation).
3. Compare 3.6.17 with all relevant commits through 3.6.19 and current 3.6.20; selectively port valid changes rather than blindly replacing files.
4. Fix regressions and add missing behavior on this rebuild branch.
5. Add/adjust automated regression tests and keep guide/settings synchronized.
6. Run unit tests, lint, and APK build.
7. Inspect APK package ID, version, signature, and artifact contents.
8. Deliver APK for device testing; record device results and continue fixing until the requested APK is ready.
9. Do not mark device-only behavior VERIFIED from CI alone.

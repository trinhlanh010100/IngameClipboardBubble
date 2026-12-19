# ICB 3.6.20 — Device Test Acceptance Record

Date: 2026-12-14
Branch: rebuild/icb-3.6.20-integrated-capture-audit
Baseline commit before this record: 2514f30bb743840c9dbe01a6bb3d860667cd4e1d
PR: https://github.com/trinhlanh010100/IngameClipboardBubble/pull/28

## Temporarily accepted — preserve during subsequent work

- One-tap capture works in the situations tested by the user.
- Quick actions currently work normally.
- Current display states are temporarily acceptable.
- Other functions reported as working must not be removed, silently changed, or regressed.

Important regression guard: one-tap capture must be verified both while ICB is foreground and while the user is in another app/game. A previous build (3.6.21 as reported by the user) failed to copy outside ICB. Passing only an in-app test is insufficient.

## Open issues — acknowledged, not accepted as complete

1. Folder icon selection feedback is visually unbalanced; selecting an icon shifts it downward. Keep the icon's position and layout stable before/after selection.
2. Add a usable enable/disable control for nicknames and sensible multi-select scope/actions for lobby, folders, and content.
3. Allow users to choose which entries/features are displayed inside a folder (example: show a and c, hide b and d), and persist the choice.
4. Quick panel blocks overlap; visually separate functional sections without breaking working gestures/actions.
5. Optimize Quick and in-app library for large datasets (500–10,000 folders/items): search, filtering, grouping/collapse, paging or lazy loading; avoid rendering everything at once.
6. Audit Quick controls and add appropriate per-feature enable/disable configuration with persistent settings and reset behavior.
7. Redesign import/export from the root-level data model. For JSON/TXT/XLSX containing multiple folders, preview the source tree and counts; allow select-all/per-folder selection; map each source folder independently to an existing destination, a new folder, or preserve the original structure; support merge/replace and duplicate policies with clear previews and safeguards.

## Mandatory regression checks for every subsequent build

- One-tap copy while ICB is foreground.
- One-tap copy while another app/game is foreground; verify exact clipboard contents.
- No unintended keyboard/input focus.
- Double-tap Quick, stationary long-press manager, hold-and-drag bubble.
- Quick controls, layout, viewport bounds, and small-screen behavior.
- Folder icon selection does not shift layout.
- Nickname toggle and multi-select scopes.
- Folder display selection persists after restart.
- Quick/library performance with synthetic 500, 1,000, and 10,000 item datasets.
- JSON, TXT, and XLSX tested separately, including multi-folder routing, Unicode, duplicates, cancel, malformed files, and persistence.
- Existing data remains intact after cancel/failure/import/update.

## Evidence labels

Keep these distinct in all reports:
- Source implemented
- Unit tests / lint passed
- APK built
- Real-device tested
- User accepted
- PR merged

CI success is not proof of real-device behavior. Keep PR #28 draft/unmerged unless the user explicitly authorizes merging. Do not overwrite protected stable or preview app data.

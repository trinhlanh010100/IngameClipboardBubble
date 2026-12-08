# ICB 3.5.2 Preview — Settings and interaction pass

## User-facing changes
- Auto-collapse timeout options: 2, 3, 5, 10, 15, 20, 30, 45, 60 seconds, or never.
- Drag begins as soon as movement crosses the touch threshold; a drag cannot also trigger clipboard capture or quick actions.
- Compact edge-hidden tab can leave a 14dp touch strip.
- Collapsed placement can be automatic or explicitly selected on the left, right, top, or bottom edge.
- Personal style profiles can be saved, applied, and deleted independently of clipboard name data.
- LED preference applies immediately; shape changes refresh the settings list.
- Blank or whitespace-only clipboard content is rejected instead of being stored.

## Important platform note
Android/Realme clipboard privacy indicators are system-owned. ICB does not create a per-copy notification, and cannot promise to suppress an OS privacy indicator. The foreground-service notification remains silent and ongoing as required for the overlay service.

## Verification
APK is a Preview build. Automated Android build must pass before user installation. Real-device behavior (gesture feel, screen flash, clipboard permission timing, and edge placement) still requires user verification.

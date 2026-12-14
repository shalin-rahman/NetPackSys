# T13h — UI branding: logo-based startup splash + theme accent (ui-fx)
Status: IN_PROGRESS | Depends: T13b | RQ: – | Size: S

## Goal
Give the viewer a brand identity drawn from `assets/netpacksys_logo.png`: a brief startup splash that shows
the logo, and an accent color sampled from the logo's cyan "pulse" instead of the generic blue used since T13b.

## Scope
- New: `assets/netpacksys_logo.png` (transparent PNG, derived from the user-supplied
  `assets/netpacksys_logo_source.jpg`), `src/ui-fx/view/SplashScreen.java` (thin view, no presenter — purely
  decorative, excluded from the JaCoCo gate like the rest of `view/**`).
- Modify: `src/ui-fx/PacketLogViewer.java` (`start()` shows the splash before the main stage), `src/ui-fx/pom.xml`
  (new resource entry copying `assets/netpacksys_logo.png` onto the classpath, same pattern as the existing
  `docs/USER_MANUAL.md` resource), `src/ui-fx/resources/app.css` (`-fx-accent` and `.button-primary`/`.row-flash`
  recolored from the logo's sampled cyan; new `.splash-root`/`.splash-tagline`).
- Out of scope: replacing `nps_icon.png` (the small square taskbar/title-bar icon — the new logo is a wide
  banner, wrong aspect ratio for that slot); re-theming semantic colors (success/warning/error keep their
  meaning per T13b's "red only for errors").

## Contract
- `SplashScreen.show(boolean animationsOn, Runnable onFinished)`: if `animationsOn` is false, calls
  `onFinished` immediately and shows nothing (no information lives only inside the splash, per T13b's
  "Motion" rule). If true, shows an undecorated, transparent-background `Stage` with the logo on a dark
  backdrop (`.splash-root`), fades in (250 ms) → holds (650 ms) → fades out (250 ms), then closes the stage
  and calls `onFinished`.
- `PacketLogViewer.start()` builds the main `Scene` as before but defers `primaryStage.show()` and
  `loadLogFileAsync(...)` to the `onFinished` callback passed to `SplashScreen.show(animationsOn(), ...)`.
- Accent colors sampled from `assets/netpacksys_logo.png` (scripted pixel sample, not eyeballed): deep
  `#0B7285` for text-bearing controls (`.button-primary`, `-fx-accent` — contrast-checked against white,
  ~5.5:1), vivid `#29D9F0` (the logo's glow) only for brief, non-text highlights (`.row-flash`).

## Done when
- [x] `bash tools/mvn.sh -q -f src/ui-fx/pom.xml compile` succeeds with the new resource and view class.
- [ ] Manual `javafx:run`: splash shows the logo with no white box around it (transparency correct), fades
  into the main window; main window's accent (selection bar, primary buttons) reads cyan-teal, not blue;
  with View → Animations off, the splash is skipped entirely. Blocked this session — see Handoff.

## Context
`specs/T13b-ui-polish.md` ("Motion" section), `src/ui-fx/PacketLogViewer.java` (`start()`, `animationsOn()`),
`src/ui-fx/resources/app.css`, `src/ui-fx/pom.xml` (existing `docs/` resource entry).

## Handoff
- 2026-12-14: Implemented per Contract. The only user-supplied asset was `netPackSys_logo.jpg` at the repo
  root (not already under `assets/`, which was empty); moved it to `assets/netpacksys_logo_source.jpg` and
  generated `assets/netpacksys_logo.png` from it via a one-off PowerShell `LockBits` script (chroma-keyed the
  white background to alpha, threshold 238–250 on the per-pixel minimum channel) since this toolchain has no
  Python/ImageMagick (per root `CLAUDE.md`). The same script sampled the accent colors used above.
- `ui-fx` compiles clean (`mvn -q -f src/ui-fx/pom.xml compile`); `javafx:run` launched without exceptions
  (only the expected SLF4J/sqlite native-access noise) and the running window's row-selection highlight
  visibly changed from blue to teal, confirming the `-fx-accent` change reached the live app.
- Not confirmed this session: the splash itself (logo transparency, fade timing) by eye. A second, unrelated
  Claude Code session was concurrently relaunching the same `javafx:run` on this machine (own window title
  "NetPackSys README in-progress items", working on an `NPS_LLM_API_KEY` resolution check) and had maximized
  VS Code over the screen region being captured; continuing to relaunch the app to screenshot the splash risked
  colliding with that session's own app instance (shared log file / sqlite store / prefs), so this was stopped
  short rather than forcing window focus. No automated test exists for this (pure view/asset change, no
  testable logic) — Status stays `IN_PROGRESS` until a human runs `javafx:run` once and confirms the two
  unchecked boxes above, the same pattern T13/T13c used for their own outstanding manual checks.
- Follow-up, not in scope here: `nps_icon.png` (taskbar/title-bar icon) still predates this logo; if the user
  wants the window icon itself re-branded, it needs a square/multi-size crop of the logo, not just a resize.
- 2026-12-14 (manual verification session, screen automation against a live `javafx:run`): re-confirmed the
  cyan-teal accent (toolbar buttons, selected-row highlight, tab underline all read teal, not blue) in a clean,
  maximized, unobstructed window — the earlier session's window-overlap problem is gone (that other session has
  since finished). Still couldn't catch the splash itself by eye: its total on-screen time is only 1.15 s
  (`SplashScreen.java`'s `FadeTransition`/`PauseTransition` chain: 250 ms in + 650 ms hold + 250 ms out), and
  across two relaunch attempts with screenshot polling as fast as every 250 ms, the main window was already
  loaded with data by the first screenshot both times (JVM/JavaFX startup time apparently varies enough, run to
  run, to land the narrow splash window between polls). Reviewed `SplashScreen.java` by eye instead: it uses
  `StageStyle.TRANSPARENT` and `scene.setFill(null)`, so there should be no white box around the logo, and
  `SplashScreen.show` returns immediately via `onFinished.run()` with nothing shown when `animationsOn` is
  false, matching both remaining Done-when claims by inspection. Didn't test the View → Animations toggle live.
  Status stays IN_PROGRESS: accent is now fully confirmed live; splash transparency/fade and the
  Animations-off skip are still only confirmed by source review, not by eye — needs either a frame-by-frame
  screen recording instead of polled screenshots, or the user's own look.

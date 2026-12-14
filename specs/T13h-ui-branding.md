# T13h — UI branding: logo-based startup splash + theme accent + app icon (ui-fx)
Status: DONE | Depends: T13b | RQ: – | Size: S

## Goal
Give the viewer a brand identity drawn from `assets/netpacksys_logo.png`: a brief startup splash that shows
the logo, an accent color sampled from the logo's cyan "pulse" instead of the generic blue used since T13b,
and a title-bar/taskbar icon built from that same pulse motif (the old `nps_icon.png` predated the logo).

## Scope
- New: `assets/netpacksys_logo.png` (transparent PNG, derived from the user-supplied
  `assets/netpacksys_logo_source.jpg`), `assets/netpacksys_icon.png` (512px square icon source — a vector-redrawn
  version of the logo's cyan pulse, not a raster crop; see Contract), `src/ui-fx/resources/nps_icon_{16,32,48}.png`
  (sized renders of the same icon for `Stage.getIcons()`), `src/ui-fx/view/SplashScreen.java` (thin view, no
  presenter — purely decorative, excluded from the JaCoCo gate like the rest of `view/**`).
- Modify: `src/ui-fx/PacketLogViewer.java` (`start()` shows the splash before the main stage; loads all four
  icon sizes), `src/ui-fx/pom.xml` (new resource entry copying `assets/netpacksys_logo.png` onto the classpath,
  same pattern as the existing `docs/USER_MANUAL.md` resource), `src/ui-fx/resources/app.css` (`-fx-accent` and
  `.button-primary`/`.row-flash` recolored from the logo's sampled cyan; new `.splash-root`/`.splash-tagline`),
  `src/ui-fx/resources/nps_icon.png` (replaced in place — same filename, new 256px artwork, so no other code
  reference needed to change).
- Out of scope: re-theming semantic colors (success/warning/error keep their meaning per T13b's "red only for
  errors"); an `.ico`/multi-resolution Windows icon file (PNG + `getIcons()` list was enough).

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
- `assets/netpacksys_icon.png`: squashing the wordmark into a square read as illegible letter-fragment noise
  at 16–32px (tried first, rejected — see Handoff), so the icon is instead a redrawn pulse/ECG zigzag (the
  same shape as the logo's glow, not a crop of it) — cyan core, soft glow, on a dark badge in the splash's
  palette (`#20242b` → `#30353e`). Drawn as vector strokes at each target size rather than downsampled from
  one bitmap, so it stays crisp at 16px.
- `PacketLogViewer.start()` adds `nps_icon_16.png`, `nps_icon_32.png`, `nps_icon_48.png`, `nps_icon.png` (256px)
  to `primaryStage.getIcons()`, in that order; a missing file is logged and skipped, not fatal.

## Done when
- [x] `bash tools/mvn.sh -q -f src/ui-fx/pom.xml compile` succeeds with the new resource and view class.
- [x] Manual `javafx:run`: splash shows the logo with no white box around it (transparency correct), fades
  into the main window; main window's accent (selection bar, primary buttons) reads cyan-teal, not blue;
  with View → Animations off, the splash is skipped entirely.
- [x] Manual: title bar and Windows taskbar/Alt-Tab both show the new pulse icon, not the old `nps_icon.png`
  artwork or a blurry scale of one bitmap. Confirmed live 2026-12-15 — see Handoff.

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
- 2026-12-14 (app icon, direct user follow-up): tried three approaches before settling. (1) Crop a square
  straight out of the wordmark, centered on the glow — legible at 512px but an illegible blur at 32px (too
  much thin letter stroke detail for that few pixels). (2) Mask the same crop down to only the cyan-ish
  pixels, to drop the letters and keep just the glow — the JPEG source's anti-aliasing/compression noise
  around the glow made the mask ragged (jagged, partially-cyan edge pixels from compression artifacts), which
  only got worse once resized down. (3) Redraw the pulse shape as a clean vector polyline (`GraphicsPath`-free,
  plain `Pen`/`DrawLines` zigzag with layered low-opacity wide strokes for the glow, a thin near-white stroke
  for the hot core) on a flat dark badge, in a one-off PowerShell/System.Drawing script
  (`make_vector_icon.ps1`, not checked in — same no-Python/no-ImageMagick constraint as the splash's logo
  processing) — kept because it scales cleanly at every size (16 through 512px checked by eye), unlike (1)/(2).
  `ui-fx` compiles clean with the new icon files and the four-size `getIcons()` loop. Not yet confirmed live
  in the actual title bar/taskbar by a screenshot or the user — add that to the same manual pass that still
  owes the splash check above.
- 2026-12-15 (separate, concurrent session; screen-automation-driven `javafx:run`, multiple relaunches): closed
  the splash/accent/animations Done-when item above. Confirmed by direct screenshot capture of just the splash
  window (fast `EnumWindows` polling at ~40 ms intervals, not full-screen pixel sampling, so it wasn't fooled by
  other windows onscreen): a 560×340 window appears centered, fades in to a crisp "netpacksys" wordmark with the
  cyan pulse glyph on the `#20242b`→`#30353e` dark gradient with **no white box** around it, then fades back out
  blending smoothly with whatever is behind it (confirming real alpha transparency, not a hidden opaque panel) —
  total on-screen time ~1.17 s across 14 captured frames, matching the 250+650+250 ms spec. A second launch with
  the View → Animations preference forced off beforehand (toggled via the live menu, confirmed restored to on
  afterward) showed **no** splash window at any point before the main window appeared — confirmed via the same
  window-enumeration method, not screenshot polling, so timing variance couldn't hide it. Did not touch the app
  icon item above (`nps_icon_{16,32,48}.png` / taskbar check) since that's this other session's own in-flight
  work — left for it to confirm; not flipping Status here while that item is still unchecked.
- 2026-12-15 (final manual pass, all four checks in one session against a fresh `javafx:run`; ListAgents first —
  no peer had the app open, only T12's unrelated `GroundedAnswerEvaluator` JVM): (1) splash caught via
  `EnumWindows` polling (~25 ms): 560×340 window, 20 frames over ~1.13 s, fade-in → crisp hold → fade-out, the
  terminal behind it visibly showing through mid-fade, no white box. (2) View → Animations toggled off in the live
  menu, relaunch → main window appeared with **no** splash window at all; preference toggled back on and
  re-queried (On). (3) Title bar (16px), taskbar button and Alt-Tab thumbnail all show the redrawn cyan pulse on
  the dark badge — crisp at 4–8× zoom, no letter fragments, not the old artwork. (4) Accent: `New Capture` and the
  selected row read cyan-teal, not blue. All Done-when boxes checked → Status DONE.
- 2026-12-15 (follow-up fix, user-requested): selected packet rows showed dark text on the deep-teal bar whenever
  the table lacked focus (e.g. on launch). Cause: the `.table-row-cell:selected.proto-*` rule always paints
  `-fx-selection-bar`, but Modena's text ladder keys off the `-fx-background` lookup, which it sets to the
  light-grey `-fx-selection-bar-non-focused` when unfocused. Fix in `app.css` only: that rule now also sets
  `-fx-background: -fx-selection-bar`, plus `-fx-text-fill: white` on its `.table-cell`s. Verified live
  (`javafx:run`, screenshots): white text on teal both unfocused-on-launch and after clicking a row. CSS-only,
  no testable logic; `ui-fx` compiles clean.

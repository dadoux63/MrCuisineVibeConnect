# Named themes implementation plan

Repository progress tracker, maintained with each implementation commit. This
records implementation scope, verification and outstanding acceptance checks.

## Principles

Finish each slice with working, reviewable code. Keep responsibilities simple,
fix confirmed defects before dependent work, document intentional behaviour
changes, preserve supported workflows, and verify each slice before moving on.

## Progress

- [x] Step 1 — Audit the existing appearance system and establish the baseline.
- [x] Step 2 — Centralize Original, Light, Flat Dark and Christmas palettes;
  translate display names in French, English and Spanish (and other bundled languages).
- [x] Step 3 — Persist stable theme IDs; migrate the legacy light/dark preference;
  preserve existing accent and ring overrides; share restoration paths.
- [x] Step 4 — Expose named themes and a screen-colour reset in Settings;
  preserve the settings page across recreation and verify translated layouts.
- [x] Step 5 — Supply decorative ring defaults without changing status colours,
  brightness or explicit overrides; provide a separate opt-in ring-colour reset.
  Implementation and automated verification are complete.
- [x] Step 6 — Review companion compatibility and cover legacy reporting, echoed
  modes, accent changes, mode transitions and rejected requests over real local HTTP.
- [ ] Step 7 — Complete device acceptance: Android 6/Connect and Smart appearance,
  shadow clipping, responsiveness, process restart/reboot, ring colours and standby.
- [x] Step 8 — Prepare the upstream contribution and review its scope. Submit as
  a draft while step 7 physical-device acceptance remains pending.

## Completed evidence

Implementation is on `codex/named-themes`:

- Step 3: `f2f324b1d4fa7d51655351d03945b45bcf985b01` — preference migration.
- Step 4: `de0de78c01aa76a8d6ef1473cea70f2db220aa54` — selector and screen reset.
- Step 5: `fc8fd97a21cb7167c76e91add22c7b82be37ebf8` — decorative ring defaults and repository plan.
- Step 4 checks: 571 core tests passed, 2 skipped; 22 focused Android tests passed;
  Connect and Smart release builds passed; FR/EN/ES native settings renders reviewed.

See [THEMES.md](THEMES.md) for behaviour contracts and per-step verification.

## Step 5 acceptance

- [x] Original/Light/Flat Dark retain white decorative defaults; Christmas uses
  warm yellow for awake and standby colours when status colours are disabled.
- [x] Unset tints follow the theme; explicit awake/standby tints and custom mixes survive.
- [x] Ring reset clears only tint overrides; screen reset does not touch the ring.
- [x] Brightness, legacy standby migration, off state and standby brightness clamp remain intact.
- [x] Existing ring driver retains status priority and suppresses redundant writes.
- [x] Ring controls and reset reviewed in French, English and Spanish.
- [x] Core tests, focused Android tests, and both release builds pass.

## Step 5 verification

- Core suite: 573 tests, 571 passed and 2 optional tests skipped.
- Focused Android suite: 29 passed, including ring defaults/overrides, LED write
  priority/deduplication, the existing knob screen, and theme/phone regressions.
- Connect and Smart release builds passed.
- Native FR/EN/ES ring settings renders reviewed at 1024×600 without clipped controls.
- Companion review follows in step 6. Device acceptance remains open.

## Step 6 acceptance and verification

- [x] All four palettes publish legacy `dark`/`light` plus their resolved accent.
- [x] Echoing the reported appearance leaves the theme, overrides, activity and
  appearance journal unchanged; a new accent with echoed `dark` retains named themes.
- [x] Actual light/dark transitions preserve explicit accents and ring overrides
  with and without an activity. With no accent override, the destination default is used.
- [x] Local theme IDs are rejected atomically by the legacy route; busy refusals
  preserve named appearance and preferences. Existing cooking/overlay guards pass.
- [x] Document the unchanged protocol in [COMPANION.md](COMPANION.md).
- [x] Focused Android suite: all 34 passed, including 12 appearance integration tests.
  Core task passed (unchanged inputs, up to date): 571 passed, 2 optional tests skipped.
- [x] Final Connect and Smart release builds passed.

No production defect was found in this review. Changes add regression coverage,
protocol documentation and a short comment; no runtime behaviour or wire format
was changed. Tests use the existing companion client over local HTTP and simulated
robot hardware, not a released phone APK paired with a physical robot.

Next: step 7, device acceptance. Include a real paired phone in the visual,
restart/reboot and ring checks before marking the upstream contribution ready.

## Additional theme — Soft Classic

Requested after step 6, inspired by the supplied Lidl-style reference images.
This is a new fifth theme, not a replacement for Original or Light.

- [x] Add stable ID `soft-classic` and translated names: Classique doux (FR),
  Soft Classic (EN), Clásico suave (ES), plus all other bundled languages.
- [x] Use pale grey-white surfaces, charcoal text, grey outline home icons and amber accents.
- [x] Add raised edges and soft layered shadows to home tiles, manual cards and
  secondary buttons; give the home search field a recessed edge.
- [x] Keep hit targets, navigation, cooking controls, status colours and ring overrides intact.
- [x] Verify palette/contrast, geometry, selection and companion regressions: all 36
  focused Android tests passed; core: 571 passed, 2 optional tests skipped.
- [x] Review native home/manual/settings renders in FR/EN/ES at 1024 × 600.
- [x] Build Connect and Smart release APKs successfully.
- [ ] Validate shadows, readability and responsiveness on the physical robot (step 7).

The existing manual layout is retained. The reference's three circular dials
would require a separate interaction/layout redesign. No image backgrounds,
bitmap blur or continuously animated shadows are introduced.

## Christmas visual refinement

The initial green surfaces and limited card elevation looked too flat and lacked
red. This revision intentionally changes Christmas styling, retaining its ID,
translations, gold default accent and yellow decorative ring defaults.

- [x] Cranberry-red surfaces over an evergreen background; cream text and gold icons.
- [x] Raised home tiles, manual cards and secondary buttons with gold bevels and
  layered shadows; recessed search field. Reuse the existing native relief renderer.
- [x] Preserve cooking logic, navigation, touch geometry and custom accent preferences.
- [x] Contrast and regression tests: 37 focused Android tests passed; core: 571
  passed, 2 optional tests skipped. Native renders checked in EN/ES/FR.
- [x] Connect and Smart release builds passed.
- [ ] Review readability and shadow performance on a physical robot (step 7).

## Deferred and pending

Home-screen image backgrounds remain a separate discussion with the creator.
No robot installation, real LED colour calibration, reboot validation or physical
performance measurement has been performed by these implementation steps.

## Upstream contribution

Prepared against upstream `main` at `6fc6227`. Translation merge conflicts were
resolved by retaining upstream additions, adding theme keys and preserving the
removal of obsolete light/dark labels (caught by the translation audit). Upstream
keyboard, standby/deep-sleep, companion and recipe changes are preserved.
The PR contains the five built-in themes, preference migration, localized selector,
separate screen/ring resets, compatibility tests and documentation. Background
images and Christmas Light remain proposals outside this contribution.

Physical robot and released phone acceptance remain pending; submit as a draft.

Post-merge verification: 579 core tests passed, 2 optional tests skipped; 49
focused Android tests passed (theme, companion appearance, keyboard and standby).
Connect and Smart release builds passed; native Christmas home and Soft Classic settings
renders were rechecked after integration.

# Themes: palette foundation and preferences (steps 2–6)

`Ui` owns the active `ThemePalette` and exposes the existing colour accessors.
The static definitions live alongside it in `ui/ThemePalette.kt`; there is no
second preference store, hardware writer or companion protocol change.

## Behaviour

- Original and Light keep their existing base colours, gradients, placeholder
  colours, warning washes and zero card elevation.
- `Ui.setTheme(Boolean)` remains the compatibility entry point and preserves
  the chosen accent. Preference-backed callers now restore through `Ui.applyPreferences`.
- `Ui.setTheme(String)` resolves a stable ID, applies its palette and selects its
  default accent. Unknown IDs select Original. This low-level API only changes memory; persisted selection uses
  `Prefs.selectTheme`, followed by `Ui.applyPreferences`.
- `Ui.setAccent` retains colour-wheel validation. Invalid values use the active
  theme default. New dark palettes use readable text colour when an accent is
  too faint on their surfaces, gradients or translucent accent chips. Legacy
  light/dark accent rendering is intentionally preserved.
- Display names are translated at read time using French source keys and the
  existing `tr` system. English and Spanish are covered, as are the other bundled
  languages. IDs never depend on the current language.
- Christmas uses an evergreen background with cranberry-red surface gradients,
  gold bevels and raised controls with 4 reference pixels of native elevation.
  Home icons use readable gold accent ink. Flat Dark has no gradient variation
  or elevation. These styling changes preserve control geometry.
- Settings › Screen exposes named themes and a screen-colour reset. Decorative
  ring defaults are described in step 5; home-screen images remain separate work.

## Colour audit

Warning chips and the fault panel now read centralized Ui tokens. Remaining
fixed colours were inspected and retained deliberately: photo scrims and photo
initials, QR contrast, low-brightness standby, physical LED swatches, accent-wheel
selection marks, icon cutout paints, the pressed Turbo icon, and return-bubble
border. The scale's translucent warning wash retains its legacy tint. These
are not a claimed visual defect fix; any later changes need a concrete visual
reproduction and review. Existing muted text contrast is also not silently
changed. New palettes have separate normal/muted text contrast checks.

## Verification

- `ThemeCatalogTest`: pure JVM IDs/fallback, FR/EN/ES names, all bundled language
  key coverage, sampled gradient contrast, legacy rendering defaults.
- `ThemePaletteTest`: Robolectric compatibility API, named selection/fallback,
  actual Ui colour resolution, language switching and native card effects.
- Run the existing core I18n tests and appearance/companion tests as regressions.
- Device validation remains required for Android 6 shadow clipping, screen
  contrast and switching performance; this foundation does not claim it.

Exact source-to-palette comparison was also used during extraction to check
Original/Light base colours. Named themes were exposed in Settings only after
preference migration was implemented and tested.

### Step 2 verification

With Gradle 8.13, JDK 17 and Android SDK/build-tools 34:

- `:core:test`: 573 tests, 571 passed, 2 skipped (opt-in benchmark and SDK twin).
- `:app:testDebugUnitTest` filtered to `ThemeCatalogTest`, `ThemePaletteTest`,
  `PhoneSetsAppearanceTest`: all 12 passed.
- `:app:assembleRelease`: Connect release build passed.

Those checks cover the palette foundation, not the preferences/selector
or real-device visual/performance acceptance. No app was installed on a robot.

## Step 3: saved preferences and migration

- `themeId` stores stable IDs, independent of translated labels. On first read,
  the old `lightTheme` Boolean becomes Light or Original. Unknown IDs are repaired
  to Original. Migration leaves accent, ring and all unrelated preferences intact.
- `Prefs.selectTheme` resets the screen accent to zero (the palette default) only
  when the resolved theme changes. Reselecting the same theme keeps the override.
  `resetThemeColours` clears only that accent override, never knob settings.
- Startup, local settings and both phone paths restore palette then accent through
  `Ui.applyPreferences`. Invalid accents resolve to the selected palette default.
- The legacy Boolean setter still keeps custom accents. A phone accent-only command
  retains named themes. Actual light/dark transitions map to Light/Original.
  The wire protocol is unchanged: named dark palettes report `dark`, and a redundant
  `dark` request remains a no-op, as required by the existing companion contract.
- `ThemePreferencesTest` covers migration, fallback, override ownership and reopening
  preferences; `PhoneSetsAppearanceTest` covers named-theme retention across activity
  recreation and an existing phone switching back to Light. A real process restart
  and robot reboot still require device acceptance; Robolectric is not that evidence.

### Step 3 verification

- `:core:test`: 573 tests, 571 passed, 2 skipped (opt-in benchmark and SDK twin).
- `:app:testDebugUnitTest` filtered to `ThemeCatalogTest`, `ThemePaletteTest`,
  `ThemePreferencesTest`, `PhoneSetsAppearanceTest`: all 19 passed.
- `:app:assembleRelease`: Connect release build passed.
- `:app:assembleRelease -PtoqueSmart=true`: Smart release build passed.

Step 3 implementation is complete. Hardware acceptance remains pending.

## Step 4: named-theme selector and reset control

- Settings › Screen now offers Original, Light, Flat Dark and Christmas through
  the existing dropdown. Labels follow the interface language; saved values remain
  stable IDs. French, English and Spanish are supported, along with the other
  bundled languages.
- Selecting a different theme applies its default screen accent and rebuilds the
  interface, returning to the same settings page. Reselecting the current theme
  keeps its accent override and does not rebuild.
- “Reset colours” clears only the screen accent override. The accompanying text
  explicitly says knob lighting is unchanged. Resetting an already-default accent
  is a no-op. Colour swatches, the colour wheel and standby controls remain available.
- Intentional behaviour change: the local Light/Original selector now follows the
  named-theme reset rule from step 3. Legacy phone transitions still preserve custom
  accents for compatibility.
- `ThemeSettingsTest` exercises the actual dropdown, selection through all four
  themes, activity recreation, same-theme selection, reset ownership and FR/EN/ES
  language changes. Native 1024×600 renders are generated for visual review.

Step 5 adds decorative ring defaults below. Real-device visual, restart and
performance acceptance remains pending.

### Step 4 verification

- `:core:test`: 573 tests, 571 passed, 2 skipped (opt-in benchmark and SDK twin).
  The translation check initially caught the removed selector's unused labels;
  those entries were removed from all six language files and the clean rerun passed.
- Focused Android suite: all 22 tests passed across `ThemeCatalogTest`,
  `ThemePaletteTest`, `ThemePreferencesTest`, `PhoneSetsAppearanceTest` and
  `ThemeSettingsTest`. The three UI tests also passed on the final Smart configuration.
- Connect and Smart release builds passed.
- French, English and Spanish settings renders reviewed at 1024×600: new controls
  and explanations fit without clipping, with standby settings still visible.

Step 4 implementation is complete. No robot installation or hardware validation
was performed.

## Step 5: decorative ring defaults

Progress checklist: [THEMES_PLAN.md](THEMES_PLAN.md).

- Palettes supply awake/standby tint defaults: white for Original, Light and Flat
  Dark, warm yellow for Christmas. There are no automatic brightness changes.
- `Prefs` resolves only missing tint keys from the theme. Explicit selections,
  including white and custom mixes, survive theme changes and reopening preferences.
  Awake and standby overrides are independent. No new preference store is added.
- Status colours remain authoritative. With “Colours on the knob” enabled, the
  existing white idle/standby and red/yellow/green/cyan signals remain unchanged.
  Theme colours apply only when the user has disabled that existing status mode.
- “Theme colours” on the ring settings screen clears only the two tint overrides.
  It preserves brightness, the status switch and saved custom mixes. The screen's
  existing preview/sync path applies the result; no new hardware writer is introduced.
- Screen-colour reset still affects only the screen. Legacy standby migration,
  off state and brightness clamp are unchanged. Phone protocol/core sources are unchanged.
- Intentional change: users without explicit decorative tint choices now follow
  their palette while status mode is off. Theme selection never erases ring overrides.

### Step 5 verification

- `:core:test`: 573 tests, 571 passed, 2 skipped (opt-in benchmark and SDK twin).
- Focused Android suite: all 29 passed (`ThemeRingTest`, `ThemeSettingsTest`,
  `ThemePreferencesTest`, `ThemePaletteTest`, `ThemeCatalogTest`,
  `PhoneSetsAppearanceTest`, and the existing `knobLightHasItsOwnScreen` regression).
- Connect and Smart release builds passed.
- Native FR/EN/ES knob settings renders reviewed at 1024×600 without clipped controls.

Step 5 implementation is complete; the repository plan is updated. Physical LED
colour appearance, device restarts and performance still need robot acceptance.

## Step 6: companion compatibility review

The existing compatibility path passed without a runtime or protocol change.
`PhoneSetsAppearanceTest` now exercises all palette reports and echoed appearances,
accent changes alongside echoed dark mode, light/dark round trips with and without
an activity, default-accent resolution, rejection of local theme IDs, and busy
refusal with a named theme selected. Explicit ring overrides remain intact.

The route and transition table are documented in [COMPANION.md](COMPANION.md#named-robot-themes-and-older-phones).
The phone still receives only `dark`/`light` and the resolved accent; named-theme
selection stays on the robot. No core or phone-client source was modified.

Verification: all 34 focused Android tests passed (12 companion appearance tests).
The unchanged core task passed up to date: 571 passed and 2 optional tests skipped.
Final Connect and Smart release builds passed. Step 6 is complete.
Real phone APK/robot acceptance remains pending in step 7 of [THEMES_PLAN.md](THEMES_PLAN.md).

## Soft Classic: fifth built-in theme

`soft-classic` is a light theme inspired by the supplied reference images:
soft grey-white surfaces, charcoal text and amber accents. Its translated name is
Classique doux / Soft Classic / Clásico suave (FR/EN/ES). It reports `light` to
legacy phones and retains white decorative ring defaults.

Soft Classic and Christmas enable `raisedControls`. Soft Classic home tiles use grey line icons without
accent discs; the search field has a recessed edge. Manual value cards, the
measured-temperature panel, standard surface cards and secondary buttons use
moulded edges. `Ui.reliefSurface` builds native gradient layers with a handful of
translucent shadow shapes, plus native elevation on raised controls. Layers are
created when views are built/refreshed, with no bitmap blur or per-frame allocation.
Visual insets do not change padding, hit targets, control order or navigation.
Selected manual cards retain an amber outline; text uses contrast-adjusted ink.

Original, Light and Flat Dark keep their rendering branches. No cooking or safety
logic, preference schema, ring settings or companion wire fields are changed.
The reference's circular manual dials are not part of this style-only addition.
Device-level shadow appearance and performance remain part of step 7 acceptance.

Verification: 36 focused Android tests passed, including theme selection, contrast,
unchanged padding and companion mode echoes. Core: 571 passed, 2 optional tests
skipped. Native home/manual/settings renders reviewed in FR/EN/ES at 1024 × 600.
Connect and Smart release builds passed. Physical-device acceptance remains pending.

Christmas refinement: cranberry gradients and gold bevels replace the former
green-on-green cards. The shared relief renderer uses black shadows on dark themes;
Soft Classic retains its light shadow treatment. Home icons use the resolved accent
ink so user overrides remain supported. Verified with 37 focused Android tests,
571 passing core tests (2 optional skips), and EN/ES/FR native renders.
Both Connect and Smart release builds passed; physical robot review is pending.

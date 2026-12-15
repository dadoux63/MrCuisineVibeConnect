# MrCuisineVibeConnect

🇫🇷 **[Version française](README.fr.md)**

**Toque** is a fast, modern replacement interface for the Lidl **Monsieur Cuisine** kitchen robots:
the **Connect**, and the **Smart** in test. It runs on the robot's own tablet instead of the stock app
and still uses **the official Lidl recipes**.

🌐 **[toqueapp.org](https://toqueapp.org)**, the Toque community site: share your recipes, find other
users' ones and send them to your robot.

📱 **[Toque Compagnon](https://github.com/Wuki60/ToqueCompagnon)**, the phone and tablet app: follow
the cooking and send recipes to your robot over your home Wi-Fi.

❤️ **[Support Toque](https://toqueapp.org/donate.php)**: Toque is free and ad-free, a donation helps keep
it going.

## Supported robots

| Robot | Label under the robot | Status | How to install |
|---|---|---|---|
| Monsieur Cuisine **Connect** | SKMC 1200 (A1, B2, C3, D4, E5) | Supported | [AI agent](AGENTS.md) or [install guide](docs/INSTALLATION.md), then `Toque-x.y.z.apk`. Every D4 and E5 and some C3 have the board of the SKMC 1100 A1 (`spm188a`): same extra step as the next line; the install script reads the board and says which one it sees ([#115](https://github.com/Wuki60/MrCuisineVibeConnect/issues/115)) |
| Monsieur Cuisine **Connect** | SKMC 1100 A1 | Supported | Same, with one more step, `own-twrp`: TWRP rebuilt around the robot's own kernel ([#10](https://github.com/Wuki60/MrCuisineVibeConnect/issues/10)) |
| Monsieur Cuisine **Smart** | SKMS 1200 (A1, MediaTek board, Android 8.1) | **In test**: tested by Smart owners, reports in [#59](https://github.com/Wuki60/MrCuisineVibeConnect/issues/59) | [Smart guide](docs/SMART.en.md), then `Toque-smart-x.y.z.apk` |
| Monsieur Cuisine **Smart** | SKMS 1200 C1 (Allwinner board, Android 10) | **Not supported yet** | Other hardware: the Smart guide does not apply to it ([#59](https://github.com/Wuki60/MrCuisineVibeConnect/issues/59)) |

Each [release](https://github.com/Wuki60/MrCuisineVibeConnect/releases/latest) has two APKs built from
the same code: **`Toque-x.y.z.apk` for the Connect** and **`Toque-smart-x.y.z.apk` for the Smart**
(its Android 8.1 needs the virtual machine's safe mode, which would slow the Connect down). Once Toque
is installed, *Settings › Updates* takes the right one by itself. On first start, Toque recognises the
robot without sending anything to its motor base and asks you to confirm it.

> Independent project, not affiliated with Lidl, SilverCrest or Hoyer. Motor control is based on
> a public analysis of the serial protocol. Since October 2026 Toque has been running on SKMC 1200
> robots (revisions A1, B2 and C3) in France and Spain, and on SKMC 1100 A1 robots (TWRP rebuilt
> around their own kernel, which the install script does by itself, see #10). The Smart support
> comes from Flav974's and Tidusneo24150's ports; the project does not own a Smart. Use at your own
> risk and follow the first-run procedure.
>
> The interface is available in **English**, **French**, **German**, **Spanish**, **Catalan**,
> **Polish**, **Ukrainian**, **Portuguese (Portugal)** and **Italian**, and other languages can be added with a single
> file (see below). A language that arrives with an update does not change the Lidl catalogue already
> downloaded (*Settings › Recipes › Lidl*).

## Community site: [toqueapp.org](https://toqueapp.org)

Toque's own recipe site, free and ad-free, in English, French, German, Spanish, Catalan and Ukrainian.

- **Browse and search** recipes shared by Toque users, with photos, ratings and reviews; filter by
  robot (Connect, Smart), language and category.
- **Publish your recipes** on the site or straight from the robot. Each step's settings (time,
  temperature, speed) are checked with the same safety rules as on the robot.
- **Send them to your robot**: community recipes reach the robot without any account
  (*Settings › Recipes › toqueapp.org*). With a free, optional Toque account (linked on the same page),
  your favourites and your own recipes follow you to the robot.
- **Translate** other people's recipes into your language, **follow** the cooks you like, and report
  what doesn't belong there.
- Your account stays private: the public profile only shows your username and published recipes, and
  the robot keeps a key you can revoke, never your password.

A question, or a robot you would like Toque to support: [contact page](https://toqueapp.org/contact.php).
If Toque helps you, you can [support the project](https://toqueapp.org/donate.php).

## Phone and tablet: [Toque Compagnon](https://github.com/Wuki60/ToqueCompagnon)

Toque Compagnon is the Android app for phones and tablets that goes with Toque, on the Connect and
the Smart (in test). It talks to the robot over your home Wi-Fi only, never through the Internet.

- **Follow the cooking live**: time left, temperature, speed and weight, with notifications even when
  the app is closed.
- **Control it within limits**: pause, stop, resume, change the setting, tare the scale, and start a
  manual cooking with the lid closed. Starting a recipe, a step or a program, Turbo, resuming after
  the lid was opened and blending hot food stay on the robot. Every command from the phone goes
  through the same safety checks as a press on the robot's screen.
- **Recipes**: browse the robot's recipes with their photos, change the number of people, mark your
  favourites, send a recipe to the robot's Home screen, and write your own.
- A **shopping list** kept on the phone, tablet and landscape layouts, in English, French, German,
  Spanish, Catalan and Ukrainian.

**Get it**: download the APK from the
[latest release of Toque Compagnon](https://github.com/Wuki60/ToqueCompagnon/releases/latest). It
needs Toque 0.10.0 or later on the robot.

**Link a phone**: on the robot, *Settings › Phone › Pair a phone*, then scan the QR code with the app,
or type the 6-digit code shown under it (valid 2 minutes). The robot listens only once a phone is
paired or the pairing screen is open, and a phone that is not paired cannot see it, even on the same
Wi-Fi. The pairing screen and *Settings › Phone* list the paired phones: rename them, remove the ones
you no longer use, or set one **read-only** (it follows the robot and commands nothing: a wall screen,
home automation).

**Home Assistant**: [Toque Companion for Home Assistant](https://github.com/gornog/toque-companion-homeassistant)
by @gornog (in HACS) shows the robot's state in Home Assistant through the same pairing, with only
Pause, Stop and Tare, or none in its *sensor only* mode. For such a client, pair it read-only.

## Install with an AI agent (Connect)

The easiest way: let an AI agent that can operate your Windows PC or Mac (Claude, ChatGPT,
Copilot…) do the install. Give it this message:

> Install Toque on my Monsieur Cuisine Connect by following AGENTS.md in
> https://github.com/Wuki60/MrCuisineVibeConnect

[AGENTS.md](AGENTS.md) describes the whole procedure to the agent, and
[`tools/setup/toque-setup.ps1`](tools/setup/toque-setup.ps1) (Windows) or
[`tools/setup/toque-setup.sh`](tools/setup/toque-setup.sh) (macOS, Linux) does the work step by step
(verified downloads, driver on Windows, backup, root, install, ADB over Wi-Fi). The agent only
asks you for what it cannot do itself:

- have a **USB-A male ↔ USB-A male** cable (plus a USB-C → USB-A adapter if your Mac only has USB-C
  ports) and a small Torx screwdriver;
- unscrew the cover under the robot, plug the cable into the **"Android USB"** port, switch the
  robot off and on when told;
- answer Windows security prompts (or Homebrew / macOS accessory prompts on a Mac);
- tap **Grant** once on the robot's screen.

Allow 1 to 2 hours. Without an agent: [docs/INSTALLATION.md](docs/INSTALLATION.md) (Windows) or
[docs/MACOS.en.md](docs/MACOS.en.md) (macOS) or [docs/LINUX.en.md](docs/LINUX.en.md) (Linux).

## Install from a Mac (Connect)

Toque installs from a Mac too, with the same steps and checks as on
Windows. No driver and no SP Flash Tool: [mtkclient](https://github.com/bkerler/mtkclient) does the
two steps that need MediaTek download mode, and TWRP writes the rest.

1. Install [Homebrew](https://brew.sh), then `brew install python libusb` and `xcode-select --install`.
2. Get a **USB-A ↔ USB-A** cable; on a Mac with only USB-C ports, add a **USB-C → USB-A adapter**.
3. From the repository folder, run the steps in order, each when the previous one says so:
   `bash tools/setup/toque-setup.sh prepare`, then `backup`, `flash-twrp` (on an SKMC 1100 A1,
   SKMC 1200 D4 or E5, `own-twrp` first), `root`, `flash-root`, `android`, `install`, and optionally `wifi`.
   `bash tools/setup/toque-setup.sh status` shows where you are.
4. **Keep a copy of `~/Toque/backup/`** (USB stick or cloud): it is your way back.

The full guide, with what to do when mtkclient does not reach the robot:
[docs/MACOS.en.md](docs/MACOS.en.md). An AI agent can also run it for you (see above).
Done end to end on a real SKMC 1200 C3 from an Apple silicon Mac in November 2026 (Intel Macs and the
SKMC 1100 A1 not tested yet: please report). Thanks to @julienperrault and @flexbox.

## Install from Linux (Connect)

The same script, `tools/setup/toque-setup.sh`, runs on Linux: mtkclient goes through libusb, and a
udev rule (`tools/setup/linux/51-toque-mtk.rules`) gives your user access to the robot in download
mode and keeps ModemManager away from it. `prepare` prints the one-time `sudo` commands.

The full guide: [docs/LINUX.en.md](docs/LINUX.en.md). Done end to end from Fedora 44 on a real
robot with an `spm188a` board (labelled SKMC 1200, so `own-twrp` first) in November 2026; other
distributions not tested yet.

## Features

- **Dark night-blue interface** designed for the robot's 7" screen and rotary knob, and smooth on its
  original tablet (1 GB RAM, Android 6): no heavy libraries, downsampled images, recycled views.
  Ten accent colours, a colour wheel for any other readable one, and named themes in *Settings › Screen*:
  Toque Original (night blue), Light, Flat Dark, Christmas, and Soft Classic (raised buttons, like the stock app).
- **One app, several robots**: each robot has its profile (port, protocol, programs, temperatures)
  and only shows the programs and recipes it can make. On the **Smart**: manual cooking with its 21
  temperatures (40 °C included), Knead, Steam, Sauté, Turbo, cleaning, and the Smart programs (blend,
  smoothie, eggs, sous-vide, slow cooking, ferment, rice, hot water, pre-rinse, long cleaning), with
  the Lidl recipes made for it.
- **Lidl recipes, straight from monsieur-cuisine.com.** Toque downloads the official Monsieur
  Cuisine connect recipes (about 1,700 in French, with each step's machine settings) from the
  site's public API, nightly or on demand: no account, no server to run, no need for the stock app.
  Requests are spaced out and only new or changed recipes are downloaded again. The recipes already
  in the stock app can still be imported instead.
- **Community recipes from [toqueapp.org](https://toqueapp.org)**: recipes shared by Toque users
  arrive on the robot (*Settings › Recipes › toqueapp.org*), no account needed. With a free Toque account
  (optional, offered once and never again if declined; linked on the same page), the site's
  favourites come to the robot and your own recipes can be published from the robot. The site is in
  French, English, German, Spanish, Catalan and Ukrainian; only a revocable key of the robot is kept,
  never the password.
- **Your own [Mealie](https://mealie.io) server** (self-hosted recipes): link the robot to it
  (*Settings › Recipes › Mealie*, with your username or an API token) and all its recipes arrive on
  the robot, read-only, nightly or on demand, with a "Mealie" chip in the list. Settings written in
  the steps ("5 min/100 °C/speed 1", "10 sec/speed 5", "Turbo 3 times", "dough mode 2 min") are
  suggested and must be checked before they start, like imported recipes. Only a token of the robot is
  kept ("Toque (robot)", revocable in Mealie), never the password. The words Toque reads in the steps,
  and the weighings it suggests ("Add 20 g olive oil"): [docs/MEALIE.en.md](docs/MEALIE.en.md).
- **Your [Tandoor](https://tandoor.dev) server** (self-hosted recipes): like Mealie (*Settings ›
  Recipes › Tandoor*, with a read API token), all its recipes arrive on the robot, read-only, with a
  "Tandoor" chip. Certificates installed on the robot are accepted (a server with its own authority).
- **Recipes written in a file**: the JSON format of a Toque recipe, with an example, and how to import it
  on the robot: [docs/RECIPES.en.md](docs/RECIPES.en.md).
- **Author, ratings and reviews**: each recipe shows who published it and its rating on the site,
  and the recipe page loads the users' comments (with Monsieur Cuisine's replies).
- **Search that works**: ignores accents, plurals and typos ("bechamle", "risoto"), in any alphabet
  (Cyrillic, Polish…), and the list shows every recipe.
  Search by ingredients (e.g. "chicken, curry"), filters, favorites. **Recent** (last cooked first)
  and **Frequent** (most cooked first) lists, also one tap away under the home search bar.
- **Guided cooking**: each step starts with one tap, the next step shows up by itself, built-in
  weighing, resume after a power cut. Settings that follow each other with nothing to do in
  between (rinsing, blending at several speeds…) start together with a single tap: the blade goes
  straight from one speed and temperature to the next without stopping. Recipe steps that use the
  site's **progressive speed ramp** become one machine step per stage. A recipe in progress shows
  on the home screen and can be **abandoned** there (✕), except while a program is running. Every
  step has a **Manual cooking** button (for a step without a recognised setting): Back returns to the
  same step. Tapping a recipe's photo shows it full screen. In the recipe list, the knob first
  scrolls; a press frames a recipe, a long press goes back to scrolling. At the top of the list, three
  round buttons: the source (funnel), the sort and a new recipe. During a program, the bottom bar says
  **when it ends**, and the recipe shows its **estimated end** (step durations and rests written in the
  steps). At a weighing step, the tare is **done again when the lid comes off** (once, if nothing was poured).
- **Your own notes and quantities**: a free note on each recipe, and tapping an ingredient's
  quantity changes it (1000 g of water → 800 g); the weighings and mentions in the steps that use
  it follow in proportion (numeric keypad, fractions included). Favourites, notes and adjusted quantities follow the recipe when a sync
  replaces it with the same recipe from the other source (site or stock app).
- **For more or fewer people**: − / + above the ingredients, from half to double the recipe. Every
  weighed or measured quantity follows (list, weighings, "500 g of water" in the steps), rounded the
  way you would write it by hand, with the same rounding everywhere; eggs and spoons are rounded to
  the half. Times, speeds and temperatures stay those of the tested recipe, with a reminder to keep
  an eye on the cooking, and a warning when the bowl may be too full (2.5 L of liquid at most).
- **My recipes**: write your own (title, people, time, one line per ingredient, steps with their
  robot setting and weighing, chosen with the same safety limits as manual cooking), or make **your
  version** of a Lidl recipe with the pencil. Syncs never touch them. *Settings › Recipes › My recipes* exports
  them to, or imports them from, `Download/toque-mes-recettes.json` (to back them up or pass them to
  another robot).
- **Recipes from other languages** (option in *Settings › Recipes › Lidl*): the recipes that don't
  exist in your language are added from English, French, German, Spanish…, each one only once, with
  its language on the thumbnail, and their categories take the names of your language. The language
  of the Lidl catalogue can also be chosen (for example Spanish recipes with a Catalan interface).
- **Sounds**: a bell rings when the weight to add is reached (sound to choose in *Settings*), and a
  loud tune plays when the recipe's last program ends. A setting you confirmed ("I checked this
  setting") is remembered for the next time you cook the recipe.
- **Manual cooking**, **Knead / Steam / Sauté / Cleaning** programs, **Turbo**, **scale**. Cleaning:
  1 L of hot water and a drop of washing-up liquid, speed rising from 4 to 10, no heat. Manual
  cooking can also **heat without stirring**: with a temperature set (120 °C at most), the speed
  goes down to 0. The knob's time step follows Toque (5 s, 30 s, 1 min), the stock app (1 s, 10 s,
  30 s, 1 min) or a fine one (*Settings › Knob and sounds › Time step*). Toque can open straight on
  manual cooking, like the stock app (*Settings › Screen › Startup*), which has a Scale button; after a
  cooking, OK can put back the opening setting (*Settings › Cooking › Manual cooking*, off by default).
  On the Connect, **steaming starts with a preheat**, like the stock app: its time only counts once
  the water boils (95 °C measured, 10 min at most), the bowl temperature shows meanwhile, and the
  preheat can be skipped (*Skip preheat*) or turned off (*Settings › Cooking*). The Programs screen
  shows the programs you choose, in your order (▲ ▼, *Settings › Cooking › Programs*). Manual
  cooking's time, temperature and speed can also be typed on a **keypad** (tap the value), brought
  within the screen's bounds.
- **Offline**: everything works without a network (no more "server unreachable" at startup).
- **Always the right time**: the time zone comes from the Internet connection and the time from
  the network (the robot has no clock battery). Right after power-on, the clock is set from the
  first server that answers, so the time is right within seconds instead of staying on 01:00. Can
  be set by hand in *Settings › Language and time*. The clock only shows once it is right.
- **Standby**, like the stock app: after a few minutes without a touch or a turn of the knob
  (2 to 30 min, or never, in *Settings › Screen › Screen standby*), a dimmed black screen shows the
  time, and the bowl temperature when it is hot. The gesture that wakes the screen does nothing else.
  During a long program (a yogurt lasts 8 h), the screen can dim, then go black with the step and
  its time left; both are off by default, and a pause, the end, an alert, the lid or the scale light
  it again. On the Connect, **deep sleep** (*Settings › Screen*) also cuts the motor base's power and the backlight while
  nothing runs; nothing can start until the robot's screen is touched, not even from a phone. During standby, the knob ring keeps its light, dims it (five
  levels, never brighter than when on) or turns off. Its brightness when on can be set too, and, with
  the colour code switched off, its colour when on and during standby, among those its red, green and
  white LEDs can make (*Settings › Knob and sounds › Knob light*).
- **Bowl sensor that reads the wrong way round**: on some robots (seen on an SKMC 1200 C3 and an SKMC 1100 A1) the
  base reports the bowl as present when it is removed; *Settings › Safety › Invert the bowl
  sensor* fixes it.
- **Made for a robot without Android buttons**: Toque opens at startup, and a **Back to Toque**
  button stays on top of the stock app when you open it.
- **ADB over Wi-Fi on demand**: *Settings › Advanced › ADB over Wi-Fi* turns it on or off from the
  robot's screen, with no cable or PC, and shows the address to type (`adb connect <IP>:5555`). Off by
  default and after every restart. Home Wi-Fi only: a computer whose ADB key is saved can do anything on the
  robot, and an unknown computer brings up *Allow USB debugging?* on the robot's screen (refuse it if it is not yours).
- **Updates from GitHub**: *Settings › Updates* checks this repository's
  [Releases](https://github.com/Wuki60/MrCuisineVibeConnect/releases) and installs the new version
  (silently on a rooted robot, then Toque restarts). Refused while a program is running. Recent
  root certificates missing from Android 6 (ISRG Root X1/X2 for GitHub's download server, Sectigo,
  Google) are bundled, so downloads over HTTPS work on the robot. When a new version is out, Toque
  says so when it starts or wakes from standby (at most every few hours, never during a program);
  "Later" waits until the next day.

## Network: what Toque contacts

Toque works without the Internet: manual cooking, programs and the recipes already on the robot need
nothing. For a robot on a restricted network (#59), these are the addresses it contacts and what stops
if you block them. The phones (Toque Compagnon) only use the local network: port 8088, and mDNS
`_toque._tcp` to find the robot.

| Address | What for | If blocked |
|---|---|---|
| `mc-api.tecpal.com` | Lidl recipes (catalogue, night sync) | No new Lidl recipes; those already on the robot stay |
| `mc-web-content-cdn.tecpal.com` (served by `mc-recipe-prod.b-cdn.net`, whose addresses change at almost every DNS lookup) | Photos of the Lidl recipes | Recipes without photos |
| `toqueapp.org`, `www.toqueapp.org` | Community recipes, linking a toqueapp.org account, favourites | No community recipes, no account |
| `api.github.com`, `github.com`, `objects.githubusercontent.com`, `release-assets.githubusercontent.com` | Updates (*Settings › Updates*) | No update offered; install a new version from a PC |
| `ipwho.is`, `get.geojs.io`, `ipapi.co`, `ip-api.com` (tried in turn) | Automatic time zone, from the Internet address | Choose the time zone by hand (*Settings › Language and time*): Toque then contacts none of them |
| Android's time server (NTP), then `connectivitycheck.gstatic.com` and `ip-api.com` over plain HTTP | The clock: the robot has no clock battery and starts in 2010; until the clock is right, HTTPS addresses are refused | Point Android to a time server you allow: `adb shell settings put global ntp_server <your router>`, then restart the robot |
| Your Mealie server, if you set one | Mealie recipes | No Mealie recipes |
| Your Tandoor server, if you set one | Tandoor recipes | No Tandoor recipes |

## Safety: what changes compared to the stock app

All original limits are kept (speed 3 max when heating and in reverse, maximum durations,
Turbo conditions…). Several flaws found while analysing the protocol are fixed:

| Stock app flaw | Toque |
|---|---|
| Start was requested before checking the lid | Lid, errors and data freshness are checked **before** any start |
| No detection of a silent motor board | No reply for 1.5 s: everything stops and an alert is shown |
| Serial write errors ignored | Stop and alert |
| A STOP followed by a START could never send the stop | Any restart or direction change waits for a sample confirming **motor stopped** |
| Serial reading without resynchronisation | Fragmented, merged or corrupted frames are handled |
| The blade sometimes turned in steam mode | Steam at speed 0 |

Also added: confirmation (and a gradual ramp-up) before blending contents at 60 °C or more, a
speed limit with the whisk, alerts that stay latched until acknowledged, nothing restarts on its
own after a pause or an alert. When cold, the blade goes straight to the requested speed. Motor control runs in **its own process**: if the interface crashes, a cooking run is not
cut off and finishes normally.

## Project layout

```
core/   Pure Kotlin logic, tested without Android
        protocol/  serial frames: Connect (15 bytes sent, 27 received, 4800 baud),
                   Smart (38 bytes sent, 53 received, 9600 baud)
        robot/     one profile per robot (port, protocol, programs, temperatures, Lidl recipes)
        machine/   safety rules, controller, 100 ms loop, links (root serial, TCP, demo)
        recipes/   model, stock database import, search
app/    Android app (minSdk 23), no AndroidX
        machine/   motor control service (":machine" process) and IPC
        recipes/   local catalogue, Lidl sync
        ui/        screens
tools/  setup/toque-setup.ps1 (Windows) and setup/toque-setup.sh (macOS, full install, AI-agent
        friendly), robot/ (TWRP root, TWRP flash, restore), install, restore (.ps1/.sh) and release
        scripts, twin.py (digital twin for testing on a PC)
docs/   INSTALLATION.md, INSTALLATION.fr.md (Connect, Windows), MACOS.en.md, MACOS.md (Connect,
        macOS), SMART.en.md, SMART.md (Smart)
AGENTS.md  install procedure for an AI agent
```

## Build

Open the folder in **Android Studio**, wait for the Gradle sync, then
**Build › Build App Bundle(s) / APK(s) › Build APK(s)**. The APK is in
`app/build/outputs/apk/debug/`.

From the command line: `gradlew assembleDebug` (and `gradlew :core:test` for the tests).

## Try it without the robot

1. **Demo mode** (default): install the APK on any Android device (or the Android Studio
   emulator, in landscape). The motor board is simulated; *Settings › Advanced › Motor base
   diagnostics* lets you open the lid or trigger an error to see the safety
   features. *Settings › Recipes › Lidl › Sync* downloads the recipes on any device too.
2. **Digital twin**: the twin from the [Monsieur Cuisine Developer SDK](https://github.com/antrea/monsieur-cuisine-developer-sdk)
   reproduces the real protocol independently of Toque.
   Run `python tools/twin.py --sdk <SDK folder>`, then in Toque choose *Settings › Advanced › Machine ›
   Twin (PC)* (emulator: host `10.0.2.2`; real device: `adb reverse tcp:8765 tcp:8765` and host
   `127.0.0.1`). `python tools/twin.py --send "lid 1"` opens the lid, etc.

## Add a language

The app is written in French; each other language is one file in
[`app/src/main/assets/lang/`](app/src/main/assets/lang) (`en.json` for English).

1. Copy `en.json` to `<code>.json` (for example `de.json`), set `"_name"` (for example `"Deutsch"`)
   and translate the values. Keys are the French texts; keep the `%s` / `%d` placeholders.
   Missing texts stay in French.
2. Rebuild the app, or, without rebuilding, copy the file to `Android/data/app.toque/files/lang/`
   on the device and restart Toque.

The language then appears in *Settings › Language and time*. `gradlew :core:test` checks
every language file.

## Publish a new version

1. Increase `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Commit and push to `main`.

The [release workflow](.github/workflows/release.yml) runs the tests, builds both APKs and publishes
the `vX.Y.Z` release with them, the Connect APK first (older Toque versions take the first APK).
Robots then find it in *Settings › Updates*.

All builds are signed with the project key in `app/signature/` (public on purpose), so an APK built
on any PC or by GitHub installs over the previous version. Only install APKs from this repository's
releases.

Without GitHub Actions: `gradlew assembleRelease` (copy `app-release.apk` to `Toque-X.Y.Z.apk`), then
`gradlew assembleRelease -PtoqueSmart=true` (copy it to `Toque-smart-X.Y.Z.apk`), then
`powershell -ExecutionPolicy Bypass -File tools\publish-release.ps1 -Apk Toque-X.Y.Z.apk -SmartApk Toque-smart-X.Y.Z.apk`
creates the `vX.Y.Z` release and attaches both APKs (GitHub token: `GH_TOKEN`, `gh`, or the credentials
already stored for git).

## Install on the robot

- **Connect**, with an AI agent: **[AGENTS.md](AGENTS.md)** (see above). By hand:
  **[docs/INSTALLATION.md](docs/INSTALLATION.md)**: root, install, first run with an empty
  bowl, recipe sync, going back to the stock app.
- **Smart**: **[docs/SMART.en.md](docs/SMART.en.md)**: community root guide, Smart APK, tests to do
  and how to report back.

## Credits

- Protocol: [Monsieur Cuisine Developer SDK](https://github.com/antrea/monsieur-cuisine-developer-sdk) (MIT).
- Robot access: [Monsieur-Cuisine-Connect-Hack](https://github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack).
- MediaTek download mode on macOS: [mtkclient](https://github.com/bkerler/mtkclient) (GPLv3, downloaded by `prepare`, not included; `prepare` applies `tools/setup/mtkclient-macos-serial.patch`).
- Contributions: @pierok13 (standby, notes and quantities, speed stages, sounds, recent recipes,
  Android 6 roots, bowl sensor), @lucasbraud, @OUTSIDE2k8 (Spanish), @Locodice67 (German, clock at start, install
  script, open on manual cooking, root at every start), @baptiste-gislot, @florentdestremau (rotary knob), @maximehuran (knob light in standby),
  @badrbelhaj1 (Toque Compagnon, the phone app and its robot side, Magisk at restart, SKMC 1100 A1
  TWRP, heat without stirring, settings menu, recipe filters and sort, recipe list ready in a second,
  kitchen timers, colour wheel, knob ring colours, startup screen, fast serial port check, install
  checks, interface fixes, deep sleep told to phones),
  @meuca1 (Catalan), @Flav974 (Smart port: protocol, programs, captures), @Tidusneo24150 (Camybrith
  Cooking: Smart temperature ranges and recipe modes, review on a real Smart), @pierrearnou (accent
  colours, switches), @oscarsanchezdm (recipe language, light theme), @phanex (Ukrainian, search in
  any alphabet, scale stability, weighing history, step buttons, knob in the recipe list, compact bar), @McSoda (robot tests and fixes, motor loop
  watchdog), @julienperrault and @flexbox (macOS install scripts, mtkclient serial fixes and TWRP
  flasher; ADB over Wi-Fi by @julienperrault), @thomasbonr (steam preheat), @captn3m0du74 (bowl
  temperature during the preheat), @Jhacarreiro (unattended recipe send, Portuguese translation), @dadoux63 (time steps, keypad),
  @jer602160 (full-screen recipe photo), @djspoko (program order), @ltorrecilla (named themes), @pippo73 (Italian translation, Tandoor, motor loop shutdown),
  @niklasbeinghaus (bowl from the phone, Mealie weighings in German and English), @spocky (ideas: end
  time, lid tare), and everyone who tested their robot and reported bugs.

MIT License. This repository contains no Lidl recipes, images or code: each robot downloads the
recipes itself from monsieur-cuisine.com, for its owner's personal use.

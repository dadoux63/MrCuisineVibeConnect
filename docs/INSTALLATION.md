# Installing Toque on the Monsieur Cuisine Connect

🇫🇷 **[Version française](INSTALLATION.fr.md)**

> **On macOS?** See [docs/MACOS.en.md](MACOS.en.md) (`mtkclient` and `tools/setup/toque-setup.sh`
> instead of SP Flash Tool and PowerShell).

> **With an AI agent** (Claude, ChatGPT…) that operates your PC: give it the repository link and
> ask it to follow [AGENTS.md](../AGENTS.md). The script
> [`tools/setup/toque-setup.ps1`](../tools/setup/toque-setup.ps1) automates the steps below; you can
> also run it yourself (`-Step status` tells you where you are).

Time: 1 to 2 hours the first time. Steps 1 and 2 (root) are the tricky ones: a mistake can leave
the robot's tablet unusable. Read everything before you start.

Menu names below are those of the English interface (*Settings › Language and time › Langue · Language › English*).

## What you need

- A Windows PC with ADB (the Android platform tools: `tools\setup\toque-setup.ps1 -Step prepare`
  puts them in `C:\Toque\platform-tools`; Android Studio also brings them) and
  [SP Flash Tool](https://spflashtool.com/download)
  (v5.1924 tested). Upstream ships `SP_Flash_Tool_v5.1924_Win.rar`, a password-protected RAR (AES
  password `spflashtool.com`, published on that page), not a ZIP; Windows 10 and Windows 11 before
  23H2 cannot open RAR on their own, so extract it with 7-Zip or WinRAR. A *scripted* direct
  download needs the header `Referer: https://spflashtool.com/download`, otherwise the server
  returns HTML (a person can just use the download page). The script's pinned SHA-256 for
  `flash_tool.exe` and `MTK_AllInOne_DA.bin` apply to the files inside the RAR.
- A **USB-A male / USB-A male** data cable and a small Torx screwdriver. A USB-A ↔ USB-C cable
  does **not** work: the robot's port is a device port, so the PC's USB-C port never detects it.
- The **MediaTek PreLoader USB VCOM** driver: search for it on the
  [Microsoft Update Catalog](https://www.catalog.update.microsoft.com/), extract the `.cab` (keep the
  `x64` folder) and install it as administrator: `pnputil /add-driver cdc-acm.inf /install`.
  On Windows 11, if Windows says *"A driver can't load on this device: usb2ser.sys"*, turn off
  **Memory integrity** (Windows Security › Device security › Core isolation) and restart. Turn it
  back on when you are done (remove the driver first: `pnputil /enum-drivers` to find its
  `oemXX.inf`, then `pnputil /delete-driver oemXX.inf /uninstall`).
- The reference guide: <https://github.com/EliasKotlyar/Monsieur-Cuisine-Connect-Hack>
  (partition file `l706_dfbh_v_695scatter.txt` and TWRP recovery `hacks/recovery.img`).
- The official [Magisk](https://github.com/topjohnwu/Magisk/releases) APK (v31.0 tested; Android 6
  is supported).

> **Switch the robot on with the cable unplugged.** If it is switched on with the cable plugged in,
> it stops on a battery (charging) screen. Plug the cable in once it has started. SP Flash Tool is
> the exception: there, the robot must be switched on *with* the cable plugged in.

## 1. Backup and TWRP

1. Robot off (rear switch). Unscrew the maintenance cover under the robot.
2. Connect the PC **only to the right-hand port, labelled "Android USB"** (the other one can
   destroy the board).
3. SP Flash Tool, scatter file loaded, **Readback** tab: add `boot` (start `0x1d20000`, length
   `0x1000000`, region `EMMC_USER`) and `recovery` (start `0x2d20000`, length `0x1000000`), click
   **Read Back**, then switch the robot on. You get `boot-original.img` and
   `recovery-original.img` (16 MB each): **keep them safe, they are your only way back.**

   > **SKMC 1100 A1** (label under the robot, system image `v4.3a_2022-09-15`), and an **SKMC 1200
   > D4** or **E5**, or some **SKMC 1200 C3**, with the same `spm188a` board (the script's `-Step backup` names the
   > board it sees, [#115](https://github.com/Wuki60/MrCuisineVibeConnect/issues/115)): the TWRP of the
   > reference guide carries a 2018 kernel built for the SKMC 1200's board, and on this robot it
   > starts without touch. Before step 4, rebuild TWRP around your own kernel: put the two backups
   > in `C:\Toque\backup\`, then run
   > [`tools\setup\toque-setup.ps1`](../tools/setup/toque-setup.ps1) with `-Step prepare` (it
   > fetches and checks the TWRP image; its remarks about the driver and SP Flash Tool do not
   > matter if you already have them), `-Step backup` (with the files already there it only checks
   > them, and tells you which robot it sees) and `-Step own-twrp`. These commands send nothing to
   > the robot. Use the resulting `C:\Toque\twrp-own-kernel.img` wherever this page says
   > `hacks/recovery.img` (step 4 below, and step 2 of the next section). If you let the script do
   > the flashing (`-Step flash-twrp`), it picks that image by itself.
4. **Download** tab, *Download Only*: tick only `boot`, with `hacks/recovery.img` (TWRP). With
   the robot switched off and the cable plugged in, click **Download**, then switch the robot on.
5. Switch the robot off, unplug the cable, switch it on: **TWRP** starts. Plug the cable back in:
   `adb devices` shows the robot in `recovery` mode.

## 2. ADB and root (Magisk)

1. From the repository folder, with TWRP running:
   ```
   adb push Magisk-v31.0.apk /tmp/magisk.apk
   adb push boot-original.img /tmp/boot.img
   adb push %USERPROFILE%\.android\adbkey.pub /tmp/adbkey.pub
   adb push tools\robot\twrp-root.sh /tmp/
   adb shell sh /tmp/twrp-root.sh
   adb pull /tmp/magisk/new-boot.img boot-magisk.img
   ```
   [`twrp-root.sh`](../tools/robot/twrp-root.sh) patches your original `boot` with Magisk
   (`boot-magisk.img`), enables ADB in Android (`/system/build.prop`), deletes
   `/system/recovery-from-boot.p` (otherwise Android puts the stock recovery back over TWRP) and
   authorizes your PC's ADB key (no prompt on the robot's screen).
2. SP Flash Tool, *Download Only*: tick `boot` = `boot-magisk.img` and `recovery` =
   `hacks/recovery.img`. With the robot switched off and the cable plugged in, click **Download**,
   then switch the robot on.
3. Switch the robot off, unplug the cable, switch it on: the stock app starts. Plug the cable in.
4. `adb install Magisk-v31.0.apk`, then `adb shell su -c id` and tap **Grant** on the robot: it
   must print `uid=0`. Toque uses the **busybox** shipped with Magisk (`/data/adb/magisk/busybox`).

   > **Tip — Silencing Magisk toast notifications:** To suppress the on-screen "Granted Superuser"
   > toasts during cooking, open Magisk on the robot (`adb shell monkey -p com.topjohnwu.magisk 1`),
   > tap Settings (gear icon) and set **Superuser Notification** to **None**.

To undo the root: flash `boot-original.img` into `boot` with SP Flash Tool (and
`recovery-original.img` into `recovery` to remove TWRP).

Optional, so you no longer need the cable: enable ADB over Wi-Fi, until the next restart of the robot.

```
adb tcpip 5555
```

Once Toque is installed, *Settings › Advanced › ADB over Wi-Fi* on the robot's screen turns it on or
off without the cable; Toque turns it off at every restart (0.14.0 and later), so turn it on again
after one. Only do this on your home network: your PC's `%USERPROFILE%\.android\adbkey.pub`, saved by
step 2.1, lets it run any command on the robot, and an unknown computer brings up *Allow USB
debugging?* on the robot's screen (refuse it if it is not yours). Once enabled, you can disconnect the
USB cable and perform the next steps and updates over Wi-Fi (`tools\install-robot.ps1 -Ip <robot IP>`).

## 3. Install Toque

1. Download the latest `Toque-X.Y.Z.apk` from the
   [Releases page](https://github.com/Wuki60/MrCuisineVibeConnect/releases), or build it in
   Android Studio (see the README). With a downloaded APK, add `-Apk <path to the APK>` below.
2. `powershell -ExecutionPolicy Bypass -File tools\install-robot.ps1`
   (over Wi-Fi: add `-Ip <robot IP address>`). It uses the adb of `C:\Toque\platform-tools` when
   it is there, and stops with the reason if the install is refused or if the file on the robot is
   not the one it sent.
3. The script also allows Toque in Magisk (no prompt on the robot: Magisk's prompt closes by
   itself after 10 s and then refuses), installs a boot script that allows it again at every
   start (Magisk 31 forgets the permission of every app each time an Android 6 device starts) and
   opens Toque first, and checks that Magisk's busybox, which Toque needs for the serial port, is
   in place.

## 4. First run — EMPTY bowl

1. At first start, Toque asks *Which robot is this?*: choose **Monsieur Cuisine Connect** (until then
   it sends nothing to the motor base). Then **Settings › Advanced › Machine › Real machine › Apply** (in demo mode, a dot marks
   *Advanced* in the menu on the left of Settings). Toque turns off the stock app's motor service (reversible) and opens the
   serial port.
2. Success: the badge at the top right must read Ready with **no Demo or Twin marker** **and** the
   journal must show the real link, e.g. `liaison ouverte : Base moteur (/dev/ttyMT…)`; `Démo (base simulée)`
   means the mode was not applied. If not: Settings › Advanced › Motor base diagnostics (are frames
   received?) and Log.
3. Empty bowl, lid closed, **hand near the main switch**:
   - Manual cooking: 10 s, speed 2 → the motor runs, then stops on its own.
   - Open the lid during a run → immediate stop, "Paused: lid open".
   - 30 s at 37 °C, speed 1 → the heater starts (Diagnostics: target 37 °C). Some bases report the
     bowl temperature in steps (0 below 37 °C, then 37, 45, 50…, shown as "< 37 °C" at first): on
     those, the displayed value only changes once the bowl reaches 37 °C.
   - Scale: put an object of known weight on it, Tare.
   - Diagnostics: remove the bowl and watch "Bowl detected". If it changes correctly, you can
     enable Settings › Safety › Require bowl detection.
4. At the slightest abnormal behaviour: **main switch**, then `tools\restore-robot.ps1`.

## 5. Toque at startup

The robot has no Android Home or Back button. Toque opens by itself when the robot starts, and
whenever it opens another app (the stock app, the Android settings), a **Back to Toque** button
stays on top of it (you can drag it). Hidden access to the Android settings: tap the clock at the
top right 5 times quickly.

To open Toque from the PC: `adb shell am start -n app.toque/.ui.MainActivity`.

## 6. Lidl recipes

**Settings › Recipes › Lidl › Sync** (the robot needs Wi-Fi). Toque downloads the official
Monsieur Cuisine connect recipes from monsieur-cuisine.com, then their photos: about 15 minutes the
first time, then only new or changed recipes. After that, the sync runs every night at 3:30 am.
Recipes are in the interface language (French by default).

Other source: **Import from the stock app** copies the recipes already in the stock app (they
replace the website's). If the stock app has none yet, **Open the stock app** lets it sync with
Lidl's servers; come back with the **Back to Toque** button. If that import fails, the file
`Android/data/app.toque/files/diagnostic-recettes.txt` describes the stock database.

## Going back to the stock app

- From Toque: Settings › Advanced › Back to the stock app.
- From the PC: `powershell -ExecutionPolicy Bypass -File tools\restore-robot.ps1 -Uninstall`

Toque itself only disables the stock app's motor service, which both methods undo; Toque then no
longer opens at startup. What the installation changed underneath stays: Magisk in `boot`, TWRP in
`recovery`, three ADB lines in `/system/build.prop` and the deleted `/system/recovery-from-boot.p`
(copies of the originals: `C:\Toque\system-originals`). To remove Magisk and TWRP as well, flash
your two original images back (end of section 2).

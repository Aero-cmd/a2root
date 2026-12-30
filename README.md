# aeroroot

aeroroot gives Meta Quest 2, Quest 3 and Quest 3S a **temporary root** that lives
in RAM only. A reboot removes root. A factory reset removes all files.

The repo has two parts:

- `app/` - the AEROROOT Android app (package `com.a2studio.aeroroot`).
- `aeroroot.sh` - a small PC helper that downloads the official Tiramisu release,
  checks its checksum, reads your headset build, and installs the app over USB.
  It contains no exploit code.

## Quick start

1. In the Meta Horizon phone app, turn on **Developer Mode** for the headset.
2. Connect the headset by USB, wake it, and tap **Allow** on the USB debugging
   prompt.
3. In the headset, open **Settings > System > Developer > Wireless debugging**
   and turn it on.
4. Open the AEROROOT app, go to **ROOT**, pair with the 6-digit code and pairing
   port, then connect with the port shown under **IP address & Port**.
5. Tap **ACQUIRE TEMPORARY ROOT**.

## AEROROOT app v2.0.0

The prebuilt APK is stored at `downloads/AEROROOT.apk` and `dist/AEROROOT.apk`.
The UI uses SF Pro Expanded Bold Italic for titles and Inter for body text,
with a dark gradient theme and animated cards, tabs, progress, and status orb.
It has four tabs:

- **ROOT** - wireless ADB pairing and discovery, headset facts, live status,
  and the temporary root engine. It supports Quest 2 build
  `52371960030000150` (Mochi + KernelSU) and Quest 3 / 3S (4oot).
- **GAMES** - game library with launch buttons and per-app root grants.
- **TWEAKS** - performance tweaks, charging light, safety tools, and a raw root
  command runner.
- **LOGS** - color-coded session console with copy and clear.

Download to `~/Downloads`:

```sh
mkdir -p ~/Downloads
curl -L -o ~/Downloads/AEROROOT.apk https://github.com/Aero-cmd/aeroroot/raw/main/downloads/AEROROOT.apk
```

If you already have this repo, copy the file instead:

```sh
mkdir -p ~/Downloads
cp downloads/AEROROOT.apk ~/Downloads/AEROROOT.apk
```

Check the file before install:

```sh
sha256sum ~/Downloads/AEROROOT.apk
```

Expected: 55,905,024 bytes, SHA-256
`7c4b9d99bca3fe66c64c5a97da193aef805019a6d40f1d77e60a7813b9a06ea5`.

AEROROOT uses a new package name (`com.a2studio.aeroroot`), so it installs as a
separate app from older builds.

Install on the headset:

```sh
adb install -r -g ~/Downloads/AEROROOT.apk
adb shell monkey -p com.a2studio.aeroroot -c android.intent.category.LAUNCHER 1
```

### Root engine and UI notes

- **Root engine reverted to RioRoot**: the exploit binaries and scripts are the
  original RioRoot files. The Quest 2 scripts grant superuser to
  `com.a2studio.aeroroot` instead of RioRoot. There are no extra guard scripts,
  patched binaries, retries, or boot-animation hooks.
- **Gilla removed**: the app has no Gilla launcher, Gilla bypass scripts, Game
  Shield, Frida injector, or related assets.
- **Quest 2 flow**: pushes `mochi_q2` and `su`, runs Mochi, then runs the
  original `q2_stage.sh` and `q2_fix_sukisu.sh` to load KernelSU, apply the
  RAM-only `app_process64` shim, grant superuser, and install SukiSU Nova.
- **Quest 3 / 3S flow**: pushes `4oot`, `4oot-root`, `ksud`, `ksu_grant`, the
  KernelSU module and SukiSU Nova v3.0.0, runs 4oot, probes `su`, and grants
  superuser.
- **Temporary by design**: root lives in RAM until reboot. SELinux may stay
  Permissive while root is active.
- **KernelSU ready check**: the status shows direct `su` only when KernelSU
  answers as uid 0.

## Tiramisu APK

aeroroot downloads the unmodified official APK:
- File: `tiramisu.apk` (saved as `dist/tiramisu-v0.1.4.apk`)
- Size: 132,314,092 bytes
- SHA-256: `f4e03f80c19e58197d804127cb3053ff2be068a10fcc52c13a25059f26bf0ddc`

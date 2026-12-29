# a2root

a2root gives Meta Quest 2, Quest 3 and Quest 3S a **temporary root** that lives
in RAM only. It installs the open-source Tiramisu app (v0.1.4) on the headset.
A reboot removes root. A factory reset removes the app and all traces.

a2root is a small PC helper. It downloads the official Tiramisu release,
checks its checksum, reads your headset build, and installs the app over USB.
It contains no exploit code.

## Quick start

1. In the Meta Horizon phone app, turn on **Developer Mode** for the headset.
2. Connect the headset by USB, wake it, and tap **Allow** on the USB debugging
   prompt.
3. On the PC, install Android platform-tools and Python 3, then run:

   ```sh
   ./a2root.sh
   ```

   `./a2root.sh --check` only reads the headset and checks the build.
   `./a2root.sh --download` only downloads and verifies the APK.
4. Open **Library > Unknown Sources > tiramisu** in the headset.
5. In the app, open **ADB & Boot Root**. Turn on **Wireless debugging** in the
   headset settings and pair with the 6-digit code.
6. Go back and tap **ROOT**. Wait for "All set".
7. Leave **Root on Boot** off so the root stays temporary.

## A2ROOT app v1.0.1 (Quest 2 build 300)

The prebuilt APK is stored in the repo at `downloads/A2ROOT.apk` (80407109 bytes, SHA-256 `d9beb65f5e0fc2f8eea2c190a965d192204bc8a1df878e4d4775d8974a43872c`). It is built
from the RioRoot flow and has a custom Aurora UI with four tabs:

- **ROOT** - wireless ADB pairing, headset facts, live status, and the temporary
  root engine. It supports Quest 2 build `52371960030000150` (Mochi + KernelSU)
  and Quest 3 / 3S (4oot).
- **GAMES** - Game Shield, a featured GILLA launcher, game library launch buttons,
  and per-app root grants.
- **TWEAKS** - performance tweaks from the RioRoot mod set, safety tools, and a
  raw root command runner.
- **LOGS** - color-coded session console with copy and clear.

### Download to ~/Downloads

On the PC, download the APK into your Downloads folder:

```sh
mkdir -p ~/Downloads
curl -L -o ~/Downloads/A2ROOT.apk https://github.com/Aero-cmd/a2root/raw/main/downloads/A2ROOT.apk
```

If you already have this repo, copy the file instead:

```sh
mkdir -p ~/Downloads
cp downloads/A2ROOT.apk ~/Downloads/A2ROOT.apk
```

Check the file before install:

```sh
sha256sum ~/Downloads/A2ROOT.apk
```

Check the values: `A2ROOT.apk` is 80407109 bytes, SHA-256 `d9beb65f5e0fc2f8eea2c190a965d192204bc8a1df878e4d4775d8974a43872c`.

### Install on the headset

```sh
adb install -r -g ~/Downloads/A2ROOT.apk
adb shell monkey -p com.a2studio.aurora -c android.intent.category.LAUNCHER 1
```

In the app, open **ROOT**, pair Wireless debugging with the 6-digit code and
pairing port, then connect with the port shown under **IP address & Port**.
Tap **ACQUIRE TEMPORARY ROOT**. After root is live, open **GAMES** and tap
**LAUNCH GILLA WITH SHIELD** (or launch another game).

### What is different from RioRoot

- SELinux returns to **Enforcing** after setup when the KernelSU policy allows
  it. If Enforcing breaks `su`, the engine reverts to Permissive.
- The global `/system/bin/app_process64` mount shim from RioRoot is not used.
- `mochi_q2`, `/data/local/tmp/su`, and the Mochi log are deleted after KernelSU
  and direct `su` are verified.
- **Game Shield** injects `rootbypass.js` into Meta App Safety (`com.oculus.appsafety`)
  before launch. It hides `su`, busybox, modern KernelSU / SukiSU / Tiramisu
  paths, root packages, boot properties, and `/proc/mounts` from App Safety.
  It patches `rootbypass.js` to hide `com.sukisu.nova`, `com.a2studio.aurora`,
  and the bundled root paths. It does not modify any game file, and it does not
  include the Kestral Gilla mod menu or cheat payload.
- Game launches use the Quest library broadcast path (with fallbacks) so VR
  sessions start correctly.
- If root is not active, **LAUNCH** starts the game without the shield instead
  of failing.
- **Game Shield proof check**: the shield counts as active only when
  `rootbypass.js` prints `[bypass] all hooks active`. Old watchers that only
  checked the injector exit code re-arm automatically (shield engine version
  `a2shield-2`, Kestral v1.0.13 behavior).
- **Charging rainbow**: open **TWEAKS** and turn on **Rainbow side light**.
  It cycles the Quest 2 red, green and blue side LEDs while the headset
  charges. It restores the stock LED state when you unplug. It needs root,
  and the first use needs ADB to copy the small light script.
- **Root status grace**: if one `su` probe times out, the app keeps the last
  root state for up to 25 seconds and retries. It no longer shows
  "Acquire temporary root" during a short KernelSU stall.

### Build

```sh
bash app/build.sh
```

The script uses the JDK, Android build-tools 34, libadb 3.1.1, spake2-java,
Bouncy Castle, and Conscrypt in `.scratch`. It recompiles libadb and spake2 so
the bundled d8 can dex them, signs `dist/A2ROOT.apk`, and copies the result to
`downloads/A2ROOT.apk`.

### Limits

- The APK is built and signature-verified, but it has **not been run on a
  headset** yet. Treat the UI, root flow, and shield as untested on device.
- Root is temporary and resets on reboot.
- The charging rainbow uses `/sys/class/leds/red`, `green`, and `blue`. It is
  written for Quest 2. Other headsets may not have those LED paths.
- Game Shield hides root from Meta App Safety. It does not patch GILLA's own
  in-game integrity checks. Use of root hiding or mods can break game rules.
- `rootbypass.js` and `frida_injector` come from the Kestral Gilla pack.
  See `assets/NOTICE.txt` and `assets/licenses/` inside the APK.

## Compatibility

The app only runs on builds in its own target list. Latest builds covered as of
27 December 2026 (read from the app's `targets.json`):

| Headset | Newest build covered | Kernel |
| --- | --- | --- |
| Quest 2 | `52371960023100150` | `4.19.325-cip132-st16-g78e749c3966f` |
| Quest 3 | `52433670036000520` | `5.10.246-gd7102a837402` |
| Quest 3S | `3814840024700610` | `5.10.246-gd7102a837402` |
| Quest 3S (Xbox) | `836890024401570` | `5.10.246-gd7102a837402` |
| Quest Pro | `51503870024400340` | `4.19.325-cip128-st12-g49638c7a8637` |

Newer builds are not covered. For example, the December Quest 3 and Quest 3S
builds with kernel `5.10.252-g3da587732ff5` are not in the list. The Quest 2
build `52371960023100150` is in the list, but the Tiramisu issue tracker has a
report that root fails on it.

To see the full list, check `assets/fugu/targets.json` inside the APK.

## Limits

- Root only lasts until the next reboot.
- Run the exploit once per boot. A second run in the same boot can restart VR.
- Check your build with `./a2root.sh --check` before you try.
- This is a third-party community tool, not a Meta product.
- Keep a backup plan: a bad run can crash or restart the headset.

## Remove everything

Do a factory reset from the headset settings or the Meta Horizon app. That
removes the app, root, and all data.

## Credit

Tiramisu is made by Byte and Axiom.
Release: <https://github.com/justbytee/tiramisu/releases/tag/q2>
Source mirror: <https://github.com/ggman9191/tiramisu>

a2root downloads the unmodified official APK:
- File: `tiramisu.apk` (saved as `dist/tiramisu-v0.1.4.apk`)
- Size: 132,314,092 bytes
- SHA-256: `f4e03f80c19e58197d804127cb3053ff2be068a10fcc52c13a25059f26bf0ddc`

<div align="center">

# 🎮 TV Remote Simulator

### **Floating Mobile TV Test Remote • Universal Bluetooth HID TV Remote • Wi-Fi TV Bridge**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-100%25-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Min SDK](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-0288D1?style=for-the-badge)
![Universal TV](https://img.shields.io/badge/Universal%20TV-Bluetooth%20HID%20(API%2028+)-651FFF?style=for-the-badge&logo=bluetooth&logoColor=white)
![Size](https://img.shields.io/badge/Dependencies-Zero%20Libs%20(~300KB)-FF6D00?style=for-the-badge)
![Keyboard](https://img.shields.io/badge/Default%20Keyboard-Gboard%20Untouched-00C853?style=for-the-badge)

**Test your Android TV app directly on your phone with Gboard untouched — or turn your phone into a real physical Bluetooth remote for ANY Android TV, Google TV, or Fire TV with ZERO TV-side code.**

[Quick Start](#-5-minute-quick-start) • [3 Modes](#-the-3-modes-compared) • [Setup Guides](#-complete-setup-guides) • [Overlay Controls](#-overlay--handheld-controls) • [TV App Integration](#-main-tv-app-integration-modes-1--3) • [Permissions](#-permissions-reference) • [Troubleshooting](#-troubleshooting--faq)

</div>

---

## 🧭 How It Works

```mermaid
flowchart LR
    Phone["📱 TV Remote Simulator\n(Floating Overlay + Handheld)"]
    Phone -->|"🟢 Mobile Test\nLocal Broadcast"| MobileTV["📲 Your TV App\n(on Mobile + Gboard Intact)"]
    Phone -->|"🟣 Universal TV\nBluetooth HID (API 28+)"| AnyTV["📺 ANY Android / Google TV\n(Home • YouTube • Netflix • Vol)"]
    Phone -->|"🔵 Wi-Fi TV\nTCP IP:Port + PIN"| MainTV["📡 Your Main TV App\n(HELLO + Auto-QWERTY Sync)"]
```

---

## ✨ Key Benefits

| Icon | Benefit | Why You'll Love It |
| :---: | :--- | :--- |
| ⌨️ | **Gboard Stays Untouched** | Test TV D-Pad & QWERTY input on your phone without ever switching your system keyboard. |
| 📺 | **True Universal TV Remote** | **Universal TV** uses Android's native `BluetoothHidDevice` profile — your TV recognizes your phone as a **real physical remote + keyboard** across Home, Settings, YouTube, Netflix, Prime Video, and Volume. |
| 📐 | **Resizable Floating Overlay** | Drag the corner handle (**`◢`**) to scale **`70%–145%`** (double-tap resets to **`100%`**) and tune opacity **`35%–100%`**. |
| 🤖 | **Smart Auto-QWERTY Split Mode** | Focusing a Search Box / `EditText` slides the **Compact D-Pad up** and opens **`0–9 + QWERTY`** below automatically. Tap **`↵ DONE`** or **`‹`** to auto-collapse back! |
| 🟢 | **Live Connected Device Bar** | Always see which TV or Target App is connected (`● TV Name`) across the Overlay, Main screen, and Handheld Remote — with one-tap **Disconnect**. |
| ⚡ | **Tiny & Ultra-Fast (~300 KB)** | 100% pure Android SDK & Kotlin — zero AndroidX, zero third-party dependencies, R8 shrinking enabled. |
| 🔐 | **No Hardcoded Ports** | **Wi-Fi TV** uses dynamic `ServerSocket(0)` port + random 4-digit Pair PIN displayed on your TV screen. |

---

## 🚀 The 3 Modes Compared

| Mode Tab | Badge | Purpose | TV Code Needed? | Where It Works | Extra Perks |
| :--- | :---: | :--- | :---: | :--- | :--- |
| **🟢 Mobile Test** | `TEST` | Test your TV app installed **on your phone** | Yes (`TvRemoteBridge.kt`) | Your target TV app on mobile | Target App Lock • Keeps Gboard • `EditText` auto-QWERTY |
| **🟣 Universal TV** | `TV` | Use phone as a **real physical remote** | **NO (Zero code!)** | **Entire TV OS & all apps** | Home, Back, Menu, Play/Pause, **Vol−, Mute, Vol+, Power** & Typing |
| **🔵 Wi-Fi TV** | `WIFI` | Test your **Main TV App** over Wi-Fi | Yes (`TvRemoteBridge.kt`) | Your Main TV App | Manual `IP:Port` + `PIN` • `HELLO` TV name • Two-way auto-QWERTY |

> **Which mode should I pick?**
> - Developing UI on your phone? Use **🟢 Mobile Test**.
> - Want to control **YouTube, Netflix, TV Home, or Volume**? Use **🟣 Universal TV**.
> - Debugging your Main TV App on a real TV with **instant auto-QWERTY**? Use **🔵 Wi-Fi TV**.

---

## ⚡ 5-Minute Quick Start

- [ ] Install the APK on your phone (**Android 7.0+** for Mobile Test / Wi-Fi TV; **Android 9.0+** for Universal TV).
- [ ] Grant **Display Over Other Apps** *(for the floating overlay)*.
- [ ] Enable **TV Remote Overlay Watcher** in **Accessibility Settings** *(for Target App Lock & auto-QWERTY)*.
- [ ] *(Optional)* Allow **Notifications** and add the **TV Remote** Quick Settings tile for one-tap ON/OFF.
- [ ] Pick your tab: **`Mobile Test`**, **`Universal TV`**, or **`Wi-Fi TV`** — done!

---

## 🛠️ Complete Setup Guides

### 1️⃣ One-Time System Permissions
Open the app and tap the two permission cards on the main screen:
1. **`PERMISSION 1: DISPLAY OVER OTHER APPS`** → Enable the toggle so the glossy remote can float above apps.
2. **`PERMISSION 2: ACCESSIBILITY OVERLAY WATCHER`** → Enable **TV Remote Overlay Watcher** so the overlay auto-shows on your Target App and detects when a text field (`EditText`) gets focus.
3. **Quick Settings Tile (Recommended)** → Pull down your phone's notification shade → Edit tiles → drag **`TV Remote`** in for instant pause/resume anytime.

---

### 2️⃣ Mode 1: 🟢 Mobile Test (Local Broadcast)
*Best for testing your Android TV app installed directly on your phone.*

1. Select the **`Mobile Test`** tab.
2. Tap **`TARGET TV APP LOCK`** and choose your TV app (or **`★ All Apps`**).
3. Tap the **`MODE 1: MOBILE TEST`** card to open & copy **`TvRemoteBridge.kt`**, then add it to your TV app's Activity (`attach(this)` in `onCreate`, `detach(this)` in `onDestroy`).
4. Tap **`Launch Locked Target TV App`** — the floating remote appears automatically while **Gboard remains your default keyboard**.
5. **Instant sanity check:** Tap **`Open TV Focus Test Playground`** inside the app to test D-Pad cards, Long-OK, and Search Box auto-QWERTY right away!

---

### 3️⃣ Mode 2: 🟣 Universal TV (Bluetooth HID — Works Everywhere)
*Turns your phone into a real Bluetooth Keyboard + Consumer Control Remote. **Requires Android 9+ (API 28+).***

1. Select the **`Universal TV`** tab.
2. Tap **`1. Make Discoverable`** *(grant Bluetooth Connect & Advertise permissions when prompted on Android 12+)*.
3. On your TV, open:
   **`Settings → Remotes & Accessories → Add accessory`** → select your phone.
4. Back on your phone, tap **`2. Pick Paired TV`** and select your TV from the list.
5. Tap **`3. Connect TV Remote`**.
6. Wait for **`● Connected: <TV Name> • Universal BT HID`** (green dot)!
7. Use either the **floating overlay** or tap **`Open Remote`** for the full-screen handheld remote with **Volume, Mute & Power** buttons.

> **Note:** On **Universal TV** mode, the phone sends standard HID Keyboard reports (Arrows, Enter, Typing) + Consumer Control reports (Home `0x0223`, Back `0x0224`, Menu `0x0040`, Play/Pause `0x00CD`, Vol+ `0x00E9`, Vol− `0x00EA`, Mute `0x00E2`, Power `0x0030`) — **no app installation or code is needed on the TV**.

---

### 4️⃣ Mode 3: 🔵 Wi-Fi TV (Manual Pairing + Two-Way Auto-QWERTY)
*Best for testing your own Main TV App over Wi-Fi with live connected TV info and automatic keypad switching.*

1. Make sure both **phone and TV are on the same Wi-Fi network**.
2. In your Main TV App, display the `ip`, `wifiPort`, and 4-digit `pairCode` returned by `TvRemoteBridge.attach(this) { info -> ... }`.
3. On your phone, select the **`Wi-Fi TV`** tab.
4. Enter **TV IP** *(you can also paste `192.168.1.25:43123` directly into the IP box — it auto-splits IP & Port!)*, **Port**, and **Pair PIN**.
5. Tap **`Connect Wi-Fi`**.
6. The top bar updates to **`● Connected: <TV Model> (IP:Port) • Wi-Fi`** with a red **`Disconnect`** button.
7. Whenever a text field gains focus on the TV, the phone automatically switches to **Split Mode** (D-Pad on top + QWERTY below)!

---

## 🎯 Overlay & Handheld Controls

### Floating Overlay Controls
| Control / Gesture | Location | Behavior |
| :--- | :--- | :--- |
| **`⋮⋮` Drag Grip** | Top bar | Drag to reposition the floating remote anywhere on screen |
| **`TEST` / `TV` / `WIFI`** | Top bar badge | Shows the currently active mode |
| **`● Device Pill`** | Under top bar | Live status dot (🟢 Connected/Active, 🟠 Disconnected) + TV name or Target App |
| **`D-Pad` / `Swipe`** | Top bar chip | Toggles tactile `▲ ▼ ◀ ▶ OK` buttons vs. **Swipe Trackpad** |
| **`⌨` / `▾`** | Top bar chip | Opens / closes **Split Mode** (`Compact D-Pad Top + 0–9 & QWERTY Bottom`) |
| **`—`** | Top bar chip | Collapses overlay into a tiny floating pill (`📺 TV`) |
| **`✕`** | Top bar chip | Hides overlay (sets Master Switch OFF) |
| **Long-Press `OK`** | Center button | Sends `KEYCODE_DPAD_CENTER` with `FLAG_LONG_PRESS` (context menu) |
| **Hold Arrow Keys** | `▲ ▼ ◀ ▶` | Smooth auto-repeat scrolling (starts after `360ms`, repeats every `140ms`) |
| **`‹`** *(Back)* | Utility row | Sends Back key and **auto-closes** QWERTY if open |
| **`⌂` / `☰` / `⏯`** | Utility row | Sends Home, Menu, and Play/Pause |
| **`↵ DONE`** | QWERTY bottom row | Sends Enter/Search and **auto-closes** QWERTY back to Compact D-Pad |
| **`◢` Resize Handle** | Bottom-right corner | Drag to resize **`70%–145%`** • **Double-tap** to reset to **`100%`** |

### Full-Screen Handheld Remote Extras
Tap **`Open Remote`** inside **`Universal TV`** or **`Wi-Fi TV`** for large thumb-friendly buttons plus:
- **`🔉 Vol−`** • **`🔇 Mute`** • **`🔊 Vol+`** • **`⏻ Power`** *(native on Universal TV Bluetooth HID)*
- **`⌨ QWERTY`** toggle with `0–9`, `A–Z`, `⌫`, `SPACE`, and **`↵ DONE`** auto-close
- Live **`Disconnect`** button in the top status bar

---

## 🧩 Main TV App Integration (Modes 1 & 3)

> **Skip this section if you only use 🟣 Universal TV (Bluetooth HID)!**

### Quick Setup in Your Main TV App
1. Inside this remote app, tap the **`Mobile Test`** card (or **`TV Code`** inside **`Wi-Fi TV`**) and tap **`Copy Code`**.
2. Save it as `TvRemoteBridge.kt` in your Main TV App.
3. Call `attach()` and `detach()` in your Activity:

```kotlin
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    TvRemoteBridge.attach(this) { info ->
        // Display on your TV pairing screen:
        // IP: info.ip | Port: info.wifiPort | PIN: info.pairCode
    }
}

override fun onDestroy() {
    TvRemoteBridge.detach(this)
    super.onDestroy()
}
```

### Already Have `TvRemoteBridge.kt`? (2-Line Upgrade Prompt)
If your TV app already has an older `TvRemoteBridge.kt`, paste this prompt into your TV app's AI assistant:

> *"Update `TvRemoteBridge.kt` with two additions: (1) In `handleClient`, track active `BufferedWriter`s in a `CopyOnWriteArrayList` and immediately send `HELLO:${Build.MODEL}:${activity.packageName}\n` (plus `FOCUS:TEXT_ON\n` if a text field is focused) on connect. (2) In `attach`/`detach`, register/unregister a `ViewTreeObserver.OnGlobalFocusChangeListener` on `decorView` that broadcasts `FOCUS:TEXT_ON\n` when `newFocus is EditText || newFocus?.onCheckIsTextEditor() == true` and `FOCUS:TEXT_OFF\n` when focus leaves."*

### Protocol Specification
| Direction | Channel | Payload | Purpose |
| :--- | :--- | :--- | :--- |
| Phone → TV | Broadcast | `shree.remote.sim.ACTION_REMOTE_KEY` | Extras: `key_code` (`Int`), `remote_action` (`String`), `long_press` (`Boolean`), `text_char` (`String?`) |
| Phone → TV | Wi-Fi TCP | `PAIR:<pin>\n` | Authenticates the connection using the TV's 4-digit PIN |
| Phone → TV | Wi-Fi TCP | `KEY:<keyCode>:<0\|1>:<textChar>\n` | Sends D-Pad, OK, Long-OK (`1`), Back, Menu, Media, or character |
| Phone → TV | Wi-Fi TCP | `TEXT:<textChar>\n` | Sends text character when `keyCode == 0` |
| TV → Phone | Wi-Fi TCP | `HELLO:<Build.MODEL>:<packageName>\n` | Shows the live TV name in the phone's device bar |
| TV → Phone | Wi-Fi TCP | `FOCUS:TEXT_ON\n` / `FOCUS:TEXT_OFF\n` | Auto-opens / auto-closes QWERTY below the D-Pad |

---

## 🔒 Permissions Reference

Matches `app/src/main/AndroidManifest.xml` (least-privilege setup):

| Permission | Scope | Why It's Needed |
| :--- | :--- | :--- |
| `SYSTEM_ALERT_WINDOW` | Special | Draws the floating remote overlay on top of other apps |
| `BIND_ACCESSIBILITY_SERVICE` | Service | Watches the locked target app & detects `EditText` focus for auto-QWERTY |
| `POST_NOTIFICATIONS` | Android 13+ | Shows the quick ON/OFF remote toggle notification |
| `QUERY_ALL_PACKAGES` | Install-time | Lists installed mobile & Leanback TV apps in the Target App Picker |
| `INTERNET` & `ACCESS_NETWORK_STATE` | Install-time | Connects to your TV app over local Wi-Fi in **Wi-Fi TV** mode |
| `BLUETOOTH` & `BLUETOOTH_ADMIN` | Android ≤ 11 | Legacy Bluetooth pairing & HID profile access (`maxSdkVersion="30"`) |
| `BLUETOOTH_CONNECT` | Android 12+ | Lists paired TVs & connects `BluetoothHidDevice` |
| `BLUETOOTH_ADVERTISE` | Android 12+ | Allows **`1. Make Discoverable`** so your TV can find & pair with your phone |

---

## 🏗️ Build From Source & Architecture

```bash
# Build debug APK (R8 shrinking enabled -> ~300 KB)
./gradlew assembleDebug
```

> **Note:** `app/build.gradle` intentionally keeps `dependencies {}` empty and `android.useAndroidX=false` so the simulator stays ultra-lightweight and fast to install.

```text
app/src/main/java/shree/remote/sim/
├── MainActivity.kt               # Clean 3-tab UI + Live Device Bar + Settings cards
├── HandheldRemoteActivity.kt     # Full-screen remote (D-Pad, Vol−/Mute/Vol+, Power, QWERTY)
├── GlossyRemoteOverlay.kt        # Floating overlay (Drag, Resize ◢, D-Pad/Swipe, Split QWERTY)
├── RemoteAccessibilityService.kt # Window watcher & EditText focus auto-QWERTY detector
├── BluetoothHidController.kt     # BluetoothHidDevice (API 28+) Keyboard + Consumer Control
├── RemoteTransportManager.kt     # Unified router (Broadcast / HID / Wi-Fi) + TvRemoteBridge snippet
├── RemotePrefs.kt                # SharedPreferences persistence (mode, scale, opacity, pairing)
├── RemoteQuickTileService.kt     # Quick Settings tile ON/OFF toggle
└── TvTestActivity.kt             # Built-in TV Focus & Search test playground
```

---

## 🔧 Troubleshooting & FAQ

<details>
<summary><b>🟣 Universal TV won't pair or connect to my TV</b></summary>

- Confirm your phone runs **Android 9 (API 28) or newer** and Bluetooth is ON.
- Close any other Bluetooth remote/keyboard app (Android only lets one app hold the `BluetoothHidDevice` slot at a time).
- On the TV, forget any old entry for your phone in **Remotes & Accessories**, tap **`1. Make Discoverable`** on the phone, and pair again.
- After pairing once, tap **`2. Pick Paired TV`** → **`3. Connect TV Remote`**.
</details>

<details>
<summary><b>🟢 Floating overlay is not showing over my TV app</b></summary>

- Verify both **`PERMISSION 1: Display Over Other Apps`** and **`PERMISSION 2: Accessibility Overlay Watcher`** show **`✓`**.
- Verify **`MASTER OVERLAY SWITCH`** is **`● ON`**.
- Confirm **`TARGET TV APP LOCK`** is set to your app (or **`★ All Apps`**).
</details>

<details>
<summary><b>⌨️ QWERTY keypad doesn't auto-open when focusing a Search Box</b></summary>

- Confirm **`AUTO-OPEN QWERTY ON TEXT FOCUS`** is **`● ON`** in Settings.
- In **Mobile Test**: the focused view must be an editable `EditText` (or report `isEditable = true`).
- In **Wi-Fi TV**: confirm your TV app's `TvRemoteBridge.kt` includes the `OnGlobalFocusChangeListener` sending `FOCUS:TEXT_ON\n` and `FOCUS:TEXT_OFF\n`.
- In **Universal TV**: Bluetooth HID is one-way (no focus events from third-party TV apps), so tap **`⌨`** anytime to open/close QWERTY manually!
</details>

<details>
<summary><b>🔵 Wi-Fi TV shows "Failed" or "Lost connection"</b></summary>

- Ensure both phone and TV are connected to the **same Wi-Fi network** (no guest/AP isolation).
- Re-check the dynamic **IP**, **Port**, and **Pair PIN** shown on the TV screen (they change if the TV app restarts).
- Make sure your TV app's `AndroidManifest.xml` includes `<uses-permission android:name="android.permission.INTERNET" />`.
</details>

<details>
<summary><b>📐 Overlay is too big or too small</b></summary>

- Drag the **`◢`** corner handle at the bottom-right of the floating overlay to resize between **`70%`** and **`145%`**.
- **Double-tap** **`◢`** (or tap **`OVERLAY SIZE SCALE`** in Settings) to reset to **`100%`**.
</details>

---

<div align="center">

**Built for fast Android TV development & effortless universal TV control.** 📺✨

</div>
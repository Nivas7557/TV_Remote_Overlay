<div align="center">

# 🎮 TV Remote Simulator

### **Floating Mobile TV Test Remote • Universal Bluetooth HID TV Remote • Wi-Fi TV Bridge**

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-100%25-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Min SDK](https://img.shields.io/badge/Min%20SDK-24%20(Android%207.0)-0288D1?style=for-the-badge)
![HID](https://img.shields.io/badge/Universal%20TV-Bluetooth%20HID%20(API%2028+)-651FFF?style=for-the-badge&logo=bluetooth&logoColor=white)
![Dependencies](https://img.shields.io/badge/Third--Party%20Libs-Zero%20(~300KB)-FF6D00?style=for-the-badge)
![Keyboard](https://img.shields.io/badge/Default%20Keyboard-Gboard%20Untouched-00C853?style=for-the-badge)

**Test your Android TV app directly on your phone — or turn your phone into a real Universal Bluetooth Remote for ANY Android TV / Google TV / Fire TV with ZERO TV-side code.**

</div>

---

## ✨ Why TV Remote Simulator? (Key Benefits)

| Benefit | What It Means For You |
| :--- | :--- |
| ⌨️ **Keeps Gboard Untouched** | No need to switch your phone's default keyboard in Settings during testing. |
| 📺 **True Universal TV Control** | **Universal TV (Bluetooth HID)** acts like a real physical Bluetooth remote + keyboard — works on **Home, Settings, YouTube, Netflix, Prime Video, Hotstar**, and every app with **zero code on the TV**. |
| 🧩 **Floating Smart Overlay** | Floats neatly over your target app with **D-Pad buttons**, **Swipe Trackpad**, **Live Device Pill (`● TV Name`)**, **Corner Resize Handle (`◢`)**, and **Opacity Control (`35%–100%`)**. |
| 🤖 **Auto-QWERTY Split Mode** | When a Search Box / `EditText` gets focused, the **D-Pad shifts up** and the **`0–9 + QWERTY` keypad opens below** automatically — and closes back on **`↵ DONE`**, **`‹ Back`**, or leaving focus. |
| ⚡ **Ultra-Lightweight (~300 KB)** | Zero AndroidX, zero external libraries, R8 minification & resource shrinking enabled. |
| 🔄 **Instant Quick Controls** | Toggle the floating remote anytime from the **Notification Shade** or **Quick Settings Tile**. |
| 🔐 **Manual Wi-Fi Pairing** | Dynamic port + random 4-digit Pair PIN for testing your own Main TV App over Wi-Fi — no hardcoded ports! |

---

## 🚀 3 Clean Modes (Comparison Table)

| Mode Tab | Best For | TV-Side Code Needed? | Works On | Key Highlights |
| :--- | :--- | :---: | :--- | :--- |
| 🟢 **Mobile Test** | Testing your TV app installed **on your phone** | Yes (`TvRemoteBridge.kt` Broadcast) | Your TV app on mobile | Keeps Gboard untouched • Target App Lock • Auto-QWERTY on `EditText` focus |
| 🟣 **Universal TV** | Real physical remote for **any TV** | **NO (Zero code!)** | **Entire TV** (Home, YouTube, Netflix, Settings, Volume, Power) | Android `BluetoothHidDevice` (API 28+) • Composite Keyboard + TV Consumer Remote |
| 🔵 **Wi-Fi TV** | Testing your **Main TV App** on TV over Wi-Fi | Yes (`TvRemoteBridge.kt` Wi-Fi server) | Your Main TV App | Manual `IP`, dynamic `Port`, `Pair PIN` • Two-way `HELLO` TV model + `FOCUS:TEXT_ON/OFF` auto-QWERTY |

---

## 🛠️ Complete Setup Guidelines

### 1️⃣ Common Permissions (One-Time Setup)
1. **Display Over Other Apps** — Required to show the floating glossy remote overlay.
2. **Accessibility Overlay Watcher** — Detects your locked Target App to auto-show/hide the floating remote and auto-open QWERTY when a text box is focused.
3. *(Optional)* **Notifications** — Enables the persistent ON/OFF toggle in the notification shade.

> 💡 **Tip:** Pull down Quick Settings and add the **TV Remote** tile for instant one-tap ON/OFF anywhere!

---

### 2️⃣ Mode 1: 🟢 Mobile Test (Local Broadcast)
Use this when your Android TV app is installed on your **mobile phone** for quick UI & D-Pad testing.

1. Select the **`Mobile Test`** tab in the app.
2. Tap **Target TV App Lock** and pick your TV app (or `All Apps`).
3. Tap **View & Copy TV Bridge Code** and drop `TvRemoteBridge.kt` into your TV app (see below).
4. Launch your TV app — the floating remote appears automatically while **Gboard stays your default keyboard**!
5. Try the built-in **Open TV Focus Test Playground** button to verify D-Pad, Long-OK, and Search auto-QWERTY immediately.

---

### 3️⃣ Mode 2: 🟣 Universal TV (Bluetooth HID — Original Remote Experience)
> **Requirement:** Phone running **Android 9+ (API 28+)** with Bluetooth enabled.

Turn your phone into a **native Bluetooth Remote & Keyboard** recognized directly by your TV OS:

1. Select the **`Universal TV`** tab.
2. Tap **`1. Make Discoverable`** *(grant Bluetooth Connect & Advertise permissions on Android 12+)*.
3. On your TV, go to:
   **`Settings → Remotes & Accessories → Add accessory`** and select your phone.
4. Back on your phone, tap **`2. Pick Paired TV`** and choose your TV.
5. Tap **`3. Connect TV Remote`** (or **`Open Remote`** for the full handheld remote with **D-Pad, Back, Home, Menu, Play/Pause, Vol−, Mute, Vol+, Power & QWERTY**).

✅ **Now controls everything on your TV** — Home screen, Settings, YouTube, Netflix, Prime Video, search typing, and volume — with **zero code** inside any TV app!

---

### 4️⃣ Mode 3: 🔵 Wi-Fi TV (Manual Pairing + Two-Way Auto-QWERTY)
Use this when testing your **own Main Android TV App** over the same Wi-Fi network with automatic connected TV details and smart keypad switching:

1. Add `TvRemoteBridge.kt` to your Main TV App and display the generated `ip`, `wifiPort`, and `pairCode` on the TV screen.
2. On your phone, select the **`Wi-Fi TV`** tab.
3. Enter **TV IP** *(supports `IP:Port` paste too!)*, **Port**, and **Pair PIN**.
4. Tap **`Connect Wi-Fi`**.
5. Once connected, the top banner displays **`● Connected: <TV Model> (IP:Port) • Wi-Fi`** with a **Disconnect** button, and focusing any text field on the TV automatically opens the QWERTY keypad below the D-Pad!

---

## 🎯 Smart Floating Overlay Controls

| Control / Gesture | Action |
| :--- | :--- |
| **`● Device Pill`** *(top bar)* | Shows live connection status (🟢 Active / 🟠 Disconnected) & TV model/target app |
| **Drag Top Bar** | Move the floating remote anywhere on screen |
| **Corner Handle (`◢`)** | Drag to resize overlay from **`70%`** to **`145%`** • **Double-tap** to reset to **`100%`** |
| **D-Pad / Swipe Mode** | Switch between tactile **`▲ ▼ ◀ ▶ OK`** buttons and **Swipe Gesture Trackpad** |
| **Long-Press `OK`** | Sends `KEYCODE_DPAD_CENTER` with `FLAG_LONG_PRESS` (context menus) |
| **`⌨` Key Button** | Manually toggle **Split Mode** (`Compact D-Pad Top + 0–9 & QWERTY Bottom`) |
| **`↵ DONE`** | Sends Enter/Search and **auto-closes** the QWERTY keypad back to Compact D-Pad |
| **Minimize / Close (`✕`)** | Collapse to a compact pill or pause the overlay |
| **Opacity Slider** | Smoothly adjust transparency from **`35%`** to **`100%`** |

---

## 🧩 Optional `TvRemoteBridge.kt` Protocol (Modes 1 & 3 Only)

> Not required for **Universal TV (Bluetooth HID)** mode!

You can copy the full ready-to-paste `TvRemoteBridge.kt` directly from the app (**`Mobile Test`** card or **`TV Code`** button in **`Wi-Fi TV`**).

| Direction | Message / Extra | Purpose |
| :--- | :--- | :--- |
| **Broadcast** | `shree.remote.sim.ACTION_REMOTE_KEY` | Extras: `key_code` (Int), `remote_action` (String), `long_press` (Boolean), `text_char` (String?) |
| **Phone → TV** | `PAIR:<pin>\n` | Authenticates the Wi-Fi connection with the TV's random 4-digit PIN |
| **Phone → TV** | `KEY:<keyCode>:<0\|1>:<textChar>\n` | Sends D-Pad, OK, Long-OK, Back, Menu, Media, or character input |
| **TV → Phone** | `HELLO:<Build.MODEL>:<packageName>\n` | Displays the live connected TV name in the phone's device info bar |
| **TV → Phone** | `FOCUS:TEXT_ON\n` / `FOCUS:TEXT_OFF\n` | Auto-opens / auto-closes the mobile QWERTY keypad below the D-Pad |

---

## 🏗️ Project Architecture

```text
app/src/main/java/shree/remote/sim/
├── MainActivity.kt               # Clean 3-tab UI (Mobile Test, Universal TV, Wi-Fi TV) + Device Bar
├── HandheldRemoteActivity.kt     # Full-screen remote with D-Pad, Volume, Mute, Power & QWERTY
├── GlossyRemoteOverlay.kt        # Floating overlay with resize handle (◢), D-Pad/Swipe & Split QWERTY
├── RemoteAccessibilityService.kt # Target app window watcher & EditText auto-QWERTY detector
├── BluetoothHidController.kt     # BluetoothHidDevice (API 28+) composite Keyboard + TV Consumer Remote
├── RemoteTransportManager.kt     # Unified dispatcher (Broadcast / HID / Wi-Fi) + TvRemoteBridge snippet
├── RemotePrefs.kt                # SharedPreferences state manager (scale, opacity, mode, pairing)
├── RemoteQuickTileService.kt     # Quick Settings Tile toggle
└── TvTestActivity.kt             # Built-in TV Focus & QWERTY test playground
```

---

## 🔧 Troubleshooting

- **Universal TV won't connect?**
  - Make sure your phone runs **Android 9 (API 28) or newer** and Bluetooth is ON.
  - Tap **`1. Make Discoverable`**, remove old pairing on the TV if stuck, and re-pair from TV **`Remotes & Accessories → Add accessory`**.
  - Close any other Bluetooth HID remote app competing for the phone's single HID profile slot.
- **Floating overlay doesn't appear?**
  - Confirm both **Display Over Other Apps** and **Accessibility Overlay Watcher** are enabled, and the **Master Overlay Switch** is **`● ON`**.
  - Check **Target TV App Lock** matches the app you're opening (or set it to `All Apps`).
- **QWERTY doesn't auto-open?**
  - Ensure **`AUTO-OPEN QWERTY ON TEXT FOCUS`** is **`● ON`** in Settings.
  - In **Wi-Fi TV** mode, ensure your TV app's `TvRemoteBridge.kt` includes the `OnGlobalFocusChangeListener` sending `FOCUS:TEXT_ON\n` / `FOCUS:TEXT_OFF\n`.
- **Wi-Fi connection fails?**
  - Verify both phone and TV are on the **same Wi-Fi network**, and double-check the dynamic **IP**, **Port**, and **Pair PIN** shown on the TV.

---

<div align="center">

**Built for fast Android TV development & effortless everyday TV control.** 📺✨

</div>
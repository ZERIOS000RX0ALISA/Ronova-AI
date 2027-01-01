# Ronova AI

A local-first, dark-themed native Android AI client designed for fast, private inference via **Ronova Server** and compatible local LLM backends.

[![Platform](https://img.shields.io/badge/Platform-Android%207.0%2B%20(API%2024--36)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![License](https://img.shields.io/badge/License-PolyForm%20Noncommercial%201.0.0-DC2626?style=flat-square)](./LICENSE)
[![Latest Release](https://img.shields.io/github/v/release/ZERIOS000RX0ALISA/Ronova-AI?style=flat-square&logo=github&label=Release&color=1C1C21)](https://github.com/ZERIOS000RX0ALISA/Ronova-AI/releases/latest)
[![Local-First](https://img.shields.io/badge/Privacy-Local--First%20%7C%20Private-2ECC71?style=flat-square)](#overview)

---

## Overview

Ronova AI separates **compute** from **interface**: heavy LLM inference runs on your own machine or home server (with GPU acceleration for low-latency responses), while the Android app delivers a fast, native Jetpack Compose experience over your **LAN**, **Tailscale**, or a password-protected remote HTTPS endpoint.

In addition to **Ronova Server**, the adapter layer also supports OpenAI-compatible servers (such as `llama-server`), as well as optional hosted API adapters (`Gemini`, `Anthropic`, and OpenAI-compatible endpoints) when you choose to configure them.

---

## Key Features

- **Real-Time Streaming & Telemetry**
  - Live Server-Sent Events (SSE) token streaming with interleaved timeline segments for thinking blocks, assistant text, and tool call events.
  - Per-response timing/speed metrics, a live elapsed timer during active generation, and clean collapsible error cards with one-tap **Copy**, **Retry**, and **Dismiss**.
  - Automatic `Authorization: Bearer` authentication handling: HTTP `401 Unauthorized` opens a password prompt and stores credentials mapped per server URL.

- **Multilingual & Rich Formatting**
  - Full **Arabic (RTL)** and **English (LTR)** support with dynamic layout direction (`TextDirection.Content`), plus System Default, French, German, Spanish, Japanese, Chinese, and Russian UI locales.
  - Streaming-resilient Markdown rendering supporting styled **LTR-isolated monospace code blocks** (with language badges, horizontal scrolling, Copy, and Canvas chips), LaTeX math blocks, tables, charts, diagrams, and interactive checklists.

- **Prompt Queue**
  - Chat-scoped prompt queuing that keeps the input box active while a response, thinking phase, tool call, or media job is running.
  - Slim pending bar above the composer opening a management sheet to **edit**, **delete**, or **reorder** queued prompts.
  - Automatic dispatch when the active turn completes, and automatic pause on cancellation or error.

- **Integrated Canvas**
  - Full-screen artifact viewer and editor for eligible fenced code blocks and long structured responses, accessible via a compact **Open in Canvas** chip without cluttering chat.
  - **Preview** mode (clean monospace view with line numbers and horizontal scroll for code, or formatted Markdown for prose) and **Edit** mode supporting both LTR code and RTL Arabic text.
  - Local session draft preservation per chat and artifact, **Copy All**, **Share / Save File** via Android's `ACTION_CREATE_DOCUMENT` (no broad storage permissions required), and an in-place bottom refinement bar.

- **Home Screen Widget & Quick-Ask Overlay**
  - Battery-friendly **4×1** horizontally resizable dark home screen widget displaying the passively saved server status (`Ready` / `Offline`) without background polling or wake locks.
  - Translucent floating **Quick-Ask** overlay (`QuickAskActivity`) that launches with zero splash delay over your home screen—supports live streamed replies, RTL/LTR Markdown rendering, follow-up turns, **Copy**, and one-tap **Continue in App** handoff that saves the exchange once into a chat session.
  - Tapping the widget's **Ask Ronova…** bar opens Quick-Ask with the keyboard focused; tapping the **Mic** button auto-starts voice input; tapping the **Ronova** header opens the main app to your latest active conversation.

- **Voice, Audio & Notifications**
  - Server-backed speech-to-text (**STT**) microphone dictation, text-to-speech (**TTS**) playback, and **RoLiVa** live voice mode.
  - Completion alerts for tasks taking longer than **8 seconds**: gentle haptic feedback while the app is in the foreground, and a tap-to-open notification when running in the background.

- **Themes, Organization & Server Controls**
  - Five curated dark theme palettes (**Crimson**, **Obsidian Gold**, **Abyssal Violet**, **Arctic Focus**, and **Pure Monochrome**).
  - Easy switching between saved Local and Remote server URL presets, auto-converting long pasted text (>16 lines) into compact attachment chips while sending full UTF-8 content to the model.
  - Workspaces, Room-backed local chat history, Markdown/HTML chat export, an optional biometric/passcode **Private Vault**, and a floating quick-action arc overlay.

---

## Screenshots

<!-- Drop your captured screenshots into docs/screenshots/ using the exact filenames below. -->

| Main Chat & Streaming | Full-Screen Canvas |
| :---: | :---: |
| ![Main Chat & Streaming](docs/screenshots/chat.png) | ![Full-Screen Canvas Viewer/Editor](docs/screenshots/canvas.png) |

| Prompt Queue | Home Screen Widget & Quick-Ask |
| :---: | :---: |
| ![Prompt Queue Management](docs/screenshots/queue.png) | ![Home Screen Widget & Quick-Ask Overlay](docs/screenshots/quick-ask.png) |

---

## Installation & Setup

### Download APK (Recommended)

1. Open the [**Releases**](https://github.com/ZERIOS000RX0ALISA/Ronova-AI/releases/latest) page.
2. Download the latest signed `.apk` asset to your Android device (Android 7.0 / API 24 or newer).
3. Open the downloaded APK and allow **Install from unknown sources** when prompted by Android.
4. *(Optional)* Add `https://github.com/ZERIOS000RX0ALISA/Ronova-AI` to [**Obtainium**](https://github.com/ImranR98/Obtainium) to track and install new releases automatically.

### Connecting to Your Server

1. Launch **Ronova AI** and open **Settings → Ronova Server & Models** (or follow the connection prompt).
2. Enter your backend URL:
   - **LAN**: e.g., `http://192.168.1.x:<port>`
   - **Tailscale**: e.g., `http://100.x.x.x:<port>`
   - **Remote / Public HTTPS**: e.g., `https://your-server.example.com`
3. You can save and switch quickly between Local and Remote URL presets.
4. If your server requires authentication and responds with HTTP `401`, enter the server password when prompted—it is stored locally per server URL and attached as `Authorization: Bearer <password>` to subsequent requests.

### Building from Source

**Verified Requirements**
- **JDK**: Java 11 or newer (`sourceCompatibility` / `targetCompatibility` = `VERSION_11`)
- **Gradle**: Included via wrapper (`gradle-9.3.1-bin.zip`)
- **Android SDK**: `compileSdk` `36.1`, `targetSdk` `36`, `minSdk` `24`
- **Core Stack**: Kotlin `2.2.10`, Android Gradle Plugin `9.1.1`, Jetpack Compose BOM `2024.09.00`, Room `2.7.0`, OkHttp `4.10.0`, Retrofit `2.12.0`, Moshi `1.15.2`

**Clone & Build**

```bash
git clone https://github.com/ZERIOS000RX0ALISA/Ronova-AI.git
cd Ronova-AI

# Build a debug APK
./gradlew :app:assembleDebug

# Run local JVM / Robolectric unit tests
./gradlew :app:testDebugUnitTest
```

To build a signed **release APK**, configure your keystore via environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD`, key alias `upload`) and run:

```bash
./gradlew :app:assembleRelease
```

---

## Roadmap & Ecosystem

The Ronova ecosystem is expanding beyond Android to the desktop (CLI, TUI, and GUI) via the upcoming **BLACKHOLE** workstation, bringing the same local-first workflow and unified inference stack to larger screens.

---

## License & Non-Commercial Notice

This project is licensed under the [**PolyForm Noncommercial 1.0.0**](./LICENSE) license.

**Plain-English Summary:**
- You are **free to view, use, and modify** this software for **personal, educational, or non-commercial purposes**.
- **Commercial use is strictly prohibited**—including resale, SaaS/hosted offerings, or integration into paid products or services—without prior written permission from the author (**ZERIOS000RX0ALISA**).

---

*Ronova AI is an independent client application and is not officially affiliated with OpenAI, Google, Anthropic, xAI, or any other AI provider.*

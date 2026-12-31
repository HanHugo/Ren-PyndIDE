# Ren'PyndIDE

> A Ren'Py IDE for Android — edit scripts, compile, preview and debug on device, package APKs and use an AI assistant, all on your phone.

This project is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**. See [LICENSE](LICENSE) for the full text.

## Features

### Editor
- Ren'Py syntax handling, syntax highlighting, text selection menu, code blur
- File tree: private / public / custom paths, switch anytime, one-click restore
- Find / replace / go to line; jump to the line from a compile error or log entry
- Layout assistant: visual layout aids
- Atomic saves and auto-sync on external modification; compile and resource caching for faster rebuilds

### Compile, Preview & Debugger
- Game compilation with full progress feedback and mid-run cancellation; compile log capture and error diagnostics
- A separate `:game` process loads the real Ren'Py engine for on-device preview and debugging (arm64 only)
- Preview debugger (Material 3 Expressive floating panel + floating ball): logs, diagnostics, console, screenshot / share; position, size, icon and colors are customizable

### APK Packaging
- One-click RAPT packaging into an Android APK
- SDK download, installation and path configuration; full management of Gradle / build-tools / signing keys
- The signing private key lives in the app's private directory, with its password encrypted via Android Keystore (AES-256-GCM)
- RAPT process-tree supervision (cancel, timeout, concurrency lock); real-time build logs with one-tap copy
- Custom splash screen, icon, app name and version (preset icons are written straight into the project's `res/` before building)

### AI Assistant
- Multi-protocol: OpenAI / Claude / Gemini, with isolated provider profiles
- Model list and balance, streaming output, reasoning separated from the answer
- Built-in Python runtime with 80+ ported renpy-mcp tools; progressive tool loading, automatic context compression, filtering of unavailable device-side tools
- Three tool-permission presets: **Full project** (default, auto-snapshot before changes with one-tap rollback) / **Auto edits** / **Approve all**
- Filesystem tools, LCS diff cards, steer + queue, turn rollback
- ask_user interactive cards with multi-turn dialogue; reasoning / answer dedup, chat history search, Markdown rendering, font size control

### Extensions & Curated Market
- Native Ren'Py extension packages: local `.zip` / single `.rpy` / download URL; static checks before install, automatic backup before overwrite, and disable / uninstall / rollback
- Official curated index repository: [HanHugo/Ren-PyndIDE-extensions](https://github.com/HanHugo/Ren-PyndIDE-extensions), currently listing the **MD3 component library `com.md3.kit`** (pure-Python Material 3 color, icon, widget and screen components)
- See [docs/EXTENSIONS.md](docs/EXTENSIONS.md) (Chinese) and the manifest schema [docs/renpy-ext.schema.json](docs/renpy-ext.schema.json)

### Security & More
- Signing-key cloud vault: GitHub OAuth login, PBKDF2 + AES-256-GCM encrypted backup, private repositories only
- Update checks: deterministic ABI asset selection, SHA-256 and signing-certificate verification
- Multilingual UI: Follow system / Simplified Chinese / Traditional Chinese / English / 日本語 / Русский with instant switching; missing entries fall back to Simplified Chinese; custom translation packs can be imported / exported (see [I18N_GUIDE.md](I18N_GUIDE.md))
- Built-in terminal (Termux emulator)

## Quick Start

1. After installing the APK, follow the first-run wizard to download and install the core SDK (Ren'Py engine + build toolchain).
2. Create a project (choose an engine version) or import an existing Ren'Py project folder / `.zip`.
3. Edit scripts in the editor, tap Compile to produce `.rpyc`, then tap Preview to launch the on-device `:game` process and bring up the floating debugger.
4. On the build page, generate or import a signing key and tap Build to produce an installable APK; install or share it in one tap when done.
5. To add extensions such as MD3, install them from Extensions → Curated & Import using the official index, then recompile once so the `.rpyc` files are regenerated.

> An unsigned `assembleRelease` output cannot be installed directly; see [docs/BUILD.md](docs/BUILD.md) for signing configuration.

## Download

- Latest release: [GitHub Releases](https://github.com/HanHugo/Ren-PyndIDE/releases/latest) — or download [RenPyndIDE.apk](https://github.com/HanHugo/Ren-PyndIDE/releases/latest/download/RenPyndIDE.apk) directly.
- Requires Android 8.0 (API 26) and an **arm64-v8a** device.
- **Signing note (v0.6.1+)**: v0.6.1 introduces a fixed unified signing certificate, which differs from earlier WorkBuddy-built APKs. Uninstall older builds before installing if Android reports a signature conflict. Future v0.6.1+ builds can update in place.

## Documentation

| Document | Contents |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Microkernel architecture, process topology, kernel services, job model (JobCenter), extension contracts |
| [docs/EXTENSIONS.md](docs/EXTENSIONS.md) | Extension guide: manifest fields, directory mapping, static checks, install / uninstall, market `index.json` publishing |
| [docs/renpy-ext.schema.json](docs/renpy-ext.schema.json) | `renpy-ext.json` manifest JSON Schema |
| [docs/BUILD.md](docs/BUILD.md) | Local build and unit test guide |
| [I18N_GUIDE.md](I18N_GUIDE.md) | Multilingual / translation pack mechanism (`t("中文原文")`, pack format) |
| [CHANGELOG.md](CHANGELOG.md) | Changelog |
| [examples/hello-extension](examples/hello-extension) | Minimal installable extension example |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Contributing guide (dev setup, commit conventions, AGPL license requirements) |

## Changelog

Full version history: [CHANGELOG.md](CHANGELOG.md). The current `refactor/microkernel` branch reports version `0.6.0.8` (versionCode 34).

## License

Licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**; see [LICENSE](LICENSE) (Copyright © 2026 HanHugo). You are free to use, modify and distribute this software; if you modify it and make it available to others as a distributed APK or as a network service, AGPL-3.0 requires you to provide the corresponding complete source code and license notices.

Third-party components (Ren'Py engine / SDK, renpy-mcp, CPython, Termux bootstrap and terminal emulator, Shizuku, NeMoWister nvcore, Android SDK build tools, fonts, Live2D model "Yuan", AndroidX, etc.) remain under their own licenses; sources and modifications are documented in [third-party/README.md](third-party/README.md), the full list is in "About → Open-source licenses" inside the app, and the full license texts ship in `assets/licenses/` and can be opened from that page.

## 中文

参见 [README.md](README.md)。
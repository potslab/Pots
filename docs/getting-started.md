# Getting Started

## Installation

### App Stores

- [**App Store**](https://apps.apple.com/us/app/pots-ai/id6758148023) (iOS)
- [**Google Play**](https://play.google.com/store/apps/details?id=com.pusios.pots) (Android)
- [**F-Droid**](https://f-droid.org/en/packages/com.pusios.pots/) (Android)

### Web

Try Pots directly in your browser at [pusi-os.github.io/pots/app](https://pusi-os.github.io/pots/app/).

### Homebrew (macOS)

```bash
brew install --cask pusi-os/tap/pots
```

### AUR (Arch Linux)

```bash
yay -S pots-bin
```

### Winget (Windows)

```bash
winget install pusi-os.Pots
```

### Direct Downloads

| Platform | Format | Download |
|----------|--------|----------|
| Android | APK (arm64) | [pots.guru/apps](https://pots.guru/apps/) |
| Linux | Portable tar.gz (x86_64) | [pots.guru/apps](https://pots.guru/apps/) |
| Linux | DEB (when a release ships one) | [pots.guru/apps](https://pots.guru/apps/) |

The channel carries exactly what the publisher built for that release: the Android APK and the
portable Linux tarball today, plus a DEB whenever one is produced (the publisher accepts `.apk`,
`.deb` and `.tar.gz` only). Other desktops install through the package managers listed above.

## First Steps

1. Launch Pots — you'll see the chat screen with an animated welcome
2. Start chatting immediately using the **Free** tier (no API key needed)
3. For better models, open **Settings** and add a service (e.g. OpenAI, Gemini, DeepSeek)
4. Enter your API key — Pots validates the connection and loads available models automatically
5. Prefer to stay offline? On Android, iOS and desktop, add the **Local Model** service and download an on-device model — see [On-Device Inference](features/on-device-inference.md)

## Adding a Service

1. Open Settings
2. Tap **Add Service** and pick a provider
3. Paste your API key
4. Select a model from the dropdown
5. Drag services to reorder — the first one is your primary, the rest are fallbacks

See [Multi-Service](features/multi-service.md) for the full details on providers and fallback behavior.

## Remote (Desktop)

Pots can drive other Windows, Linux and Android devices on the same local network through
a small **Pots Device Agent** installed with a provisioning package issued by this Pots
installation (macOS is not offered yet). In the Russian UI the section is called **«Пульт»**.

1. Open **Settings → Remote** and pick the operating system of the device to control.
2. Press **Show link and QR code** and open the one-time LAN link (or scan the QR code) on that
   device — it downloads the provisioned package; the README inside explains the two steps to
   start the agent.
3. Press **Find devices on the network**; the device appears in the list with its OS, address,
   privilege level and capabilities, an enable switch and **Forget device**.
4. Switch on the **Remote** master toggle in **Settings → Tools** — it is off by default —
   so the agent may call `device_control_*` and the remote tools of enabled devices.

Only devices provisioned by this Pots installation are visible and accepted. The section is
available in the desktop app today; Android and iOS show an honest "not available yet" note until
the Android agent ships. Details: [Remote](features/device-control.md).

# MariaRay Multiplatform

Full censorship-bypass, proxy discovery, multi-factor node verification, **Freedom Bridge LAN sharing**, and **Serverless Nostr Mesh** suite built with **Kotlin Multiplatform + Compose Multiplatform** across **Android, Windows, Linux, macOS, and iOS**.

## Supported Platforms

| Platform | Module / Project | Tunnel Engine & OS Integration | Package Outputs |
|---|---|---|---|
| **Android** | `:app` | `VpnService` + JNI `hev-socks5-tunnel` + Dual Core (`sing-box` & `Xray-core`) | Split APKs, Universal APK, AAB, Cafe Bazaar `.bin` |
| **Windows** | `:desktopApp` | Subprocess `sing-box` / `xray` + WinINet Registry System Proxy + Freedom Bridge | `.msi` Installer, Portable `.zip` |
| **Linux** | `:desktopApp` | Subprocess `sing-box` / `xray` + GNOME `gsettings` Proxy + Freedom Bridge | `.deb` Package, `.tar.gz` |
| **macOS** | `:desktopApp` | Subprocess `sing-box` / `xray` + `networksetup` System Proxy + Freedom Bridge | `.dmg` Disk Image, `.app.zip` |
| **iOS / iPadOS** | `iosApp/` + `:shared` | SwiftUI + `ComposeUIViewController` + `NEPacketTunnelProvider` + `Shared.xcframework` | Unsigned `.ipa`, `Shared.xcframework` |

## Shared Multiplatform Capabilities (`:shared`)

- **Protocol & Config Parser**: `VLESS` (Reality/Vision/XHTTP/gRPC/WS), `VMess`, `Trojan`, `Shadowsocks`, `ShadowsocksR`, `Hysteria2`, `TUIC`, `WireGuard`, `SSH`, `SOCKS5`, `HTTP`, Clash Meta YAML, and Sing-Box JSON.
- **Content-Verified Multi-Source Discovery**: Searches GitHub, DuckDuckGo, and public Telegram web channels and inspects actual file contents before importing (filters out non-proxy noise repositories).
- **Multi-Factor Proxy Sorter**: Sort by Smart Verified, Ping, Speed, Unlocked Services (`Gemini`, `AI Studio`, `Colab`, `Kaggle`, `ChatGPT`, `YouTube`, `GitHub`, etc.), Recent, or Combined 2-Factor scoring with favorite pinning.
- **Serverless Mesh & Nostr Chat**:
  - Embedded RFC-6455 Nostr relay (`ws://<LAN-IP>:4848`) + UDP multicast LAN discovery (`:4849`) + BIP-340 Schnorr signing & AES-256-GCM Guard rooms (`mray://room?...`).
  - Guard Share menu (Best Single Proxy, All Verified List, Pick One Proxy) + minified collapsible chat bundles.
- **PolyMorph & Anti-DPI Shield**: Configurable TLS SNI micro-split, multi-chunk fragmentation, uTLS fingerprints, and 6-language UI (`EN`, `FA` RTL, `AR` RTL, `RU`, `TR`, `ZH`).

## Local Build Commands

### Android
```bash
./gradlew :app:assembleDebug
```

### Desktop (Windows / Linux / macOS)
```bash
./gradlew :desktopApp:run
# Or package native installers on host OS:
./gradlew :desktopApp:packageDistributionForCurrentOS
```

### iOS Framework & Xcode Project (macOS)
```bash
./gradlew :shared:assembleSharedXCFramework -PenableIos=true
cd iosApp && xcodegen generate
```

## GitHub Actions Workflows

- `.github/workflows/build.yml`: Builds signed split APKs, Google Play & Cafe Bazaar AABs, signed `.bin`, and universal APK (`latest-apk`).
- `.github/workflows/multiplatform.yml`: Builds native Windows (`.msi`/`.zip`), Linux (`.deb`/`.tar.gz`), macOS (`.dmg`/`.app.zip`), and iOS (`.ipa`/`Shared.xcframework`) releases (`latest-multiplatform`).

# Sumrak 2.2.28 — Android ↔ Desktop parity (2025-12-03)

## Versions (aligned this release)

| Product | versionName | versionCode / build |
|---------|-------------|---------------------|
| Android `com.sumrax.app` | **2.2.28** | **758** |
| SumraX PC (`SumraX.App.csproj`) | **2.2.28** | Inno `MyAppVersion` 2.2.28 |

## Automated checks run

- `SumraX/tests` — `dotnet test` (Infrastructure, incl. NPVS header tests)
- `V2rayNG` — `:app:testPlaystoreDebugUnitTest` (NPVS helper + passphrase detection)
- `V2rayNG` — `:app:assemblePlaystoreRelease` + device install smoke (when adb available)
- `SumraX/scripts/build-all-platforms.ps1 -SkipXrayDownload -BuildInstaller -Lite`
- `SumraX/scripts/smoke-test-desktop.ps1` (publish folders + installer payloads)

## Functional parity (OK / partial / gap)

| Area | Android 2.2.28 | SumraX 2.2.28 | Status |
|------|----------------|---------------|--------|
| Core Xray / sing-box | libv2ray AAR | `runtime/xray`, `sing-box`, tun2 | OK |
| VMess/VLESS/Trojan/SS, subs | v2rayNG handlers | `ConfigImportService` | OK |
| crypt1–5 / sumrax:// | native + resolvers | `CryptLinkDecryptor` | OK (crypt5 spot-check) |
| **NPVS v5** AppKey | `NpvsV5Decryptor` + assets | same Gen2 tables | OK on Android; PC Gen2 unwrap **fails in unit host** (known) |
| **NPVS passphrase** | password dialog | `NpvsPasswordWindow` | **OK this release** |
| **NPVT1/NPVTSUB1** | toast unsupported | `Npvt1Unsupported` string | **Gap** (no white-box decoder) |
| MASQUE / custom outbound | 2.2.27+ port | not in PC app | **Gap** |
| Happ routing deeplinks | 2.2.27+ | not in PC | **Gap** |
| Home: power, auto/manual, groups | `jumpjump_home` | `HomeView` + overlay | OK (UX differs) |
| Subscription renewal banner | yes | `SubscriptionRenewalHelper` | OK |
| TUN vs proxy | VPN service + settings | Settings TUN; proxy default | OK (PC TUN Win-only) |
| Updates | Play/GitHub | `GitHubReleaseUpdateService` | OK |

## UI vs mockup (wide desktop)

Target mockup: sidebar **Главная / Серверы / Подписки / Настройки**, two-column **servers table + connection panel**, TUN/Proxy on home, connection timer.

Current SumraX: **narrow ~420px** window, nav **Home / Speed / Security / AI / Settings**, grouped list + `ServerPickerOverlay`. **Not 1:1 with mockup** (see `SumraX/docs/DESKTOP_UI_PARITY.md`).

## Release artifacts

- Android: `V2rayNG/app/build/outputs/apk/playstore/release/`
- PC: `SumraX/dist/SumraX-VPN-Setup-2.2.28*.exe` after Inno build

## Recommended next (out of 2.2.28 scope)

1. NPVT1 white-box decoder (shared tables) or documented export path only
2. Desktop wide home layout per mockup
3. Bump libv2ray AAR for MASQUE on Android + parity port to PC
4. Fix SumraX Gen2 AppKey unwrap in test/CI environment
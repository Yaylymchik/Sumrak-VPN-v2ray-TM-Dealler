# SumraX Desktop — parity with Sumrak APK

## Reference stack

| Layer | Source |
|-------|--------|
| Reference APK | Device screenshots (`ref_apk_main.png` in compare runs) |
| Sumrak phone | `jumpjump_home.xml`, `SumrakPowerButtonView.kt` |
| Reference PC | Optional — `tools/ref-desktop/` |
| SumraX PC | `HomeView.xaml`, `SumrakPowerButton.xaml`, `ServerPickerOverlay.xaml` |

## Screen compare script

```powershell
cd D:\Sumrak\v2rayNG-master\v2rayNG-master
.\scripts\compare-apk-desktop-screen.ps1
```

Output: `compare_ui_desktop_apk_YYYYMMDD_HHMMSS/` + `SCREEN_COMPARE_REPORT.md`.

## Home redesign (2.2.29+ desktop mockup)

- Window **~1160×720** (wide desktop, not mobile strip)
- Sidebar always visible: **Home · Servers · Subscriptions · Settings** (RU: Главная / Серверы / Подписки / Настройки)
- Home: two **glass panels** (`SumrakGlassPanel`) — server table + connection card
- Header: page title + yellow **Add subscription**
- Connection: Smart/Manual, power ring, **Protected** status, TUN/Proxy
- All installers (x64, x86, Lite, Win7) share the same `SumraX.App` UI

## Still different from APK

- Light grouped list on phone vs dark glass desktop layout
- Speed / Security / AI remain in code but not in the main sidebar (Settings / diagnostics)

## Next (optional)

- Grouped server list on home (`rv_config_groups`)
- Screenshot PC picker in compare script
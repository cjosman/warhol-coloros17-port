[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/wasp0001)

# warhol-coloros17-port

Open-source HAL bridges, LSPosed framework hooks, binary patchers, APatch runtime modules, and `super` image tooling for porting **ColorOS 17 Global (`CPH2791_17.0.2.301(EX01)`, Android 17 / SDK 37)** to **Xiaomi 17T Pro (`warhol`, MediaTek Dimensity 9500 / MT6993, Kernel 6.12 GKI)** over stock HyperOS 4 (Android 16 GRF) vendor partitions.

> **No proprietary blobs are included in this repository.** All OPPO/ColorOS system images, Xiaomi vendor libraries, Google GMS packages, and Leica/MiuiCamera APKs are excluded.

---

## Repository Structure

```text
├── apatch-module/warhol_perm_init/   # Permanent APatch runtime module (FOD, AOD, VoLTE, Torch, 4 bridges)
├── bridges/
│   ├── game_touch/                   # ColorOS Game Mode <-> Xiaomi ITouchFeature bridge
│   ├── game_perf/                    # ColorOS Performance Mode <-> Xiaomi UniPerf / MTK perfLockAcq bridge
│   ├── charge_bridge/                # ColorOS Charging Limit & Bypass Charging <-> Xiaomi IMiCharge v2
│   ├── display_bridge/               # ColorOS Color Modes & OSIE Video <-> Xiaomi IDisplayFeature / MIDSPP
│   └── net_bridge/                   # IMiNetAIDLService / minetd safety audit (intentionally read-only)
├── lsposed/WarholPortFix/            # Vector LSPosed module (FOD, Face AIDL v4, Battery/SuperVOOC, Torch Level, Contacts, RTW)
├── patches/
│   ├── camera/                       # Camera ID 6 eviction patch, Torch HAL abort patch, MiuiCamera privapp XML
│   └── wallpaper_fix/                # ColorfulEngine live wallpaper persistence helper
├── tools/super_packer/               # Physical super metadata inspector, sparse extractor, packer, drop_uid
└── scripts/                          # Safe Fastboot flasher & automated post-APatch/LSPosed scope setup
```

---

## Architecture Highlights

1. **Stock `vbmeta` & Hardware Partitions Preserved**
   - `vendor_a`, `odm_a`, `vendor_dlkm_a`, `odm_dlkm_a`, `system_dlkm_a`, `mi_product_a`, `mi_ext_a`, and `vbmeta*` remain untouched stock HyperOS 4 partitions.
   - An `init_boot` `fs_wrap` shim strips AVB flags for `system`/`system_ext` in RAM and disables conflicting HyperOS `/system/*` overlay mounts without touching `vbmeta` flags.
   - `/system/system_ext/etc/init/config/skip_mount.cfg` prevents `fstab.mt6993` from mounting HyperOS `mi_ext` overlays on top of ColorOS 17.
2. **Biometrics & Display**
   - **FOD (Optical + Local HBM):** Ensures `/dev/mi_display/disp_feature -> /dev/disp_feature` (`0666`) exists at `post-fs-data` before `mfp-daemon` starts, plus `WarholPortFix` bridges `IXiaomiFingerprint` `extCmd` states for screen-off and deep-sleep unlock.
   - **AOD:** Mounts patched `FrameworkResOverlay.apk` (`0444`, fixed timestamp `2009-01-01 02:00:00`) over `/vendor/overlay/FrameworkResOverlay/FrameworkResOverlay.apk` for Doze component routing and `config_screenBrightnessDoze`.
   - **Face Unlock:** Hooks `FaceAuthenticationClientExtImpl` so Xiaomi `mifaced` (AIDL v4) uses `authenticateWithContext()`.
3. **Camera & Torch**
   - `patch_cam6.py`: Patches `libcsextimpl.so` (`customIntelligentEviction`) so MockCamera ID 6 does not evict Camera ID 5 after 12MP capture.
   - `torch_patch.py`: Patches `libmtkcam_devicemgr.torch.so` so querying torch power while off returns `ENODEV` instead of aborting the Camera HAL.
   - `FlashlightLevelHook.java`: Scales ColorOS SystemUI's 4-step flashlight slider (`1..4`) to Xiaomi Camera 0's `1..100` hardware torch strength range (`15/40/70/100`).
4. **Native Xiaomi HAL Bridges**
   - `game_touch`, `game_perf`, `charge_bridge`, and `display_bridge` run as lightweight background daemons staged by `warhol_perm_init/service.sh`, translating ColorOS settings/events into native Xiaomi AIDL HAL calls.
   - `BatteryHook.java` installs 14 `system_server` hooks via `WarholPortFix` to fix `notifycode=-1`, eliminate false slow-charging warnings, restore status bar charging state, and report accurate SuperVOOC/wattage/SOH/FCC telemetry.

---

### Downloads
- **ROM Image (`super_coloros_global_301.img`):** `https://pixeldrain.com/u/5q2h6CXR`
  - SHA-256: `801981d83384652d72be095394ffa2ab4c32301b4ea0d68912e0d06a42bd9043`

---

## License
Original code, scripts, and documentation in this repository are released under the **MIT License** (see [LICENSE](LICENSE)). ColorOS is a trademark of OPPO; HyperOS is a trademark of Xiaomi.

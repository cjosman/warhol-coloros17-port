[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/wasp0001)

# warhol-coloros17-port

Open-source HAL bridges, LSPosed framework hooks, binary patchers, APatch runtime modules, and `super` image tooling for porting **ColorOS 17 Global (`CPH2791_17.0.2.301(EX01)`, Android 17 / SDK 37)** to **Xiaomi 17T Pro (`warhol`, MediaTek Dimensity 9500 / MT6993, Kernel 6.12 GKI)** over stock HyperOS 4 (Android 16 GRF) vendor partitions.

> **No proprietary blobs are included in this repository.** All OPPO/ColorOS system images, Xiaomi vendor libraries, Google GMS packages, and Leica/MiuiCamera APKs are excluded.

---

## Repository Structure

```text
├── apatch-module/warhol_perm_init/   # Permanent APatch runtime module (FOD, AOD, VoLTE, Torch, 4 bridges, kernel tuning)
├── bridges/
│   ├── game_touch/                   # Event-driven ITouchFeature bridge (Game Mode, DT2W, SingleTap AOD, Edge, Glove)
│   ├── game_perf/                    # Sustained ColorOS Performance Mode <-> Xiaomi UniPerf / MTK perfLockAcq bridge
│   ├── charge_bridge/                # Event-driven IMiCharge v2 + MT6379 HW Bypass & Charging Limit bridge
│   ├── display_bridge/               # Event-driven IDisplayFeature v2 + mi_thermald thermal sync bridge
│   └── net_bridge/                   # IMiNetAIDLService / minetd safety audit (intentionally read-only)
├── lsposed/WarholPortFix/            # Vector LSPosed module (FOD, Face, Battery, O-Haptics, Dual-ALS, 144Hz, Privacy, Freezer)
├── patches/
│   ├── camera/                       # Camera ID 6 eviction patch, Torch HAL abort patch, MiuiCamera privapp XML
│   └── wallpaper_fix/                # ColorfulEngine / Flux live wallpaper persistence helper
├── tools/super_packer/               # Physical super metadata inspector, sparse extractor, packer, drop_uid
└── scripts/                          # Safe Fastboot flasher & automated post-APatch/LSPosed scope setup
```

---

## Architecture Highlights

1. **Stock `vbmeta` & Hardware Partitions Preserved**
   - `vendor_a`, `odm_a`, `vendor_dlkm_a`, `odm_dlkm_a`, `system_dlkm_a`, `mi_product_a`, `mi_ext_a`, and `vbmeta*` remain untouched stock HyperOS 4 partitions.
   - An `init_boot` `fs_wrap` shim strips AVB flags for `system`/`system_ext` in RAM and disables conflicting HyperOS `/system/*` overlay mounts without touching `vbmeta` flags.
   - `/system/system_ext/etc/init/config/skip_mount.cfg` prevents `fstab.mt6993` from mounting HyperOS `mi_ext` overlays on top of ColorOS 17.
2. **Biometrics, Display & 144 Hz Polish**
   - **FOD (Optical + Local HBM):** Ensures `/dev/mi_display/disp_feature -> /dev/disp_feature` (`0666`) exists at `post-fs-data` before `mfp-daemon` starts. `WarholPortFix` bridges `IXiaomiFingerprint` `extCmd` states (including `CMD_NOTIFY_FOD_LOWBRIGHTNESS_ALLOW_STATE` = `7`) and keeps `PRIORITY_FOD_SHOW` at `warhol`'s native `120 Hz` LHBM rate to eliminate the brief 144 Hz OLED gamma flash during fingerprint scan.
   - **144 Hz + 60 Hz Idle Drop:** Unlocks native `144 Hz` in UI/apps when High refresh rate is selected while unclamping `DisplayModeDirector.setAppRequest` so SurfaceFlinger's idle timer drops static screens down to `60 Hz`.
   - **Dual-ALS & Auto-Brightness:** Bridges ColorOS `SensorDelegate` to Xiaomi's front (`android.sensor.light` / `tcs3720_als`) and rear (`xiaomi.sensor.lux_b` / `sip2326_back`) light sensors plus `BrightnessHook` gamma calibration.
   - **AOD & In-Call Proximity:** Mounts patched `FrameworkResOverlay.apk` (`0444`, fixed timestamp `2009-01-01 02:00:00`) for AOD/Doze, and clears OPPO's colliding `OPLUS_PSENSOR_LIST` so calls use Xiaomi's native `TYPE_PROXIMITY` (`virtual_prx`).
   - **Face Unlock & Privacy Password/App Lock:** Hooks `FaceAuthenticationClientExtImpl` for Xiaomi `mifaced` (AIDL v4) and bridges `CryptoEngManager` in `PrivacyCryptoHook` so Private Safe & App Lock work without OPPO RPMB hardware.
3. **Camera & Torch**
   - `patch_cam6.py`: Patches `libcsextimpl.so` (`customIntelligentEviction`) so MockCamera ID 6 does not evict Camera ID 5 after 12MP capture.
   - `torch_patch.py`: Patches `libmtkcam_devicemgr.torch.so` so querying torch power while off returns `ENODEV` instead of aborting the Camera HAL.
   - `FlashlightLevelHook.java`: Scales ColorOS SystemUI's 4-step flashlight slider (`1..4`) to Xiaomi Camera 0's `1..100` hardware torch strength range (`15/40/70/100`).
4. **Zero-Polling Native Xiaomi HAL Bridges & System-Wide O-Haptics**
   - **`warhol_charge` (`ChargeBridge`):** Kernel `inotify` (`FileObserver`) on `/data/system/users/0/settings_system.xml` + pure local sysfs checks. Bridges ColorOS Charging Limit (50–95%, 2% hysteresis, UI sync), Smart Charging Protection, Cool Charging (`IMiCharge` TX 41), and true MT6379 Hardware Bypass (`primary_chg/bypass_mode`, ~0 mA battery draw while gaming).
   - **`warhol_display` (`DisplayBridge`):** Kernel `inotify` bridge to Xiaomi `IDisplayFeature` v2 (Auto P3, Vivid, Standard, Color Temp `case 23`, True Tone `case 32`, Dark Mode OLED `case 38`, OSIE Video `case 27`, Video Super Resolution `case 67`) + feeds real panel screen state & balance mode to Xiaomi `mi_thermald`.
   - **`warhol_touch` (`GameTouch` + `libgame.so`):** Event-driven `inotify` bridge to Xiaomi `ITouchFeature` (Game Mode + GameTurbo `10001/10003/10004`, Double-Tap to Wake `mode 14`, Single-Tap AOD `mode 34`, Edge Mistouch Prevention `mode 7`, Glove Mode `mode 40`) with a hard C++ guard that never touches FOD (`mode 10`).
   - **`warhol_perf` (`GamePerf`):** Sustained MediaTek `perfLockAcq` boost via Xiaomi UniPerf HAL.
   - **System-Wide `aw86927` O-Haptics & Battery Hooks:** `SystemPolishHook` routes `OplusVibratorManager` directly to Xiaomi's native `android.hardware.vibrator.IVibrator/default` HAL and remaps ColorOS (`300..320`) + Gboard (`9`) haptic constants. `BatteryHook` installs 32 `OplusBatteryServiceFeature` hooks (charging limit/bypass/wireless/reverse-wireless/SOH/FCC/SuperVOOC).
5. **Battery Life, Fluidity & Kernel Cleanup**
   - Unlocks Android 17's native cgroup v2 `CachedAppOptimizer` app freezer on the stock Xiaomi kernel (`CachedAppOptimizerExtImpl.checkFreezeProc`).
   - Disables broken Xiaomi `millet_binder_switch` in `warhol_perm_init/service.sh`, applies UI fluidity uclamp/VM tuning (`latency_sensitive=1`, `page-cluster=0`, `swappiness=40`), and silences missing OPPO vendor HAL logcat spam (`HidlDisplayPanelFeature`, biometric `HealthMonitor`, `OplusVibratorManager`, `ProjectManager`, `PerformanceManager`, `AudioxService`, `OBrain`, `Athena`, `OplusWalletObserver`).

---

### Downloads
- **ROM Image (`super_coloros_global_301.img`):** `https://pixeldrain.com/u/5q2h6CXR`
  - SHA-256: `801981d83384652d72be095394ffa2ab4c32301b4ea0d68912e0d06a42bd9043`

---

### Downloads
- **ROM Image (`super_coloros_global_301.img`):** `https://pixeldrain.com/u/5q2h6CXR`
  - SHA-256: `801981d83384652d72be095394ffa2ab4c32301b4ea0d68912e0d06a42bd9043`
- **End-User Flash & Setup Kit / Updates:** [GitHub Releases (v1.1.0)](https://github.com/cjosman/warhol-coloros17-port/releases/latest)

---

## License
Original code, scripts, and documentation in this repository are released under the **MIT License** (see [LICENSE](LICENSE)). ColorOS is a trademark of OPPO; HyperOS is a trademark of Xiaomi.

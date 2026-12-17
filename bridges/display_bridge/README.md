# ColorOS Ekran Ayarları → Xiaomi IDisplayFeature v2 · Warhol DSU 301

ColorOS Ekran Renk Modu (`oplus_customize_color_mode`), Renk Sıcaklığı (`oplus_customize_display_level`) ve Video Renk Güçlendirme / OSIE (`osie_video_display_switch`) ayarlarını doğrudan Xiaomi `vendor.xiaomi.hardware.displayfeature_aidl.IDisplayFeature/default` (v2) ve MediaTek DSPP 3D-LUT donanımına köprüler.

## Doğrulanan Donanım Eşlemeleri (`displayfeature.default.so` + `MIDSPP`)

| ColorOS Ayarı | Xiaomi `IDisplayFeature.setFeature` | Donanım 3D-LUT (`MIDSPP`) |
|---|---|---|
| Standard / Soft / Cinema / sRGB (`10, 1, 3, 20`) | `case 2, mode 2` (`HandleStandard`) | `mode:4 ppMode:257`, `C3D_LUT 31` |
| Natural / Adaptive / P3 (`11, 0, 2, 21`) | `case 0, mode 1/2/3` (`HandleACNormal`) | `mode:42 ppMode:258`, `C3D_LUT 32` |
| Vivid / Colorful (`12, 4, 6`) | `case 1, mode 2` (`HandleIncreasedContrast`) | `mode:2 ppMode:256`, `C3D_LUT 19` |
| OSIE Video Renk Güçlendirme (`1/0`) | `case 27, mode 1/0` (`HandleVideoMode`) | `C3D_LUT 4` / kapatınca renk modu geri yüklenir |

Notlar:
- `warhol` paneli (`dsi_p12u_42_02_0a_dsc_cmd`) `HandleDCBacklight` (case 20) desteklemez (`Not support DCBacklight`); panel sürücüsü yerel karartma kullanır.
- Göz Konforu (`oplus_customize_eye_protect_enable`) ColorOS SurfaceFlinger renk matrisiyle zaten çalıştığından çift sararma olmaması için donanım EyeCare katmanı eklenmedi.

## Kontrol

```powershell
./display_bridge/control.ps1 info
./display_bridge/control.ps1 test
./display_bridge/control.ps1 start
./display_bridge/control.ps1 status
./display_bridge/control.ps1 stop
```

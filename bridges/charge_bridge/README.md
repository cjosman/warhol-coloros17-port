# Warhol · ColorOS Pil Koruma & Bypass Şarj → Xiaomi `IMiCharge` v2

Yalnızca bu DSU oturumu için `/data/local/tmp/whcharge` altında çalışır. Sistem dosyaları ve kamera yamaları değiştirilmez.

## Eşlemeler
- **ColorOS Şarj Sınırı (`Settings.System.charge_protection_current_state = 1` + `regular_charge_protection_open_power_level`)** → Pil seviyesi belirlenen limite (örn. %80 / %90) ulaştığında Xiaomi `IMiCharge` v2 `setInputSuspendState("1")` çağrılır; `%limit - 2` altına inince veya şarj çıkarılınca ya da ayar kapatılınca `"0"` ile geri alınır.
- **ColorOS Oyun Bypass Şarjı (`Settings.System.bypass_charge_state = 1`)** → USB takılıyken ve pil >= %20 güvenlik eşiğindeyken `IMiCharge.setInputSuspendState("1")` ile pil ısıtmadan doğrudan USB'den beslenir; kapatılınca veya süreç sonlanınca otomatik `"0"`'a döner.
- Sahiplik takibi (`state/owned`) ve `trap` geri alması sayesinde süreç sonlandığında şarj askıda bırakılmaz.

## Canlı Donanım Testi (15 Aralık 2026)
- `IMiCharge_ver=2`, `capacity=16`, `charge_full=6596000`, `cycle_count=88`, `soh=97`, `usb_v=4799`, `usb_i=480`
- `before: hal=0 sysfs=0` → `after_on: ok=true hal=1 sysfs=1` → `after_off: ok=true hal=0 sysfs=0`

## Kontrol
```powershell
./charge_bridge/control.ps1 status
./charge_bridge/control.ps1 info
./charge_bridge/control.ps1 stop
./charge_bridge/control.ps1 start
```

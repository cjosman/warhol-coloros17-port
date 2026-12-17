# WarholPortFix Pil Sağlığı, Durum Çubuğu Şarj İkonu ve Hızlı Şarj Kancaları (`BatteryHook`)

`com.warhol.portfix.BatteryHook`, `WarholPortFix.apk` içine ikinci giriş noktası (`assets/xposed_init`) olarak eklendi; mevcut 8 sistem kancasına (`HookEntry`) dokunulmadı.

## Çözülen Kök Nedenler
1. **Durum çubuğu / Ayarlar şarj göstergesi görünmemesi**: `OplusBatteryServiceFeature.getPsyBatteryNotify()` `ICharger` yokken `-1` (`0xFFFFFFFF`) döndürdüğü için `OplusAddBatteryStatus.refreshChargingDerivedState()` içindeki `(notifyCode & 0x2) || (notifyCode & 0x20)` hata kontrolü tetiklenip `mCharging = false` yapıyordu.
2. **"Şarj işlemi yavaş" (`standardChargeTAG`) uyarısı**: `OplusPowerUI` aynı `notifycode = -1` değerinde bit 30'u (`(notifycode >> 30) & 1 == 1`) "Unofficial charger detected" olarak değerlendirip uyarı bildirimi açıyordu.
3. **Hızlı Şarj / SuperVOOC / Watt / Pil Sağlığı**: `getChgConfig(0/1/4/6/24)`, `getFastCharge()`, `getBattPPSChgIng()`, `getBattPPSChgPower()`, `getUIsohValue()`, `getPsyBatteryFcc()`, `getPsyBatteryRm()` ve `OplusBatteryService.mChargerVoltage` doğrudan Xiaomi BMS/USB/Charge-Pump (`cp_master`) sysfs düğümlerinden besleniyor.

Tüm kancalar Vector LSPosed ile uyumlu `XposedBridge.hookAllMethods` ile kurulur.

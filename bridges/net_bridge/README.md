# Xiaomi Ağ Servisleri (IMiNetAIDLService / IMiwillAIDLService) İncelemesi · Warhol DSU 301

## Durum
- `vendor.xiaomi.aidl.minet.IMiNetAIDLService/default` (v1, PID 1992) ve `vendor.xiaomi.aidl.miwill.IMiwillAIDLService/default` (v1, PID 1995) canlı ve yanıt veriyor.
- Kernel modülleri yüklü: `minet`, `miwill`, `sla`, `mibbr`; `/dev/socket/minetd` mevcut; `miw_oem0` arayüzü `DOWN`, `vendor.minetd.enabled=0`.

## Neden Yazma Köprüsü Eklenmedi?
- `minetd` ikilisinin statik incelemesinde (`iptables-wrapper-1.0 -t mangle -N qcom_MIW_wapper`, `POSTROUTING -o miw_oem0 -j MASQUERADE`, `ip rule add fwmark ... table 60`) servisin Xiaomi'nin çift-Wi-Fi (`MiWill` / `miw_oem0`) yönlendirme tablosuna ve `com.qti.slaservice` / bulut beyaz listesine bağlı çalıştığı doğrulandı.
- ColorOS tarafında 5G NR_SA, VoNR, Wi-Fi 7 (`wlan_drv_gen4m_6993_6653`) ve çift kanal ağ hızlandırma zaten yerel ve sorunsuz çalışıyor.
- `miw_oem0` / `table 60` kurallarına müdahale etmek mevcut Wi-Fi/5G yönlendirmesini bozma riski taşıdığından `IMiNetAIDLService` ve `IMiwillAIDLService` bilinçli olarak salt okunur bırakıldı (`Warhol Live` tarafından okunabilir).

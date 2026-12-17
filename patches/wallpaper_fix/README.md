# ColorOS DSU duvar kâğıdı kontrolü

16 Aralık 2026. ColorfulEngine paketi debloat sonrasında kullanıcı 0 için devre dışıydı. Temalar görseli kaydediyor ancak ColorfulEngine CwpAidlService çağrısı başarısız oluyordu. Android bu sırada varsayılan Changjiang1VideoWallpaper bileşenine bağlıydı.

Çalışan DSU'da pm enable --user 0 com.heytap.colorfulengine çalıştırıldı. Temalar (com.oplus.wallpapers) durdurulup Duvar Kâğıdı ayarından tekrar açıldı. Yeniden uygulamada wallpaper_info.xml id=8 ve component=com.heytap.colorfulengine/.wallpaper.service.ColorfulWallpaperService kaydetti. WallpaperManagerService aynı motoru ana ekran ve kilit ekranı için bağladı. Kalıcı ROM ve debloat profilinde ColorfulEngine paketini etkin bırakın. OmegaRippleWallpaperService bileşeninin ayrı devre dışı durumu korundu.

DSU denetiminde dört köprü çalışıyordu. İki kamera kütüphanesinin özetleri devir kaydıyla eşleşti. Telefonda kurulu WarholPortFix, C:\coloros_port\cph2791_work\WarholPortFix.apk ile eşleşti. WebView sağlayıcısı geçerli ve hazır görünüyordu.

Kalıcı ROM öncesi açık maddeler

- Açılış kaydında bir kamera HAL fener hatası görüldü. HAL sonradan çalışıyordu. Kilit açılmadan önce ve sonra feneri sınayın.
- Kişiler açılışta kilitli kullanıcı depolamasına erişirken hata verdi. Normal kullanım ayrıca sınanmalı.
- OPPO OTA beklediği update_engine servisini bulamıyor. Port için OPPO OTA güncelleme yolu hazır değil.
- SELinux Permissive ve ADB root. Günlük kullanım yapılandırması için gözden geçirilmeli.
- Kalıcı super imajı, geri dönüş ve açılış sonrası testler ayrı aşamadır.

## Yeniden başlatma ve düzeltme

İlk yeniden başlatmada ColorfulEngine etkin ve tema verisinin SHA-256 değeri aynı kaldı. WallpaperManagerService açılışta ComponentInfo{/} kaydetti ve varsayılan videoya geçti. UID 1000 ile IWallpaperManager üzerinden ColorfulWallpaperService yeniden bağlandığında eski tema verisi kullanıldı.

DSU modülü warhol_wallpaper, açılışın erken aşamasında seçilen ColorfulEngine bileşeninin kimliğini ve temanın özetini kaydeder. İlk kilit açılışında yalnız aynı kimlik varsayılan videoya düşmüşse ve tema özeti değişmemişse kayıtlı bileşeni yeniden bağlar. Ayrı kilit ekranı kaydı varsa işlem yapmaz. XML ya da görsel dosyalarını doğrudan değiştirmez. Kalıcı ROM için açılış koşulu ayrıca uyarlanmalıdır.

Modülü kapatmak için /data/adb/modules/warhol_wallpaper/disable işaretçisi kullanılabilir.

İkinci yeniden başlatma doğrulandı. 11:15:35 modül id=9 kaydını buldu, 11:15:36 WallpaperManager varsayılanı ayırıp ColorfulWallpaperService motorunu bağladı. Kullanıcı fotoğrafın geri geldiğini doğruladı. Dört köprü yine başladı. Fener, Kişiler ve OTA sorunları açılış kaydında tekrar görüldü.

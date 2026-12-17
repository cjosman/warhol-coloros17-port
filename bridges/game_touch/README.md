# Warhol · ColorOS oyun modu ve Xiaomi dokunmatik

Yalnız bu DSU oturumu için. Sistem dosyaları, kamera modülü ve oyun listesi değiştirilmez. Yeniden başlatmada otomatik yüklenmez.

ColorOS GameManagerServiceExtImpl, Settings.Global debug_gamemode_value alanına 1 veya 0 yazar. Xiaomi ITouchFeature sabiti TOUCH_GAME_MODE = 0. Panel 0 için sınırlar 0 ve 1 olarak doğrulandı. libtouchfeatureutils.so üzerinden yalnız panel 0, mod 0 değişir. Getirilen kitaplıklar /data/local/tmp/whgame içinde. Warhol Live paneli ayrı bir okuyucudur.

Ekran açıkken yaklaşık 2 saniyede bir okuma yapılır. Ekran kapalıyken güç durumu kontrol edilir. Başlangıçta açık bulunan mod sahiplenilmez. Kapalıyken açıldıysa state/owned kaydı yazılır. Normal çıkışta ve ekran kapatıldığında geri alınır. Üst süreç alt sürecin beklenmedik çıkışında geri alma dener. Her iki sürecin zorla öldürülmesi halinde bu güvence yoktur.

PowerShell komutları proje kökünden çalıştırılır.

    ./game_touch/control.ps1 status
    ./game_touch/control.ps1 stop
    ./game_touch/control.ps1 start

test.txt dosyası yapay giriş ve çıkışla yapılan ayrı donanım testini içerir. ColorOS ayarına bu testte yazılmadı. Sistem süreçlerinde kanca kurulmaz. Yalnızca bu derlemeye ait ARM64 kitaplıkları ve DSU ile sınandı.

## Block Blast canlı doğrulaması

com.block.juggle için ilk denemede sürücünün geç güncellenmesi nedeniyle anlık okuma 0 gösterdi. Geri bildirim kontrolü 80 ms arayla üç ardışık eşleşme isteyecek şekilde düzeltildi. Güncel sürüm oyunun içinde başlatıldı, ardından iki yeni giriş gözlendi. Üç etkinleştirme ve üç geri alma doğrulandı. Son durumda ColorOS 0, Xiaomi 0. [Giriş kaydı](blockblast.txt) ve [son kayıt](blockblast-end.txt).

Mevcut DSU'da yeniden başlatmak için control.ps1 start kullanılır. install.ps1 yalnız boş kurulum dizini için hazırlanmıştır ve mevcut bağlantı silinmeden ayrıca sınanmamıştır. Ekran kapanması için kodda geri alma vardır, oyun açıkken kilit testi yapılmadı.

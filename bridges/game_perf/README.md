# ColorOS oyun profili → Xiaomi UniPerf · Warhol DSU 301

ColorOS'ta Block Blast için Normal (0), Low (1), High (2) sırası oyun paneli ve COSA kayıtlarında doğrulandı. İlk denemede UniPerf istemcisi 1 döndürdü fakat servis PlatData bulamadı. Stok HyperOS'taki ro.mi.os.soc.vendor=mtk değerinin eksik olduğu saptandı. DSU oturumunda eklendi ve yalnız uniperf_halservice yeniden başlatıldı. Bu özellik sistem genelinde görünür. Telefonda kalıcı dosya değiştirilmedi.

## Etki sınırı

- Performans seçildiğinde veya bu profilde bir oyun başlatıldığında tek bir 0x1081 / tür 4 isteği gönderilir. ODM eşlemesi MTK 54, azami 5000 ms. Aynı istek 30 saniye içinde tekrarlanmaz. Bu bir oyun açılış desteğidir. Sürekli CPU/GPU hızlandırması yoktur.
- Normal, pil tasarrufu ve bilinmeyen profillerde bu bağlantının desteği bırakılır. Normal ve pil tasarrufu arasındaki ek farklar ColorOS'a aittir. Uygulama frekans, voltaj veya termal sınır yazmaz.
- COSA profil olayları yalnız com.oplus.cosa UID ve HyperGraphicFeature etiketiyle süzülür. Logcat okuyucusu root, Java istemcisi shell UID ile çalışır. ColorOS kayıt formatı değişirse yeni istek gönderilmeyebilir.
- Çalışan oyun ve paket doğrulanır. Düşük güç modu, %10 altı pil, 10–39 °C aralığı dışında pil sıcaklığı için isteği atlayan yerel koşullar vardır. Bu eşikler test tercihleridir.
- Yeniden başlatmada otomatik yüklenmez. Çalışan dokunmatik servisi bağımsızdır.

## Kanıt ve sınırlamalar

19:25:46.082 MediaTek perfLockAcq, hdl 5875, hint 54. Aynı numara 19:25:46.531'de bırakıldı. Tam 5 saniyelik çalışma ya da FPS artışı doğrulanmadı. Sonrasında oturum sonu temizliği eklendi ve istemci yeniden başlatıldı. [Servis kaydı](live.txt)

Block Blast'ın reklam iş parçacığında 19:25:45.373'te WebViewDelegate.getPackageId hatası görüldü. Bağlantı durdurulup özellik kaldırıldığında 19:27:05.364'te tekrarlandı. Oyun verisi ve WebView paketi değiştirilmedi. Son doğrulanan kayıtlı oyun tercihi 2.

## Kontrol

PowerShell ile proje kökünden

    ./game_perf/control.ps1 status
    ./game_perf/control.ps1 stop
    ./game_perf/control.ps1 start

Tam geri alma için oyun kapalıyken önce stop, ardından

    adb shell "su -c 'sh /data/local/tmp/whperf/platform.sh undo'"

Platform değişikliğinin geri alınması bu DSU oturumunda test edildi. Yeniden etkinleştirmek için oyun kapalıyken platform.sh apply ve sonra control.ps1 start kullanılır.

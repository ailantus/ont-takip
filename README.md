# ONT TAKİP — Web Sürümü 📍

Doodle (karalama) tarzı harita üzerinde canlı konum takibi; Android uygulamasıyla **aynı özellikleri**
tarayıcıda sunar ve **aynı oda koduyla telefonlarla karşılıklı** çalışır.

**Canlı site:** https://ailantus.github.io/ont-takip/

## Özellikler

- 🗺 **Canlı harita takibi** (Leaflet + OpenStreetMap): kesikli kırmızı doodle rotası,
  başlangıç/bitiş pinleri, mesafe–süre–hız–ortalama hız istatistikleri
- ▶ **Başlat / Duraklat / Devam Et / Bitir**, 👣 adım sayacı (cihaz hareket sensörü)
- 📜 **Geçmiş:** kayıtlar veritabanında (MySQL) kalıcı saklanır; cihaz silinse bile geri yüklenir; rota önizlemesi, özet, haritada gösterme, silme
- 📤 **Paylaşım:** anlık konum ve rota, diğer uygulamalarla (WhatsApp vb.) paylaşılabilir; uygulama (APK) paylaşımı da vardır
- 👥 **Arkadaşlar:** oda koduyla konum paylaşımı; herkes birbirini haritada renkli pinlerle görür.
  Eklenen kişiler kalıcıdır (silme yalnızca "Kaldır" onayıyla olur)
- 💬 **Kişi bazlı mesajlaşma:** karta dokununca o kişiyle sohbet açılır; okunmamış sayısı kişi bazında,
  sekme/sekme rozeti ve tarayıcı bildirimi (ses + titreme) ile gelir

## Android ile birlikte çalışma

Web ve Android uygulaması aynı protokolü kullanır (`ntfy.sh` üzerinde `onttakip-<oda kodu>` konusu):
telefondaki oda kodunu web'de girerseniz konumlarınız karşılıklı görünür ve mesajlaşabilirsiniz.

> Konum paylaşımı için tarayıcınızın konum iznini vermesi gerekir. Kodu bilen herkes odaya girebilir — kodu gizli tutun.

## InfinityFree sürümü (kullanıcı bilgileri sunucuda)

Hesap sistemi (kayıt/giriş, profil, kişisel kod, eklediğim kodlar, adım geçmişi, sohbet yedeği)
InfinityFree'deki PHP + MySQL backend'inde saklanır. Canlı konum/mesajlaşma yine ntfy çift
kanallarıyla anlık çalışır; backend kalıcı veriler içindir.

Kurulum özeti (ayrıntılar: `INFINITYFREE-KURULUM.md`):

1. infinityfree.com'da ücretsiz hesap + hosting hesabı oluşturun, bir alt alan adı seçin.
2. Kontrol panelinden **MySQL Databases** ile veritabanı oluşturun (bilgileri not edin).
3. `index.html` dosyasını ve `api/` klasörünü hosting'in `htdocs` bölümüne yükleyin
   (FTP veya dosya yöneticisi).
4. `api/config.example.php`'yi `api/config.php` olarak kopyalayıp veritabanı bilgileriyle doldurun
   (`config.php` GitHub'a yüklenmez).
5. Siteyi açıp sağ üstteki **👤 Giriş** → "Kayıt ol" ile hesap oluşturun. Tablolar ilk API
   çağrısında otomatik oluşur (isterseniz `api/schema.sql`'i phpMyAdmin'den de içe aktarabilirsiniz).

GitHub Pages (statik) sürümünde API bulunamazsa site otomatik **yerel modda** çalışır.

## Geliştirme

Tek dosyalık site (`index.html`): build adımı yoktur.

```bash
python3 -m http.server 8000   # yerelde açmak için (konum için HTTPS önerilir)
```

GitHub Pages: repo kökü `main` dalından yayımlanır.

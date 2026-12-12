# ONT TAKİP — Web Sürümü 📍

Doodle (karalama) tarzı harita üzerinde canlı konum takibi; Android uygulamasıyla **aynı özellikleri**
tarayıcıda sunar ve **aynı oda koduyla telefonlarla karşılıklı** çalışır.

**Canlı site:** https://ailantus.github.io/ont-takip/

## Özellikler

- 🗺 **Canlı harita takibi** (Leaflet + OpenStreetMap): kesikli kırmızı doodle rotası,
  başlangıç/bitiş pinleri, mesafe–süre–hız–ortalama hız istatistikleri
- ▶ **Başlat / Duraklat / Devam Et / Bitir**, 👣 adım sayacı (cihaz hareket sensörü)
- 📜 **Geçmiş:** kayıtlar tarayıcıda saklanır; rota önizlemesi, toplam özet, haritada gösterme, silme
- ✉ **Gmail ile paylaşım:** anlık konum ve rota kayıtları (harita bağlantılarıyla) e-posta olarak gönderilir
- 👥 **Arkadaşlar:** oda koduyla konum paylaşımı; herkes birbirini haritada renkli pinlerle görür.
  Eklenen kişiler kalıcıdır (silme yalnızca "Kaldır" onayıyla olur)
- 💬 **Kişi bazlı mesajlaşma:** karta dokununca o kişiyle sohbet açılır; okunmamış sayısı kişi bazında,
  sekme/sekme rozeti ve tarayıcı bildirimi (ses + titreme) ile gelir

## Android ile birlikte çalışma

Web ve Android uygulaması aynı protokolü kullanır (`ntfy.sh` üzerinde `onttakip-<oda kodu>` konusu):
telefondaki oda kodunu web'de girerseniz konumlarınız karşılıklı görünür ve mesajlaşabilirsiniz.

> Konum paylaşımı için tarayıcınızın konum iznini vermesi gerekir. Kodu bilen herkes odaya girebilir — kodu gizli tutun.

## Geliştirme

Tek dosyalık site (`index.html`): build adımı yoktur.

```bash
python3 -m http.server 8000   # yerelde açmak için (konum için HTTPS önerilir)
```

GitHub Pages: repo kökü `main` dalından yayımlanır.

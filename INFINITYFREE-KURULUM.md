# InfinityFree Kurulumu (adım adım)

Bu klasördeki site + `api/` backend'i InfinityFree'de çalışacak şekilde hazırdır.

## 1. Hesap ve hosting oluşturun
1. https://www.infinityfree.com adresinde ücretsiz üyelik oluşturun (e-posta doğrulaması gerekir).
2. Panelden **Create Account** ile bir hosting hesabı ve alt alan adı seçin
   (ör. `onttakip.infinityfreeapp.com`).

## 2. MySQL veritabanı oluşturun
1. Kontrol paneli → **MySQL Databases** → yeni veritabanı oluşturun
   (ör. ad: `ontakip`).
2. Gösterilen bilgileri not edin: veritabanı adı, kullanıcı adı, şifre, **MySQL host**
   (ör. `sql205.infinityfree.com`).

## 3. Dosyaları yükleyin
Dosya Yöneticisi (veya FTP istemcisi) ile `htdocs` klasörüne şunları yükleyin:

```
htdocs/
├── index.html
└── api/
    ├── api.php
    ├── schema.sql        (isteğe bağlı, bilgi amaçlı)
    └── config.php        (aşağıdaki adımda oluşturulur)
```

## 4. config.php oluşturun
`api/config.example.php` dosyasını `api/config.php` olarak kopyalayın ve içini
2. adımdaki MySQL bilgileriyle doldurun:

```php
<?php
return [
    'dsn'  => 'mysql:host=sqlXXX.infinityfree.com;dbname=if0_XXXXXX_ontakip;charset=utf8mb4',
    'user' => 'if0_XXXXXX',
    'pass' => 'VERITABANI_SIFRENIZ',
];
```

> `config.php` şifre içerdiğinden GitHub deposuna **yüklenmez** (`.gitignore`'da vardır).
> Yüklerken yalnızca `htdocs/api/config.php` olarak sunucuda bırakın.

## 5. (İsteğe bağlı) Şemayı içe aktarın
Tablolar ilk API çağrısında otomatik oluşur. Dilerseniz phpMyAdmin → SQL sekmesinden
`api/schema.sql` içeriğini çalıştırabilirsiniz.

## 6. Test edin
1. `https://SIZINALANALANADINIZ.infinityfreeapp.com` adresini açın.
2. Sağ üstteki **👤 Giriş** → "Hesabın yok mu? Kayıt ol" ile hesap oluşturun.
3. Kayıt başarılıysa kodunuz otomatik atanır; adım geçmişiniz, eklediğiniz kodlar ve
   sohbet yedeğiniz sunucuda saklanır (durum: **☁️ Hesabım**).

## Notlar
- Canlı konum ve mesajlaşma `ntfy.sh` çift kanallarıyla anlık çalışır; InfinityFree yalnızca
  hesap/profil/kod/adım/sohbet kayıtlarını saklar. Bu sayede ücretsiz planda bile hızlıdır.
- GitHub Pages sürümü (https://ailantus.github.io/ont-takip/) API bulamazsa otomatik
  yerel modda çalışmaya devam eder.
- InfinityFree ücretsiz planında günlük/hesap limitleri olabilir; yoğun kullanımda
  "Hesabım" ekranındaki durum mesajına bakın.

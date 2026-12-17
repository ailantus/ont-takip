<?php
// ONT TAKİP — InfinityFree (PHP + MySQL) backend API
// Tek dosyalık API: ?action=register|login|me|profile|regenerate_code|friends_add|friends_remove|steps_sync|messages_save|messages_get|leaderboard|ping
// Yapılandırma: aynı klasördeki config.php (bkz. config.example.php) veya ONT_DB_DSN / ONT_DB_USER / ONT_DB_PASS ortam değişkenleri.

$origin = $_SERVER['HTTP_ORIGIN'] ?? '';
if ($origin !== '') {
    header("Access-Control-Allow-Origin: $origin");
    header("Access-Control-Allow-Credentials: true");
    header("Vary: Origin");
} else {
    header("Access-Control-Allow-Origin: *");
}
header("Access-Control-Allow-Methods: GET, POST, OPTIONS");
header("Access-Control-Allow-Headers: Content-Type, Authorization");
if (($_SERVER['REQUEST_METHOD'] ?? '') === 'OPTIONS') { http_response_code(204); exit; }
header("Content-Type: application/json; charset=utf-8");

function bodyJson() {
    $raw = file_get_contents('php://input');
    if ($raw) {
        $d = json_decode($raw, true);
        if (is_array($d)) return $d;
    }
    return is_array($_POST) ? $_POST : [];
}
function out($data, $code = 200) {
    http_response_code($code);
    echo json_encode($data, JSON_UNESCAPED_UNICODE);
    exit;
}
function err($msg, $code = 400) { out(['ok' => false, 'error' => $msg], $code); }

function dbConfig() {
    $dsn = getenv('ONT_DB_DSN');
    if ($dsn) {
        return [$dsn, getenv('ONT_DB_USER') ?: '', getenv('ONT_DB_PASS') ?: ''];
    }
    $file = __DIR__ . '/config.php';
    if (is_file($file)) {
        $c = require $file;
        return [$c['dsn'], $c['user'], $c['pass']];
    }
    err('Sunucu yapılandırması eksik (config.php bulunamadı)', 500);
}

function db() {
    static $pdo = null;
    if ($pdo) return $pdo;
    [$dsn, $user, $pass] = dbConfig();
    $pdo = new PDO($dsn, $user, $pass, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
    ]);
    // Türkçe karakterler (çşğüöıİ) için bağlantı karakter seti
    if ($pdo->getAttribute(PDO::ATTR_DRIVER_NAME) === 'mysql') {
        try { $pdo->exec("SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci"); } catch (Exception $e) { /* yok say */ }
    }
    initSchema($pdo);
    return $pdo;
}

function initSchema($pdo) {
    $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
    $id = ($driver === 'mysql')
        ? 'INT NOT NULL AUTO_INCREMENT PRIMARY KEY'
        : 'INTEGER PRIMARY KEY AUTOINCREMENT';
    $int = ($driver === 'mysql') ? 'INT' : 'INTEGER';
    $pdo->exec("CREATE TABLE IF NOT EXISTS users (
        id $id,
        email VARCHAR(191) NOT NULL UNIQUE,
        pass_hash VARCHAR(255) NOT NULL,
        name VARCHAR(100) NOT NULL DEFAULT '',
        my_code VARCHAR(32) NOT NULL UNIQUE,
        api_token VARCHAR(64) NOT NULL DEFAULT '',
        created_at INTEGER NOT NULL DEFAULT 0
    )");
    $pdo->exec("CREATE TABLE IF NOT EXISTS friendships (
        id $id,
        user_id $int NOT NULL,
        code VARCHAR(32) NOT NULL,
        CONSTRAINT uq_friendship UNIQUE (user_id, code)
    )");
    $pdo->exec("CREATE TABLE IF NOT EXISTS step_daily (
        user_id $int NOT NULL,
        day VARCHAR(10) NOT NULL,
        steps INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (user_id, day)
    )");
    $pdo->exec("CREATE TABLE IF NOT EXISTS messages (
        id $id,
        from_user $int NULL,
        to_user $int NULL,
        from_code VARCHAR(32) NOT NULL DEFAULT '',
        to_code VARCHAR(32) NOT NULL DEFAULT '',
        sender_name VARCHAR(100) NOT NULL DEFAULT '',
        text TEXT NOT NULL,
        ts BIGINT NOT NULL DEFAULT 0,
        kind VARCHAR(20) NOT NULL DEFAULT 'chat',
        device_id VARCHAR(64) NOT NULL DEFAULT ''
    )");
    // Eski kurulumlarda kind/device_id sütunu yoksa ekle
    try { $pdo->exec("ALTER TABLE messages ADD COLUMN kind VARCHAR(20) NOT NULL DEFAULT 'chat'"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE messages ADD COLUMN device_id VARCHAR(64) NOT NULL DEFAULT ''"); } catch (Exception $e) { /* zaten var */ }
    $pdo->exec("CREATE TABLE IF NOT EXISTS locations (
        code VARCHAR(32) PRIMARY KEY,
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        name VARCHAR(100) NOT NULL DEFAULT '',
        lat REAL NOT NULL DEFAULT 0,
        lon REAL NOT NULL DEFAULT 0,
        acc REAL NOT NULL DEFAULT -1,
        tracking INTEGER NOT NULL DEFAULT 0,
        steps_today INTEGER NOT NULL DEFAULT 0,
        steps_week INTEGER NOT NULL DEFAULT 0,
        steps_month INTEGER NOT NULL DEFAULT 0,
        updated_at BIGINT NOT NULL DEFAULT 0
    )");
    // Geçmiş rotalar: cihazda silinse bile DB'de kalır, geri yüklenir
    $uq = ($driver === 'mysql') ? ', UNIQUE KEY uq_track_code_client (code, client_id)' : ', UNIQUE(code, client_id)';
    $pdo->exec("CREATE TABLE IF NOT EXISTS tracks (
        id $id,
        code VARCHAR(32) NOT NULL DEFAULT '',
        client_id VARCHAR(64) NOT NULL DEFAULT '',
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        name VARCHAR(100) NOT NULL DEFAULT '',
        start_ts BIGINT NOT NULL DEFAULT 0,
        end_ts BIGINT NOT NULL DEFAULT 0,
        distance_m REAL NOT NULL DEFAULT 0,
        duration_ms BIGINT NOT NULL DEFAULT 0,
        steps_int INT NOT NULL DEFAULT 0,
        points_count INT NOT NULL DEFAULT 0,
        points_json MEDIUMTEXT,
        created_at BIGINT NOT NULL DEFAULT 0
        $uq
    )");
    // Araç GPS'i (GPS51 / iTrackSafe) bağlantısı: kullanıcının GPS51 hesabıyla konum çekilir
    $pdo->exec("CREATE TABLE IF NOT EXISTS gps51_links (
        code VARCHAR(32) PRIMARY KEY,
        username VARCHAR(191) NOT NULL DEFAULT '',
        pass_enc TEXT,
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        token VARCHAR(512) NOT NULL DEFAULT '',
        serverid INT NOT NULL DEFAULT 2,
        token_at BIGINT NOT NULL DEFAULT 0,
        last_lat REAL NOT NULL DEFAULT 0,
        last_lon REAL NOT NULL DEFAULT 0,
        last_gps_ts BIGINT NOT NULL DEFAULT 0,
        last_speed REAL NOT NULL DEFAULT 0,
        last_status VARCHAR(120) NOT NULL DEFAULT '',
        last_fetch BIGINT NOT NULL DEFAULT 0,
        created_at BIGINT NOT NULL DEFAULT 0,
        updated_at BIGINT NOT NULL DEFAULT 0
    )");
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fuel_type VARCHAR(16) NOT NULL DEFAULT ''"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fuel_l100 REAL NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fence_lat DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fence_lon DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fence_radius INT NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN fence_enabled INT NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    $pdo->exec("CREATE TABLE IF NOT EXISTS fuel_prices_cache (
        city VARCHAR(32) PRIMARY KEY,
        benzin REAL NOT NULL DEFAULT 0,
        dizel REAL NOT NULL DEFAULT 0,
        lpg REAL NOT NULL DEFAULT 0,
        fetched_at BIGINT NOT NULL DEFAULT 0
    )");
    $pdo->exec("CREATE TABLE IF NOT EXISTS fuel_price_history (
        city VARCHAR(32) NOT NULL DEFAULT '',
        day VARCHAR(10) NOT NULL DEFAULT '',
        benzin REAL NOT NULL DEFAULT 0,
        dizel REAL NOT NULL DEFAULT 0,
        lpg REAL NOT NULL DEFAULT 0,
        fetched_at BIGINT NOT NULL DEFAULT 0,
        PRIMARY KEY (city, day)
    )");
    $pdo->exec("CREATE TABLE IF NOT EXISTS fuel_usage (
        code VARCHAR(32) NOT NULL DEFAULT '',
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        day VARCHAR(10) NOT NULL DEFAULT '',
        km REAL NOT NULL DEFAULT 0,
        liters REAL NOT NULL DEFAULT 0,
        price REAL NOT NULL DEFAULT 0,
        cost REAL NOT NULL DEFAULT 0,
        fuel_type VARCHAR(16) NOT NULL DEFAULT '',
        l100 REAL NOT NULL DEFAULT 0,
        updated_at BIGINT NOT NULL DEFAULT 0,
        PRIMARY KEY (code, device_id, day)
    )");
    try { $pdo->exec("ALTER TABLE fuel_usage ADD COLUMN avg_speed REAL NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    // Araç geçmişi: yoklanan araç konumları burada birikir
    $pdo->exec("CREATE TABLE IF NOT EXISTS vehicle_points (
        id $id,
        code VARCHAR(32) NOT NULL DEFAULT '',
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        lat REAL NOT NULL DEFAULT 0,
        lon REAL NOT NULL DEFAULT 0,
        gpsts BIGINT NOT NULL DEFAULT 0,
        speed REAL NOT NULL DEFAULT 0,
        created_at BIGINT NOT NULL DEFAULT 0
    )");
    try { $pdo->exec("CREATE INDEX idx_vp_code_ts ON vehicle_points (code, gpsts)"); } catch (Exception $e) { /* zaten var */ }
    foreach (["last_total_m REAL NOT NULL DEFAULT 0", "last_course INT NOT NULL DEFAULT 0", "last_moving INT NOT NULL DEFAULT 0", "last_park_ms BIGINT NOT NULL DEFAULT 0", "last_alarm VARCHAR(120) NOT NULL DEFAULT ''", "source VARCHAR(20) NOT NULL DEFAULT 'gps51'", "tr_url VARCHAR(255) NOT NULL DEFAULT ''", "tr_user VARCHAR(191) NOT NULL DEFAULT ''", "tr_pass_enc TEXT", "tr_token TEXT", "tr_token_at BIGINT NOT NULL DEFAULT 0", "tr_device_num BIGINT NOT NULL DEFAULT 0", "vname VARCHAR(80) NOT NULL DEFAULT ''"] as $col) {
        try { $pdo->exec("ALTER TABLE gps51_links ADD COLUMN $col"); } catch (Exception $e) { /* zaten var */ }
    }
    // Konum hassasiyeti: MySQL REAL (tek duyarlik) yerine DOUBLE (SQLite'da yoksayilir)
    try { $pdo->exec("ALTER TABLE gps51_links MODIFY last_lat DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* sqlite */ }
    try { $pdo->exec("ALTER TABLE gps51_links MODIFY last_lon DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* sqlite */ }
    try { $pdo->exec("ALTER TABLE vehicle_points MODIFY lat DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* sqlite */ }
    try { $pdo->exec("ALTER TABLE vehicle_points MODIFY lon DOUBLE NOT NULL DEFAULT 0"); } catch (Exception $e) { /* sqlite */ }
    // Çok araç: PK (code, device_id) olsun
    if ($driver === 'mysql') {
        try {
            $chkPk = $pdo->query("SELECT GROUP_CONCAT(COLUMN_NAME) FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'gps51_links' AND INDEX_NAME = 'PRIMARY'");
            $pkCols = $chkPk ? (string)$chkPk->fetchColumn() : '';
            if ($pkCols !== '' && strpos($pkCols, ',') === false) {
                $pdo->exec("ALTER TABLE gps51_links DROP PRIMARY KEY, ADD PRIMARY KEY (code, device_id)");
            }
        } catch (Exception $e) { /* zaten bileşikse yoksay */ }
    }
    // Kalıcı kod kaydı: her kişisel kod buraya yazılır, cihaz silinse bile kaybolmaz
    $pdo->exec("CREATE TABLE IF NOT EXISTS codes (
        code VARCHAR(32) PRIMARY KEY,
        device_id VARCHAR(64) NOT NULL DEFAULT '',
        name VARCHAR(100) NOT NULL DEFAULT '',
        created_at BIGINT NOT NULL DEFAULT 0,
        updated_at BIGINT NOT NULL DEFAULT 0,
        code_changed INT NOT NULL DEFAULT 0
    )");
    try { $pdo->exec("ALTER TABLE codes ADD COLUMN code_changed INT NOT NULL DEFAULT 0"); } catch (Exception $e) { /* zaten var */ }
    // MySQL'de eski INT zaman damgalarını BIGINT'a çevir (ms cinsinden ts 32-bit'e sığmaz)
    if ($driver === 'mysql') {
        try {
            $chk = $pdo->query("SELECT COLUMN_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'locations' AND COLUMN_NAME = 'updated_at'");
            $ct = $chk ? $chk->fetchColumn() : '';
            if ($ct && strpos($ct, 'bigint') === false) $pdo->exec("ALTER TABLE locations MODIFY updated_at BIGINT NOT NULL DEFAULT 0");
            $chk2 = $pdo->query("SELECT COLUMN_TYPE FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'messages' AND COLUMN_NAME = 'ts'");
            $ct2 = $chk2 ? $chk2->fetchColumn() : '';
            if ($ct2 && strpos($ct2, 'bigint') === false) $pdo->exec("ALTER TABLE messages MODIFY ts BIGINT NOT NULL DEFAULT 0");
            // Mevcut tabloları utf8mb4'e çevir (Türkçe karakterler bozulmasın)
            foreach (['users', 'messages', 'codes', 'locations', 'tracks', 'gps51_links', 'vehicle_points'] as $tbl) {
                $ct3 = $pdo->query("SELECT TABLE_COLLATION FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '$tbl'");
                $coll = $ct3 ? $ct3->fetchColumn() : '';
                if ($coll && strpos($coll, 'utf8mb4') === false) {
                    $pdo->exec("ALTER TABLE $tbl CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
                }
            }
        } catch (Exception $e) { /* bilgi şeması yoksa geç */ }
    }
}

function normalizeCode($raw) {
    $c = strtolower((string)$raw);
    $c = preg_replace('/[^a-z0-9]/', '', $c);
    return substr($c, 0, 32);
}

/** GPS51 şifresini DB anahtarıyla basitçe koru (openssl yoksa base64). */
function gps51Crypt($plain, $encrypt) {
    $cfg = dbConfig();
    $key = hash('sha256', 'ont-gps51|' . ($cfg[2] ?? '') . '|' . ($cfg[1] ?? ''), true);
    if (function_exists('openssl_encrypt') && function_exists('openssl_decrypt')) {
        if ($encrypt) {
            $iv = random_bytes(16);
            $ct = openssl_encrypt($plain, 'AES-256-CBC', $key, OPENSSL_RAW_DATA, $iv);
            return 'aes:' . base64_encode($iv . $ct);
        }
        if (strpos($plain, 'aes:') === 0) {
            $raw = base64_decode(substr($plain, 4), true);
            if ($raw === false || strlen($raw) <= 16) return '';
            $pt = openssl_decrypt(substr($raw, 16), 'AES-256-CBC', $key, OPENSSL_RAW_DATA, substr($raw, 0, 16));
            return $pt === false ? '' : $pt;
        }
        return $plain;
    }
    return $encrypt ? 'b64:' . base64_encode($plain) : (strpos($plain, 'b64:') === 0 ? base64_decode(substr($plain, 4)) : $plain);
}

function gps51HttpPost($url, $payload) {
    $opts = [
        'http' => [
            'method' => 'POST',
            'header' => "Content-Type: application/json\r\n",
            'content' => json_encode($payload, JSON_UNESCAPED_UNICODE),
            'timeout' => 15,
            'ignore_errors' => true,
        ],
        'ssl' => ['verify_peer' => true, 'verify_peer_name' => true],
    ];
    $raw = @file_get_contents($url, false, stream_context_create($opts));
    if ($raw === false) return null;
    $d = json_decode($raw, true);
    return is_array($d) ? $d : null;
}

/** GPS51'e giriş yapar. Döner: [token, serverid] veya null. */
function gps51Login($username, $password) {
    $payload = [
        'type' => 'USER',
        'from' => 'web',
        'username' => $username,
        // GPS51 parola MD5 ister
        'password' => md5($password),
        'browser' => 'Chrome/104.0.0.0',
    ];
    foreach (['https://web.itracksafe.com/webapi', 'https://gps51.com/webapi', 'https://api.gps51.com/openapi'] as $base) {
        $d = gps51HttpPost($base . '?action=login', $payload);
        if ($d && (int)($d['status'] ?? -1) === 0 && !empty($d['token'])) {
            $sid = isset($d['serverid']) ? (int)$d['serverid'] : 2;
            return [(string)$d['token'], $sid];
        }
    }
    return null;
}

/** GPS51 son konum. Döner: kayıt dizisi veya null. */
function gps51LastPos($token, $serverid, $deviceId) {
    $payload = ['deviceids' => [$deviceId], 'lastquerypositiontime' => -1];
    $sids = array_values(array_unique([(int)$serverid, 2, 0]));
    foreach (['https://web.itracksafe.com/webapi', 'https://gps51.com/webapi', 'https://api.gps51.com/openapi'] as $base) {
        foreach ($sids as $sid) {
            $url = $base . '?action=lastposition&token=' . urlencode($token) . '&extend=self&serverid=' . $sid;
            $d = gps51HttpPost($url, $payload);
            if ($d && (int)($d['status'] ?? -1) === 0 && !empty($d['records']) && is_array($d['records'])) {
                return $d['records'][0];
            }
        }
    }
    return null;
}

function havM($lat1, $lon1, $lat2, $lon2) {
    $r = 6371000.0;
    $p1 = deg2rad($lat1); $p2 = deg2rad($lat2);
    $dp = deg2rad($lat2 - $lat1); $dl = deg2rad($lon2 - $lon1);
    $a = sin($dp / 2) ** 2 + cos($p1) * cos($p2) * sin($dl / 2) ** 2;
    return 2 * $r * asin(min(1.0, sqrt($a)));
}

/** Traccar API isteği. Döner: [decoded, cookieString, httpCode] */
function traccarRequest($url, $method, $payload, $isForm, $cookie) {
    $opts = [
        'http' => [
            'method' => $method,
            'header' => ($isForm ? "Content-Type: application/x-www-form-urlencoded\r\n" : "Content-Type: application/json\r\n") . ($cookie !== '' ? "Cookie: $cookie\r\n" : ''),
            'content' => $payload !== null ? ($isForm ? http_build_query($payload) : json_encode($payload, JSON_UNESCAPED_UNICODE)) : '',
            'timeout' => 20,
            'ignore_errors' => true,
        ],
        'ssl' => ['verify_peer' => false, 'verify_peer_name' => false],
    ];
    $raw = @file_get_contents($url, false, stream_context_create($opts));
    $code = 0; $newCookie = $cookie;
    if (isset($http_response_header[0]) && preg_match('/\s(\d{3})\s/', $http_response_header[0], $m)) $code = (int)$m[1];
    foreach (($http_response_header ?? []) as $h) {
        if (stripos($h, 'Set-Cookie:') === 0 && preg_match('/^Set-Cookie:\s*([^;]+)/i', $h, $m)) { $newCookie = trim($m[1]); break; }
    }
    $d = $raw === false ? null : json_decode($raw, true);
    return [$d, $newCookie, $code];
}

function traccarLogin($base, $user, $pass) {
    [$d, $cookie, $code] = traccarRequest(rtrim($base, '/') . '/api/session', 'POST', ['email' => $user, 'password' => $pass], true, '');
    if ($code >= 200 && $code < 300 && is_array($d) && !empty($d['id'])) return $cookie;
    return null;
}

/** Kişisel kodu veritabanına kalıcı yazar (cihaz kayıtları silinse bile kod kaybolmaz). */
function registerCode($pdo, $code, $deviceId, $name, $ts) {
    $code = normalizeCode($code);
    if (strlen($code) < 4) return;
    $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)$deviceId), 0, 64);
    $name = mb_substr(trim(strip_tags((string)$name)), 0, 60);
    $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
    if ($driver === 'mysql') {
        $pdo->prepare('INSERT INTO codes (code, device_id, name, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE device_id = IF(codes.device_id = \'\' OR codes.device_id = VALUES(device_id), VALUES(device_id), codes.device_id),
            name = IF(VALUES(name) <> \'\', VALUES(name), name), updated_at = VALUES(updated_at)')
            ->execute([$code, $deviceId, $name, $ts, $ts]);
    } else {
        $pdo->prepare('INSERT INTO codes (code, device_id, name, created_at, updated_at) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(code) DO UPDATE SET
            device_id = CASE WHEN codes.device_id = \'\' OR codes.device_id = EXCLUDED.device_id THEN EXCLUDED.device_id ELSE codes.device_id END,
            name = CASE WHEN EXCLUDED.name <> \'\' THEN EXCLUDED.name ELSE codes.name END,
            updated_at = EXCLUDED.updated_at')
            ->execute([$code, $deviceId, $name, $ts, $ts]);
    }
}

function generateCode($pdo) {
    $alpha = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
    for ($tries = 0; $tries < 20; $tries++) {
        $s = '';
        for ($i = 0; $i < 8; $i++) $s .= $alpha[random_int(0, strlen($alpha) - 1)];
        $code = strtolower($s);
        $st = $pdo->prepare('SELECT id FROM users WHERE my_code = ? LIMIT 1');
        $st->execute([$code]);
        if (!$st->fetch()) return $code;
    }
    err('Kod üretilemedi, tekrar deneyin', 500);
}

function authUser($pdo, $body) {
    $token = '';
    $hdr = $_SERVER['HTTP_AUTHORIZATION'] ?? '';
    if (stripos($hdr, 'Bearer ') === 0) $token = trim(substr($hdr, 7));
    if ($token === '' && !empty($body['token'])) $token = trim((string)$body['token']);
    if ($token === '') err('Giriş gerekli', 401);
    $st = $pdo->prepare('SELECT * FROM users WHERE api_token = ? LIMIT 1');
    $st->execute([$token]);
    $u = $st->fetch();
    if (!$u) err('Oturum geçersiz, tekrar giriş yapın', 401);
    return $u;
}

function codeFromToken($pdo, $body) {
    $token = '';
    $hdr = $_SERVER['HTTP_AUTHORIZATION'] ?? '';
    if (stripos($hdr, 'Bearer ') === 0) $token = trim(substr($hdr, 7));
    if ($token === '' && !empty($body['token'])) $token = trim((string)$body['token']);
    if ($token === '') return '';
    try {
        $st = $pdo->prepare('SELECT my_code FROM users WHERE api_token = ? LIMIT 1');
        $st->execute([$token]);
        $r = $st->fetch();
        return $r ? normalizeCode((string)$r['my_code']) : '';
    } catch (Exception $e) { return ''; }
}

function totalsOf($pdo, $userId) {
    $st = $pdo->prepare('SELECT day, steps FROM step_daily WHERE user_id = ?');
    $st->execute([$userId]);
    $rows = $st->fetchAll();
    // "Bugün" istemcinin günüdür (saat dilimi farkı); kayıtlı en son gün referans alınır
    $today = date('Y-m-d');
    if (!empty($rows)) {
        $days = array_column($rows, 'day');
        $maxDay = max($days);
        if ($maxDay) $today = $maxDay;
    }
    $weekCut = date('Y-m-d', strtotime($today . ' -6 days'));
    $monthCut = date('Y-m-d', strtotime($today . ' -29 days'));
    $t = 0; $w = 0; $mo = 0; $daily = [];
    foreach ($rows as $r) {
        $daily[$r['day']] = (int)$r['steps'];
        if ($r['day'] === $today) $t += (int)$r['steps'];
        if ($r['day'] >= $weekCut) $w += (int)$r['steps'];
        if ($r['day'] >= $monthCut) $mo += (int)$r['steps'];
    }
    return ['today' => $t, 'week' => $w, 'month' => $mo, 'daily' => $daily];
}

function publicUser($u) {
    return ['id' => (int)$u['id'], 'email' => $u['email'], 'name' => $u['name'], 'my_code' => $u['my_code']];
}

function bundle($pdo, $user) {
    $st = $pdo->prepare('SELECT code FROM friendships WHERE user_id = ? ORDER BY id ASC');
    $st->execute([$user['id']]);
    $subs = [];
    $friends = [];
    foreach ($st->fetchAll() as $row) {
        $code = $row['code'];
        $subs[] = $code;
        $fu = $pdo->prepare('SELECT * FROM users WHERE my_code = ? LIMIT 1');
        $fu->execute([$code]);
        $f = $fu->fetch();
        if ($f) {
            $ft = totalsOf($pdo, (int)$f['id']);
            $friends[] = [
                'code' => $code, 'name' => $f['name'],
                'stepsToday' => $ft['today'], 'stepsWeek' => $ft['week'], 'stepsMonth' => $ft['month'],
            ];
        } else {
            $friends[] = ['code' => $code, 'name' => null, 'stepsToday' => 0, 'stepsWeek' => 0, 'stepsMonth' => 0];
        }
    }
    return [
        'ok' => true,
        'token' => $user['api_token'],
        'user' => publicUser($user),
        'subs' => $subs,
        'friends' => $friends,
        'steps' => totalsOf($pdo, (int)$user['id']),
    ];
}

try {
    $action = $_GET['action'] ?? '';
    $body = bodyJson();

    if ($action === 'ping') {
        $pdo = db();
        out(['ok' => true, 'db' => $pdo->getAttribute(PDO::ATTR_DRIVER_NAME)]);
    }

    $pdo = db();

    if ($action === 'register') {
        $email = strtolower(trim((string)($body['email'] ?? '')));
        $pass = (string)($body['password'] ?? '');
        $name = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 24);
        if (!filter_var($email, FILTER_VALIDATE_EMAIL)) err('Geçerli bir e-posta girin');
        if (strlen($pass) < 6) err('Şifre en az 6 karakter olmalı');
        if ($name === '') $name = explode('@', $email)[0];
        $st = $pdo->prepare('SELECT id FROM users WHERE email = ? LIMIT 1');
        $st->execute([$email]);
        if ($st->fetch()) err('Bu e-posta zaten kayıtlı, giriş yapın');
        $code = generateCode($pdo);
        $token = bin2hex(random_bytes(24));
        $ins = $pdo->prepare('INSERT INTO users (email, pass_hash, name, my_code, api_token, created_at) VALUES (?, ?, ?, ?, ?, ?)');
        $ins->execute([$email, password_hash($pass, PASSWORD_DEFAULT), $name, $code, $token, time()]);
        $st = $pdo->prepare('SELECT * FROM users WHERE email = ? LIMIT 1');
        $st->execute([$email]);
        out(bundle($pdo, $st->fetch()));
    }

    if ($action === 'login') {
        $email = strtolower(trim((string)($body['email'] ?? '')));
        $pass = (string)($body['password'] ?? '');
        $st = $pdo->prepare('SELECT * FROM users WHERE email = ? LIMIT 1');
        $st->execute([$email]);
        $u = $st->fetch();
        if (!$u || !password_verify($pass, $u['pass_hash'])) err('E-posta veya şifre hatalı', 401);
        $token = bin2hex(random_bytes(24));
        $pdo->prepare('UPDATE users SET api_token = ? WHERE id = ?')->execute([$token, $u['id']]);
        $u['api_token'] = $token;
        out(bundle($pdo, $u));
    }

    // ---- Cihaz kodu ile çalışan herkese açık uçlar (ntfy yerine DB taşıma) ----
    if ($action === 'location_report') {
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçersiz kod');
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceId'] ?? '')), 0, 64);
        $name = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        $lat = (float)($body['lat'] ?? 0);
        $lon = (float)($body['lon'] ?? 0);
        $acc = (float)($body['acc'] ?? -1);
        $tracking = !empty($body['tracking']) ? 1 : 0;
        $stNow = (int)($body['stepsToday'] ?? 0);
        $stWeek = (int)($body['stepsWeek'] ?? 0);
        $stMonth = (int)($body['stepsMonth'] ?? 0);
        $ts = (int)($body['ts'] ?? (time() * 1000));
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        if ($driver === 'mysql') {
            $pdo->prepare('INSERT INTO locations (code, device_id, name, lat, lon, acc, tracking, steps_today, steps_week, steps_month, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE device_id = VALUES(device_id), name = VALUES(name), lat = VALUES(lat), lon = VALUES(lon),
                acc = VALUES(acc), tracking = VALUES(tracking), steps_today = VALUES(steps_today), steps_week = VALUES(steps_week),
                steps_month = VALUES(steps_month), updated_at = VALUES(updated_at)')
                ->execute([$code, $deviceId, $name, $lat, $lon, $acc, $tracking, $stNow, $stWeek, $stMonth, $ts]);
        } else {
            $pdo->prepare('INSERT OR REPLACE INTO locations (code, device_id, name, lat, lon, acc, tracking, steps_today, steps_week, steps_month, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)')
                ->execute([$code, $deviceId, $name, $lat, $lon, $acc, $tracking, $stNow, $stWeek, $stMonth, $ts]);
        }
        registerCode($pdo, $code, $deviceId, $name, $ts);
        out(['ok' => true]);
    }

    if ($action === 'locations_get') {
        $codesRaw = (string)($_GET['codes'] ?? '');
        $codes = [];
        foreach (explode(',', $codesRaw) as $c) {
            $n = normalizeCode($c);
            if (strlen($n) >= 4) $codes[] = $n;
        }
        $codes = array_slice(array_unique($codes), 0, 20);
        if (!$codes) out(['ok' => true, 'locations' => []]);
        $marks = implode(',', array_fill(0, count($codes), '?'));
        $st = $pdo->prepare("SELECT * FROM locations WHERE code IN ($marks)");
        $st->execute($codes);
        $byCode = [];
        foreach ($st->fetchAll() as $r) { $byCode[$r['code']] = $r; }
        // Kod değiştiyse: eski kod hâlâ soruluyorsa cihazın güncel kodunun konumunu döndür
        $nowMs = time() * 1000;
        foreach ($codes as $c) {
            $cur = $byCode[$c] ?? null;
            if ($cur && ((int)$cur['updated_at']) > $nowMs - 600000) continue; // taze, dokunma
            try {
                $s1 = $pdo->prepare('SELECT device_id FROM codes WHERE code = ? LIMIT 1');
                $s1->execute([$c]);
                $dev = $s1->fetchColumn();
                if (!$dev) continue;
                $s2 = $pdo->prepare('SELECT code FROM codes WHERE device_id = ? ORDER BY code_changed DESC, updated_at DESC LIMIT 1');
                $s2->execute([$dev]);
                $newCode = $s2->fetchColumn();
                if (!$newCode || $newCode === $c) continue;
                $s3 = $pdo->prepare('SELECT * FROM locations WHERE code = ? LIMIT 1');
                $s3->execute([$newCode]);
                $nr = $s3->fetch();
                if ($nr) $byCode[$newCode] = $nr;
            } catch (Exception $e) { /* takma ad yoksa geç */ }
        }
        $rows = [];
        $seenDevices = [];
        $sorted = array_values($byCode);
        usort($sorted, function ($a, $b) { return ((int)$b['updated_at']) <=> ((int)$a['updated_at']); });
        foreach ($sorted as $r) {
            $devKey = $r['device_id'] !== '' ? $r['device_id'] : $r['code'];
            if (isset($seenDevices[$devKey])) continue;
            $seenDevices[$devKey] = true;
            $rows[] = [
                'code' => $r['code'], 'deviceId' => $r['device_id'], 'name' => $r['name'],
                'lat' => (float)$r['lat'], 'lon' => (float)$r['lon'], 'acc' => (float)$r['acc'],
                'tracking' => ((int)$r['tracking']) === 1,
                'stepsToday' => (int)$r['steps_today'], 'stepsWeek' => (int)$r['steps_week'], 'stepsMonth' => (int)$r['steps_month'],
                'ts' => (int)$r['updated_at'],
            ];
        }
        out(['ok' => true, 'locations' => $rows]);
    }

    if ($action === 'chat_post') {
        $fromCode = normalizeCode($body['from_code'] ?? '');
        $toCode = normalizeCode($body['to_code'] ?? '');
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceId'] ?? '')), 0, 64);
        $name = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        $text = mb_substr(trim((string)($body['text'] ?? '')), 0, 500);
        $ts = (int)($body['ts'] ?? (time() * 1000));
        $kind = in_array(($body['kind'] ?? 'chat'), ['chat', 'friend_added', 'buradayim'], true) ? $body['kind'] : 'chat';
        if (strlen($fromCode) < 4 || strlen($toCode) < 4) err('Geçersiz kod');
        if ($kind === 'chat' && $text === '') err('Mesaj boş olamaz');
        $findId = function ($code) use ($pdo) {
            $s = $pdo->prepare('SELECT id FROM users WHERE my_code = ? LIMIT 1');
            $s->execute([$code]);
            $r = $s->fetch();
            return $r ? (int)$r['id'] : null;
        };
        $pdo->prepare('INSERT INTO messages (from_user, to_user, from_code, to_code, sender_name, text, ts, kind, device_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)')
            ->execute([$findId($fromCode), $findId($toCode), $fromCode, $toCode, $name, $text, $ts, $kind, $deviceId]);
        registerCode($pdo, $fromCode, $deviceId, $name, $ts);
        out(['ok' => true]);
    }

    if ($action === 'chat_fetch') {
        $code = normalizeCode($_GET['code'] ?? '');
        $since = (int)($_GET['since'] ?? 0);
        if (strlen($code) < 4) err('Geçersiz kod');
        $st = $pdo->prepare('SELECT * FROM messages WHERE to_code = ? AND ts > ? ORDER BY ts ASC LIMIT 200');
        $st->execute([$code, $since]);
        $rows = [];
        foreach ($st->fetchAll() as $r) {
            $rows[] = [
                'id' => (int)$r['id'], 'from_code' => $r['from_code'], 'to_code' => $r['to_code'],
                'sender_name' => $r['sender_name'], 'text' => $r['text'],
                'ts' => (int)$r['ts'], 'kind' => $r['kind'] ?? 'chat', 'deviceId' => $r['device_id'] ?? '',
            ];
        }
        out(['ok' => true, 'messages' => $rows]);
    }

    // ---- Kalıcı kod kaydı (DB) ----
    if ($action === 'code_register') {
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçersiz kod');
        $deviceId = (string)($body['deviceId'] ?? '');
        $name = (string)($body['name'] ?? '');
        $ts = (int)($body['ts'] ?? (time() * 1000));
        registerCode($pdo, $code, $deviceId, $name, $ts);
        out(['ok' => true, 'code' => $code]);
    }

    if ($action === 'code_lookup') {
        $code = normalizeCode($_GET['code'] ?? '');
        if (strlen($code) < 4) err('Geçersiz kod');
        $st = $pdo->prepare('SELECT * FROM codes WHERE code = ? LIMIT 1');
        $st->execute([$code]);
        $r = $st->fetch();
        if (!$r) out(['ok' => true, 'found' => false]);
        out(['ok' => true, 'found' => true, 'code' => $r['code'], 'deviceId' => $r['device_id'], 'name' => $r['name'], 'updated_at' => (int)$r['updated_at']]);
    }

    // ---- Geçmiş rotalar (DB'de kalıcı) ----
    if ($action === 'track_save') {
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçersiz kod');
        $clientId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['clientId'] ?? '')), 0, 64);
        if ($clientId === '') err('Geçersiz kayıt');
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceId'] ?? '')), 0, 64);
        $name = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        $start = (int)($body['start'] ?? 0);
        $end = (int)($body['end'] ?? 0);
        $dist = (float)($body['dist'] ?? 0);
        $dur = (int)($body['dur'] ?? 0);
        $steps = (int)($body['steps'] ?? 0);
        $points = $body['points'] ?? [];
        if (!is_array($points)) $points = [];
        if (count($points) > 20000) $points = array_slice($points, 0, 20000);
        $pointsJson = json_encode($points, JSON_UNESCAPED_UNICODE);
        $now = time() * 1000;
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        if ($driver === 'mysql') {
            $pdo->prepare('INSERT INTO tracks (code, client_id, device_id, name, start_ts, end_ts, distance_m, duration_ms, steps_int, points_count, points_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE device_id = VALUES(device_id), name = VALUES(name), start_ts = VALUES(start_ts), end_ts = VALUES(end_ts),
                distance_m = VALUES(distance_m), duration_ms = VALUES(duration_ms), steps_int = VALUES(steps_int), points_count = VALUES(points_count), points_json = VALUES(points_json)')
                ->execute([$code, $clientId, $deviceId, $name, $start, $end, $dist, $dur, $steps, count($points), $pointsJson, $now]);
        } else {
            $pdo->prepare('INSERT INTO tracks (code, client_id, device_id, name, start_ts, end_ts, distance_m, duration_ms, steps_int, points_count, points_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(code, client_id) DO UPDATE SET device_id = EXCLUDED.device_id, name = EXCLUDED.name, start_ts = EXCLUDED.start_ts, end_ts = EXCLUDED.end_ts,
                distance_m = EXCLUDED.distance_m, duration_ms = EXCLUDED.duration_ms, steps_int = EXCLUDED.steps_int, points_count = EXCLUDED.points_count, points_json = EXCLUDED.points_json')
                ->execute([$code, $clientId, $deviceId, $name, $start, $end, $dist, $dur, $steps, count($points), $pointsJson, $now]);
        }
        registerCode($pdo, $code, $deviceId, $name, $now);
        out(['ok' => true, 'clientId' => $clientId]);
    }

    if ($action === 'tracks_get') {
        $code = normalizeCode($_GET['code'] ?? ($body['code'] ?? ''));
        if (strlen($code) < 4) err('Geçersiz kod');
        $st = $pdo->prepare('SELECT * FROM tracks WHERE code = ? ORDER BY start_ts DESC LIMIT 200');
        $st->execute([$code]);
        $rows = [];
        foreach ($st->fetchAll() as $r) {
            $rows[] = [
                'id' => (int)$r['id'], 'clientId' => $r['client_id'], 'deviceId' => $r['device_id'], 'name' => $r['name'],
                'start' => (int)$r['start_ts'], 'end' => (int)$r['end_ts'], 'dist' => (float)$r['distance_m'],
                'dur' => (int)$r['duration_ms'], 'steps' => (int)$r['steps_int'], 'pointsCount' => (int)$r['points_count'],
                'points' => json_decode($r['points_json'] ?? '[]', true) ?: [],
            ];
        }
        out(['ok' => true, 'tracks' => $rows]);
    }

    if ($action === 'track_delete') {
        $code = normalizeCode($body['code'] ?? '');
        $clientId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['clientId'] ?? '')), 0, 64);
        if (strlen($code) < 4 || $clientId === '') err('Geçersiz istek');
        $pdo->prepare('DELETE FROM tracks WHERE code = ? AND client_id = ?')->execute([$code, $clientId]);
        out(['ok' => true]);
    }

    // ---- Kod değiştirme: cihaz başına yalnızca BİR kez ----
    if ($action === 'code_change') {
        $oldCode = normalizeCode($body['oldCode'] ?? '');
        $newCode = normalizeCode($body['code'] ?? '');
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceId'] ?? '')), 0, 64);
        $name = (string)($body['name'] ?? '');
        $ts = (int)($body['ts'] ?? (time() * 1000));
        if (strlen($newCode) < 4 || $deviceId === '') err('Geçersiz istek');
        if ($newCode === $oldCode) err('Yeni kod eskisiyle aynı olamaz');
        $st = $pdo->prepare('SELECT COUNT(*) FROM codes WHERE device_id = ? AND code_changed = 1');
        $st->execute([$deviceId]);
        if ((int)$st->fetchColumn() > 0) err('Kod yalnızca bir kez değiştirilebilir');
        // İstediği kod başkası tarafından kullanılıyorsa reddet
        $st2 = $pdo->prepare('SELECT device_id FROM codes WHERE code = ? LIMIT 1');
        $st2->execute([$newCode]);
        $owner = $st2->fetchColumn();
        if ($owner !== false && $owner !== '' && $owner !== $deviceId) err('Bu kod kullanılıyor, başka bir şey deneyin');
        registerCode($pdo, $newCode, $deviceId, $name, $ts);
        $pdo->prepare('UPDATE codes SET code_changed = 1 WHERE code = ?')->execute([$newCode]);
        out(['ok' => true, 'code' => $newCode]);
    }

    if ($action === 'code_status') {
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($_GET['deviceId'] ?? ($body['deviceId'] ?? ''))), 0, 64);
        if ($deviceId === '') err('Geçersiz cihaz');
        $st = $pdo->prepare('SELECT COUNT(*) FROM codes WHERE device_id = ? AND code_changed = 1');
        $st->execute([$deviceId]);
        out(['ok' => true, 'changed' => ((int)$st->fetchColumn() > 0)]);
    }

    // ---- Araç GPS'i (GPS51 / iTrackSafe) ----
    if ($action === 'gps51_set') {
        $code = normalizeCode($body['code'] ?? '');
        $user = trim((string)($body['username'] ?? ''));
        $pass = (string)($body['password'] ?? '');
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        if (strlen($code) < 4) err('Geçersiz kod');
        if ($user === '' || $pass === '') err('GPS51 kullanıcı adı ve şifresi gerekli');
        if ($deviceId === '') err('Cihaz ID gerekli (örn: 34BAS569)');
        $vname = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        $login = gps51Login($user, $pass);
        if (!$login) err('GPS51 girişi başarısız — kullanıcı adı/şifreyi kontrol edin', 401);
        [$token, $serverid] = $login;
        $now = time() * 1000;
        $enc = gps51Crypt($pass, true);
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        if ($driver === 'mysql') {
            $pdo->prepare('INSERT INTO gps51_links (code, username, pass_enc, device_id, token, serverid, token_at, source, vname, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE username = VALUES(username), pass_enc = VALUES(pass_enc), device_id = VALUES(device_id),
                token = VALUES(token), serverid = VALUES(serverid), token_at = VALUES(token_at), source = VALUES(source), vname = IF(VALUES(vname) <> \'\', VALUES(vname), vname), updated_at = VALUES(updated_at)')
                ->execute([$code, $user, $enc, $deviceId, $token, $serverid, $now, 'gps51', $vname, $now, $now]);
        } else {
            $pdo->prepare('INSERT INTO gps51_links (code, username, pass_enc, device_id, token, serverid, token_at, source, vname, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(code, device_id) DO UPDATE SET username = EXCLUDED.username, pass_enc = EXCLUDED.pass_enc, device_id = EXCLUDED.device_id,
                token = EXCLUDED.token, serverid = EXCLUDED.serverid, token_at = EXCLUDED.token_at, source = EXCLUDED.source,
                vname = CASE WHEN EXCLUDED.vname <> \'\' THEN EXCLUDED.vname ELSE gps51_links.vname END, updated_at = EXCLUDED.updated_at')
                ->execute([$code, $user, $enc, $deviceId, $token, $serverid, $now, 'gps51', $vname, $now, $now]);
        }
        out(['ok' => true, 'deviceId' => $deviceId]);
    }

    // ---- Araç kaynağı: Traccar (kendi sunucumuz) ----
    if ($action === 'traccar_set') {
        $code = normalizeCode($body['code'] ?? '');
        $base = rtrim(trim((string)($body['url'] ?? '')), '/');
        $user = trim((string)($body['username'] ?? ''));
        $pass = (string)($body['password'] ?? '');
        $uniqueId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        if (strlen($code) < 4) err('Geçersiz kod');
        if ($base === '' || $user === '' || $pass === '' || $uniqueId === '') err('Traccar adresi, kullanıcı adı, şifre ve cihaz ID gerekli');
        $vname = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        $cookie = traccarLogin($base, $user, $pass);
        if (!$cookie) err('Traccar girişi başarısız — adres/kullanıcı adı/şifreyi kontrol edin', 401);
        [$devs, $cookie2, $code2] = traccarRequest($base . '/api/devices', 'GET', null, false, $cookie);
        if ($cookie2) $cookie = $cookie2;
        $devNum = 0;
        if (is_array($devs)) {
            foreach ($devs as $dv) {
                if (is_array($dv) && (string)($dv['uniqueId'] ?? '') === $uniqueId) { $devNum = (int)$dv['id']; break; }
            }
        }
        if ($devNum <= 0) {
            [$created, $cookie3, $code3] = traccarRequest($base . '/api/devices', 'POST', ['name' => 'Arabam', 'uniqueId' => $uniqueId], false, $cookie);
            if ($cookie3) $cookie = $cookie3;
            if (is_array($created) && !empty($created['id'])) $devNum = (int)$created['id'];
        }
        if ($devNum <= 0) err('Traccar cihazı bulunamadı/oluşturulamadı', 502);
        $now = time() * 1000;
        $enc = gps51Crypt($pass, true);
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        if ($driver === 'mysql') {
            $pdo->prepare('INSERT INTO gps51_links (code, username, pass_enc, device_id, token, serverid, token_at, source, tr_url, tr_user, tr_pass_enc, tr_token, tr_token_at, tr_device_num, vname, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE username = VALUES(username), pass_enc = VALUES(pass_enc), device_id = VALUES(device_id), token = VALUES(token),
                source = VALUES(source), tr_url = VALUES(tr_url), tr_user = VALUES(tr_user), tr_pass_enc = VALUES(tr_pass_enc), tr_token = VALUES(tr_token),
                tr_token_at = VALUES(tr_token_at), tr_device_num = VALUES(tr_device_num), vname = IF(VALUES(vname) <> \'\', VALUES(vname), vname), updated_at = VALUES(updated_at)')
                ->execute([$code, $user, $enc, $uniqueId, $cookie, $now, 'traccar', $base, $user, $enc, $cookie, $now, $devNum, $vname, $now, $now]);
        } else {
            $pdo->prepare('INSERT INTO gps51_links (code, username, pass_enc, device_id, token, serverid, token_at, source, tr_url, tr_user, tr_pass_enc, tr_token, tr_token_at, tr_device_num, vname, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(code, device_id) DO UPDATE SET username = EXCLUDED.username, pass_enc = EXCLUDED.pass_enc, device_id = EXCLUDED.device_id, token = EXCLUDED.token,
                source = EXCLUDED.source, tr_url = EXCLUDED.tr_url, tr_user = EXCLUDED.tr_user, tr_pass_enc = EXCLUDED.tr_pass_enc, tr_token = EXCLUDED.tr_token,
                tr_token_at = EXCLUDED.tr_token_at, tr_device_num = EXCLUDED.tr_device_num,
                vname = CASE WHEN EXCLUDED.vname <> \'\' THEN EXCLUDED.vname ELSE gps51_links.vname END, updated_at = EXCLUDED.updated_at')
                ->execute([$code, $user, $enc, $uniqueId, $cookie, $now, 'traccar', $base, $user, $enc, $cookie, $now, $devNum, $vname, $now, $now]);
        }
        out(['ok' => true, 'deviceId' => $uniqueId, 'deviceNum' => $devNum]);
    }

    if ($action === 'my_vehicles') {
        $me = authUser($pdo, $body);
        $code = normalizeCode((string)$me['my_code']);
        $st = $pdo->prepare('SELECT device_id, source, vname, updated_at, fuel_type, fuel_l100, fence_lat, fence_lon, fence_radius, fence_enabled FROM gps51_links WHERE code = ? ORDER BY created_at ASC');
        $st->execute([$code]);
        $vehicles = [];
        foreach ($st->fetchAll() as $r) {
            $vehicles[] = ['deviceId' => $r['device_id'], 'source' => $r['source'] ?? 'gps51', 'name' => trim((string)($r['vname'] ?? '')), 'fuelType' => (string)($r['fuel_type'] ?? ''), 'fuelL100' => (float)($r['fuel_l100'] ?? 0), 'fenceLat' => (float)($r['fence_lat'] ?? 0), 'fenceLon' => (float)($r['fence_lon'] ?? 0), 'fenceRadius' => (int)($r['fence_radius'] ?? 0), 'fenceEnabled' => ((int)($r['fence_enabled'] ?? 0)) === 1];
        }
        out(['ok' => true, 'linked' => !empty($vehicles), 'deviceId' => $vehicles[0]['deviceId'] ?? '', 'vehicles' => $vehicles]);
    }

    if ($action === 'gps51_status') {
        $code = normalizeCode($_GET['code'] ?? ($body['code'] ?? ''));
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        if (strlen($code) < 4) err('Geçersiz kod');
        $st = $pdo->prepare('SELECT device_id, source, vname, updated_at, fuel_type, fuel_l100, fence_lat, fence_lon, fence_radius, fence_enabled FROM gps51_links WHERE code = ? ORDER BY created_at ASC');
        $st->execute([$code]);
        $vehicles = [];
        foreach ($st->fetchAll() as $r) {
            $vehicles[] = ['deviceId' => $r['device_id'], 'source' => $r['source'] ?? 'gps51', 'name' => trim((string)($r['vname'] ?? '')), 'fuelType' => (string)($r['fuel_type'] ?? ''), 'fuelL100' => (float)($r['fuel_l100'] ?? 0), 'fenceLat' => (float)($r['fence_lat'] ?? 0), 'fenceLon' => (float)($r['fence_lon'] ?? 0), 'fenceRadius' => (int)($r['fence_radius'] ?? 0), 'fenceEnabled' => ((int)($r['fence_enabled'] ?? 0)) === 1];
        }
        if (!$vehicles) out(['ok' => true, 'linked' => false, 'vehicles' => []]);
        out(['ok' => true, 'linked' => true, 'deviceId' => $vehicles[0]['deviceId'], 'source' => $vehicles[0]['source'], 'vehicles' => $vehicles]);
    }

    if ($action === 'fuel_usage_save') {
        $code = normalizeCode($body['code'] ?? '');
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        $day = trim((string)($body['day'] ?? ''));
        if (strlen($code) < 4 || $deviceId === '' || !preg_match('/^\d{4}-\d{2}-\d{2}$/', $day)) err('Geçersiz istek');
        $km = max(0.0, (float)($body['km'] ?? 0));
        $liters = max(0.0, (float)($body['liters'] ?? 0));
        $price = max(0.0, (float)($body['price'] ?? 0));
        $cost = max(0.0, (float)($body['cost'] ?? 0));
        $ft = strtolower(trim((string)($body['fueltype'] ?? '')));
        if (!in_array($ft, ['benzin', 'dizel', 'lpg'], true)) $ft = '';
        $l100 = max(0.0, (float)($body['l100'] ?? 0));
        $avgSpeed = max(0.0, (float)($body['avgSpeed'] ?? 0));
        $city = strtolower(trim((string)($body['city'] ?? 'istanbul-avrupa')));
        if (!in_array($city, ['istanbul-avrupa', 'istanbul-anadolu', 'ankara', 'izmir'], true)) $city = 'istanbul-avrupa';
        $effPrice = $price; $effType = $ft;
        try {
            $stx = $pdo->prepare('SELECT price, fuel_type FROM fuel_usage WHERE code = ? AND device_id = ? AND day = ? LIMIT 1');
            $stx->execute([$code, $deviceId, $day]);
            $ex = $stx->fetch();
            if ($ex && (float)$ex['price'] > 0) {
                // Kayit var: o gunun fiyati ve turu korunur (fiyat degisse de ezilmez)
                $effPrice = (float)$ex['price'];
                if (($ex['fuel_type'] ?? '') !== '') $effType = (string)$ex['fuel_type'];
            } else {
                // Kayit yok: gunluk fiyat gecmisinden o gunun fiyati
                $sth = $pdo->prepare('SELECT benzin, dizel, lpg FROM fuel_price_history WHERE city = ? AND day = ? LIMIT 1');
                $sth->execute([$city, $day]);
                $h = $sth->fetch();
                if ($h && $ft !== '' && isset($h[$ft]) && (float)$h[$ft] > 0) $effPrice = (float)$h[$ft];
            }
        } catch (Exception $e) { /* yedek: gelen fiyat */ }
        $cost = $liters * $effPrice;
        $pdo->prepare('REPLACE INTO fuel_usage (code, device_id, day, km, liters, price, cost, fuel_type, l100, avg_speed, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)')
            ->execute([$code, $deviceId, $day, $km, $liters, $effPrice, $cost, $effType, $l100, $avgSpeed, time() * 1000]);
        out(['ok' => true]);
    }

    if ($action === 'fuel_usage_list') {
        $code = normalizeCode($_GET['code'] ?? ($body['code'] ?? ''));
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($_GET['deviceid'] ?? ($body['deviceid'] ?? ''))), 0, 64);
        if (strlen($code) < 4) err('Geçersiz kod');
        $days = (int)($_GET['days'] ?? ($body['days'] ?? 31));
        if ($days < 1) $days = 1;
        if ($days > 92) $days = 92;
        $from = date('Y-m-d', strtotime("-" . ($days - 1) . " days"));
        if ($deviceId !== '') {
            $st = $pdo->prepare('SELECT day, km, liters, price, cost, fuel_type, l100, avg_speed FROM fuel_usage WHERE code = ? AND device_id = ? AND day >= ? ORDER BY day ASC');
            $st->execute([$code, $deviceId, $from]);
        } else {
            $st = $pdo->prepare('SELECT day, km, liters, price, cost, fuel_type, l100, avg_speed FROM fuel_usage WHERE code = ? AND day >= ? ORDER BY day ASC');
            $st->execute([$code, $from]);
        }
        $rows = [];
        foreach ($st->fetchAll() as $r) {
            $rows[] = ['day' => $r['day'], 'km' => (float)$r['km'], 'liters' => (float)$r['liters'], 'price' => (float)$r['price'], 'cost' => (float)$r['cost'], 'fuelType' => (string)($r['fuel_type'] ?? ''), 'l100' => (float)($r['l100'] ?? 0), 'avgSpeed' => (float)($r['avg_speed'] ?? 0)];
        }
        out(['ok' => true, 'rows' => $rows]);
    }

    if ($action === 'vehicle_fence_set') {
        $code = normalizeCode($body['code'] ?? '');
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        $enabled = !empty($body['enabled']) ? 1 : 0;
        $flat = (float)($body['lat'] ?? 0);
        $flon = (float)($body['lon'] ?? 0);
        $rad = (int)($body['radius'] ?? 0);
        if ($rad < 50) $rad = 50;
        if ($rad > 5000) $rad = 5000;
        if (strlen($code) < 4 || $deviceId === '') err('Geçersiz istek');
        if ($enabled && ($flat == 0.0 || $flon == 0.0)) err('Çember merkezi ayarlanmalı');
        $pdo->prepare('UPDATE gps51_links SET fence_enabled = ?, fence_lat = ?, fence_lon = ?, fence_radius = ?, updated_at = ? WHERE code = ? AND device_id = ?')
            ->execute([$enabled, $flat, $flon, $rad, time() * 1000, $code, $deviceId]);
        out(['ok' => true, 'enabled' => $enabled === 1, 'radius' => $rad]);
    }

    if ($action === 'vehicle_fuel_set') {
        $code = normalizeCode($body['code'] ?? '');
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        $ft = strtolower(trim((string)($body['fueltype'] ?? '')));
        if (!in_array($ft, ['benzin', 'dizel', 'lpg'], true)) err('Geçersiz yakıt türü');
        $l100 = (float)($body['l100'] ?? 0);
        if ($l100 <= 0 || $l100 > 60) err('100 km tüketim 0-60 L arasında olmalı');
        if (strlen($code) < 4 || $deviceId === '') err('Geçersiz istek');
        $pdo->prepare('UPDATE gps51_links SET fuel_type = ?, fuel_l100 = ?, updated_at = ? WHERE code = ? AND device_id = ?')
            ->execute([$ft, $l100, time() * 1000, $code, $deviceId]);
        out(['ok' => true, 'fuelType' => $ft, 'fuelL100' => $l100]);
    }

    if ($action === 'fuel_prices') {
        $cityKey = strtolower(trim((string)($_GET['city'] ?? ($body['city'] ?? 'istanbul-avrupa'))));
        $cities = [
            'istanbul-avrupa' => "İstanbul Avrupa",
            'istanbul-anadolu' => "İstanbul Anadolu",
            'ankara' => 'Ankara',
            'izmir' => 'İzmir',
        ];
        if (!isset($cities[$cityKey])) $cityKey = 'istanbul-avrupa';
        $label = $cities[$cityKey];
        $force = !empty($_GET['force']) || !empty($body['force']);
        $st = $pdo->prepare('SELECT * FROM fuel_prices_cache WHERE city = ? LIMIT 1');
        $st->execute([$cityKey]);
        $cache = $st->fetch();
        $now = time() * 1000;
        $fresh = $cache && ((int)$cache['fetched_at'] > $now - 6 * 3600 * 1000);
        if (!$fresh || $force) {
            $prices = null;
            try {
                $ctx = stream_context_create(['http' => ['timeout' => 20, 'follow_location' => 1, 'header' => "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0 Safari/537.36\r\n"]]);
                $html = @file_get_contents('https://www.petrolofisi.com.tr/akaryakit-fiyatlari', false, $ctx);
                if (is_string($html) && $html !== '') {
                    $found = [];
                    foreach (['benzin' => 'benzin', 'mazot' => 'dizel', 'LPG' => 'lpg'] as $kw => $key) {
                        $pat = '/' . preg_quote($label, '/') . "'d[ae] bugünkü güncel " . $kw . ' litre fiyatı ([0-9]+(?:[.,][0-9]+)?) TL/';
                        if (preg_match($pat, $html, $m)) {
                            $found[$key] = (float)str_replace(',', '.', $m[1]);
                        }
                    }
                    if (isset($found['benzin'], $found['dizel'], $found['lpg'])) $prices = $found;
                }
            } catch (Exception $e) { /* yedek: önbellek */ }
            if ($prices) {
                $pdo->prepare('REPLACE INTO fuel_prices_cache (city, benzin, dizel, lpg, fetched_at) VALUES (?, ?, ?, ?, ?)')
                    ->execute([$cityKey, $prices['benzin'], $prices['dizel'], $prices['lpg'], $now]);
                $cache = ['city' => $cityKey, 'benzin' => $prices['benzin'], 'dizel' => $prices['dizel'], 'lpg' => $prices['lpg'], 'fetched_at' => $now];
            }
        }
        if (!$cache) err('Petrol Ofisi fiyatları alınamadı');
        // Gunun fiyatini gecmise kaydet: eski gunler bu fiyattan saklanir, sonra degisirse geriye donuk ezilmez
        try {
            $dayIst = (new DateTime('now', new DateTimeZone('Europe/Istanbul')))->format('Y-m-d');
            $pdo->prepare('INSERT INTO fuel_price_history (city, day, benzin, dizel, lpg, fetched_at) VALUES (?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE benzin = VALUES(benzin), dizel = VALUES(dizel), lpg = VALUES(lpg), fetched_at = VALUES(fetched_at)')
                ->execute([$cityKey, $dayIst, (float)$cache['benzin'], (float)$cache['dizel'], (float)$cache['lpg'], $now]);
        } catch (Exception $e) { /* gecmis yok say */ }
        out(['ok' => true, 'city' => $cityKey, 'cityLabel' => $label, 'benzin' => (float)$cache['benzin'], 'dizel' => (float)$cache['dizel'], 'lpg' => (float)$cache['lpg'], 'fetchedAt' => (int)$cache['fetched_at'], 'source' => 'Petrol Ofisi']);
    }

    if ($action === 'vehicle_rename') {
        $code = normalizeCode($body['code'] ?? '');
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        $vname = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 60);
        if (strlen($code) < 4 || $deviceId === '') err('Geçersiz istek');
        $pdo->prepare('UPDATE gps51_links SET vname = ?, updated_at = ? WHERE code = ? AND device_id = ?')
            ->execute([$vname, time() * 1000, $code, $deviceId]);
        out(['ok' => true, 'deviceId' => $deviceId, 'name' => $vname]);
    }

    if ($action === 'vehicle_unlink') {
        $code = normalizeCode($body['code'] ?? '');
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceId = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($body['deviceid'] ?? '')), 0, 64);
        if (strlen($code) < 4) err('Geçersiz kod');
        if ($deviceId !== '') {
            $pdo->prepare('DELETE FROM gps51_links WHERE code = ? AND device_id = ?')->execute([$code, $deviceId]);
        } else {
            $pdo->prepare('DELETE FROM gps51_links WHERE code = ?')->execute([$code]);
        }
        out(['ok' => true]);
    }

    if ($action === 'gps51_unlink') {
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçersiz kod');
        $pdo->prepare('DELETE FROM gps51_links WHERE code = ?')->execute([$code]);
        out(['ok' => true]);
    }

    if ($action === 'vehicle_get') {
        $code = normalizeCode($_GET['code'] ?? ($body['code'] ?? ''));
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceIdParam = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($_GET['deviceid'] ?? ($body['deviceid'] ?? ''))), 0, 64);
        if (strlen($code) < 4) err('Geçersiz kod');
        if ($deviceIdParam !== '') {
            $st = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? AND device_id = ? LIMIT 1');
            $st->execute([$code, $deviceIdParam]);
        } else {
            $st = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? LIMIT 1');
            $st->execute([$code]);
        }
        $link = $st->fetch();
        if (!$link) out(['ok' => true, 'linked' => false]);
        $now = time() * 1000;
        $cacheMs = (($link['source'] ?? 'gps51') === 'traccar') ? 1000 : 25000;
        $freshCache = ((int)$link['last_fetch'] > $now - $cacheMs) && ((float)$link['last_lat'] != 0.0 || (float)$link['last_lon'] != 0.0);
        if (!$freshCache) {
            $token = (string)$link['token'];
            $serverid = (int)$link['serverid'];
            $rec = null;
            if (($link['source'] ?? 'gps51') === 'traccar') {
                $base = rtrim((string)($link['tr_url'] ?? ''), '/');
                $cookie = (string)($link['tr_token'] ?? '');
                $devNum = (int)($link['tr_device_num'] ?? 0);
                $fetchTrPos = function ($ck) use ($base, $devNum, $now) {
                    if ($base === '' || $devNum <= 0) return null;
                    $from = gmdate('Y-m-d\TH:i:s\Z', (int)($now / 1000) - 600);
                    $to = gmdate('Y-m-d\TH:i:s\Z', (int)($now / 1000) + 3600);
                    [$arr, $ck2, $cd] = traccarRequest($base . '/api/positions?deviceId=' . $devNum . '&from=' . urlencode($from) . '&to=' . urlencode($to), 'GET', null, false, $ck);
                    if (!is_array($arr) || !$arr) return null;
                    $best = null; $bestTs = -1;
                    foreach ($arr as $pos) {
                        if (!is_array($pos) || !isset($pos['latitude'], $pos['longitude'])) continue;
                        $ts = isset($pos['serverTime']) ? strtotime((string)$pos['serverTime']) : (isset($pos['deviceTime']) ? strtotime((string)$pos['deviceTime']) : 0);
                        if ($ts !== false && $ts >= $bestTs) { $bestTs = $ts; $best = $pos; }
                    }
                    return $best;
                };
                if ($cookie === '' || (int)($link['tr_token_at'] ?? 0) < $now - 12 * 3600 * 1000) {
                    $fresh = traccarLogin($base, (string)$link['tr_user'], gps51Crypt((string)$link['tr_pass_enc'], false));
                    if ($fresh) $cookie = $fresh;
                }
                $pos = $cookie !== '' ? $fetchTrPos($cookie) : null;
                if (!$pos) {
                    $fresh = traccarLogin($base, (string)$link['tr_user'], gps51Crypt((string)$link['tr_pass_enc'], false));
                    if ($fresh) { $cookie = $fresh; $pos = $fetchTrPos($cookie); }
                }
                if ($pos) {
                    $attrs = is_array($pos['attributes'] ?? null) ? $pos['attributes'] : [];
                    $ignition = !empty($attrs['ignition']);
                    $kmh = (float)($pos['speed'] ?? 0) * 1.852;
                    if (!$ignition) $kmh = 0.0;
                    $moving = $ignition && (!empty($attrs['motion']) || $kmh > 2);
                    $rec = [
                        'callat' => (float)$pos['latitude'],
                        'callon' => (float)$pos['longitude'],
                        'updatetime' => isset($pos['deviceTime']) ? (int)(strtotime((string)$pos['deviceTime']) * 1000) : $now,
                        'speed' => $kmh * 1000,
                        'strstatusen' => $ignition ? 'ACC Açık' : 'ACC Kapalı',
                        'totaldistance' => (float)($attrs['totalDistance'] ?? 0),
                        'course' => (int)($pos['course'] ?? 0),
                        'moving' => $moving ? 1 : 0,
                        'parkduration' => 0,
                        'stralarmen' => '',
                        'alarm' => 0,
                        'acc' => -1,
                    ];
                    $token = $cookie; $serverid = 0;
                    try { $pdo->prepare('UPDATE gps51_links SET tr_token = ?, tr_token_at = ? WHERE code = ?')->execute([$cookie, $now, $code]); } catch (Exception $e) { /* yok say */ }
                }
            } else {
                if ($token === '' || (int)$link['token_at'] < $now - 20 * 3600 * 1000) {
                    $login = gps51Login((string)$link['username'], gps51Crypt((string)$link['pass_enc'], false));
                    if ($login) { [$token, $serverid] = $login; }
                }
                if ($token !== '') $rec = gps51LastPos($token, $serverid, (string)$link['device_id']);
                if (!$rec) {
                    $login = gps51Login((string)$link['username'], gps51Crypt((string)$link['pass_enc'], false));
                    if ($login) {
                        [$token, $serverid] = $login;
                        $rec = gps51LastPos($token, $serverid, (string)$link['device_id']);
                    }
                }
            }
            if ($rec && isset($rec['callat']) && isset($rec['callon'])) {
                $gpsts = (int)($rec['updatetime'] ?? $rec['gtime'] ?? $rec['time'] ?? $rec['timestamp'] ?? 0);
                if ($gpsts > 0 && $gpsts < 10000000000) $gpsts = $gpsts * 1000;
                // Dururken sabitleme: hız <5 km/sa ise 50 m içindeki titreşim kayıtlı konuma çekilir
                $recSpeedRaw = (float)($rec['speed'] ?? 0);
                $isTrSrc = (($link['source'] ?? 'gps51') === 'traccar');
                $recKmh = $isTrSrc ? $recSpeedRaw / 1000.0 : ($recSpeedRaw > 300 ? $recSpeedRaw / 1000.0 : $recSpeedRaw);
                if ($recKmh < 5.0) {
                    $rec['moving'] = 0;
                    if (!empty($link['last_lat']) && !empty($link['last_lon']) && havM((float)$link['last_lat'], (float)$link['last_lon'], (float)$rec['callat'], (float)$rec['callon']) < 50.0) {
                        $rec['callat'] = (float)$link['last_lat'];
                        $rec['callon'] = (float)$link['last_lon'];
                    }
                }
                $alarmTxt = trim((string)($rec['stralarmen'] ?? ''));
                if ($alarmTxt === '' && (((int)($rec['alarm'] ?? 0)) !== 0)) $alarmTxt = 'Alarm';
                $pdo->prepare('UPDATE gps51_links SET token = ?, serverid = ?, token_at = ?, last_lat = ?, last_lon = ?, last_gps_ts = ?, last_speed = ?, last_status = ?, last_total_m = ?, last_course = ?, last_moving = ?, last_park_ms = ?, last_alarm = ?, last_fetch = ?, updated_at = ? WHERE code = ?')
                    ->execute([$token, $serverid, $now, (float)$rec['callat'], (float)$rec['callon'], $gpsts, (float)($rec['speed'] ?? 0), mb_substr((string)($rec['strstatusen'] ?? ''), 0, 120), (float)($rec['totaldistance'] ?? 0), (int)($rec['course'] ?? 0), !empty($rec['moving']) ? 1 : 0, (int)($rec['parkduration'] ?? 0), mb_substr($alarmTxt, 0, 120), $now, $now, $code]);
                $link['last_lat'] = (float)$rec['callat'];
                $link['last_lon'] = (float)$rec['callon'];
                $link['last_gps_ts'] = $gpsts;
                $link['last_speed'] = (float)($rec['speed'] ?? 0);
                $link['last_status'] = (string)($rec['strstatusen'] ?? '');
                $link['last_fetch'] = $now;
                $link['acc'] = $rec['acc'] ?? -1;
                $link['last_total_m'] = (float)($rec['totaldistance'] ?? 0);
                $link['last_course'] = (int)($rec['course'] ?? 0);
                $link['last_moving'] = !empty($rec['moving']) ? 1 : 0;
                $link['last_park_ms'] = (int)($rec['parkduration'] ?? 0);
                $link['last_alarm'] = $alarmTxt;
                // Geçmiş için noktayı sakla (hareket veya 2 dk geçtiyse)
                try {
                    $lp = $pdo->prepare('SELECT lat, lon, gpsts FROM vehicle_points WHERE code = ? ORDER BY gpsts DESC LIMIT 1');
                    $lp->execute([$code]);
                    $lastPt = $lp->fetch();
                    $needPt = true;
                    if ($lastPt) {
                        $dPt = havM((float)$lastPt['lat'], (float)$lastPt['lon'], (float)$rec['callat'], (float)$rec['callon']);
                        $dtPt = $gpsts - (int)$lastPt['gpsts'];
                        $needPt = ($dPt >= 20 || $dtPt >= 120000 || $dtPt < 0);
                    }
                    if ($needPt) {
                        $pdo->prepare('INSERT INTO vehicle_points (code, device_id, lat, lon, gpsts, speed, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)')
                            ->execute([$code, (string)$link['device_id'], (float)$rec['callat'], (float)$rec['callon'], $gpsts > 0 ? $gpsts : $now, (float)($rec['speed'] ?? 0), $now]);
                    }
                } catch (Exception $e) { /* geçmiş kaydı opsiyonel */ }
            }
        }
        $vnameTrim = trim((string)($link['vname'] ?? ''));
        $dispName = $vnameTrim !== '' ? '🚗 ' . $vnameTrim : '🚗 ' . $link['device_id'];
        $effSpeed = (float)$link['last_speed'];
        $effMoving = ((int)($link['last_moving'] ?? 0)) === 1;
        $stTxt = (string)$link['last_status'];
        if (strpos($stTxt, 'Kapalı') !== false || stripos($stTxt, 'ACC Off') !== false) { $effMoving = false; $effSpeed = 0.0; }
        $ignOut = (strpos($stTxt, 'Açık') !== false || stripos($stTxt, 'ACC On') !== false);
        $staleSec = !empty($link['last_gps_ts']) ? (int)((time() * 1000 - (int)$link['last_gps_ts']) / 1000) : 999999;
        out([
            'ok' => true, 'linked' => true, 'deviceId' => $link['device_id'],
            'name' => $dispName,
            'lat' => (float)$link['last_lat'], 'lon' => (float)$link['last_lon'],
            'acc' => isset($link['acc']) ? $link['acc'] : -1,
            'speed' => $effSpeed,
            'status' => (string)$link['last_status'],
            'totalKm' => ((float)($link['last_total_m'] ?? 0)) / 1000.0,
            'course' => (int)($link['last_course'] ?? 0),
            'moving' => $effMoving,
            'ignition' => $ignOut,
            'staleSec' => $staleSec,
            'stale' => $staleSec > 420,
            'parkMs' => (int)($link['last_park_ms'] ?? 0),
            'alarm' => (string)($link['last_alarm'] ?? ''),
            'gpsts' => (int)$link['last_gps_ts'],
            'ts' => (int)$link['last_fetch'],
        ]);
    }

    if ($action === 'vehicle_history') {
        $code = normalizeCode($_GET['code'] ?? ($body['code'] ?? ''));
        $tc = codeFromToken($pdo, $body);
        if ($tc !== '') $code = $tc;
        $deviceIdParam = substr(preg_replace('/[^a-zA-Z0-9\-]/', '', (string)($_GET['deviceid'] ?? ($body['deviceid'] ?? ''))), 0, 64);
        $hours = (int)($_GET['hours'] ?? ($body['hours'] ?? 24));
        if ($hours < 1) $hours = 1;
        if ($hours > 168) $hours = 168;
        if (strlen($code) < 4) err('Geçersiz kod');
        $now = time() * 1000;
        $begin = $now - $hours * 3600 * 1000;
        $end = $now;
        $pBegin = (int)($_GET['begin'] ?? ($body['begin'] ?? 0));
        $pEnd = (int)($_GET['end'] ?? ($body['end'] ?? 0));
        if ($pBegin > 0 && $pEnd > $pBegin) { $begin = $pBegin; $end = $pEnd; }
        $points = [];
        $source = 'ont';
        // 1a) Traccar kaynağı: kalıcı arşiv Traccar veritabanında (günlük geçmiş buradan)
        try {
            if ($deviceIdParam !== '') {
                $stx = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? AND device_id = ? LIMIT 1');
                $stx->execute([$code, $deviceIdParam]);
            } else {
                $stx = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? LIMIT 1');
                $stx->execute([$code]);
            }
            $linkx = $stx->fetch();
            if ($linkx && (($linkx['source'] ?? 'gps51') === 'traccar')) {
                $tbase = rtrim((string)($linkx['tr_url'] ?? ''), '/');
                $tcookie = (string)($linkx['tr_token'] ?? '');
                $devNum = (int)($linkx['tr_device_num'] ?? 0);
                if ($tcookie === '' || (int)($linkx['tr_token_at'] ?? 0) < $now - 12 * 3600 * 1000) {
                    $fresh = traccarLogin($tbase, (string)$linkx['tr_user'], gps51Crypt((string)$linkx['tr_pass_enc'], false));
                    if ($fresh) $tcookie = $fresh;
                }
                $fetchTrHist = function ($ck) use ($tbase, $devNum, $begin, $end) {
                    if ($tbase === '' || $devNum <= 0) return null;
                    $from = gmdate('Y-m-d\TH:i:s\Z', (int)(($begin - 12 * 3600 * 1000) / 1000));
                    $to = gmdate('Y-m-d\TH:i:s\Z', (int)(($end + 86400 * 1000) / 1000));
                    [$arr, $ck2, $cd] = traccarRequest($tbase . '/api/positions?deviceId=' . $devNum . '&from=' . urlencode($from) . '&to=' . urlencode($to), 'GET', null, false, $ck);
                    if (!is_array($arr)) return null;
                    $pts = [];
                    foreach ($arr as $pos) {
                        if (!is_array($pos) || !isset($pos['latitude'], $pos['longitude'])) continue;
                        $ts = isset($pos['deviceTime']) ? (int)(strtotime((string)$pos['deviceTime']) * 1000) : 0;
                        if ($ts > 0 && ($ts < $begin || $ts > $end)) continue;
                        $pts[] = [(float)$pos['latitude'], (float)$pos['longitude'], $ts, (float)($pos['speed'] ?? 0) * 0.514444];
                    }
                    usort($pts, function ($a, $b) { return $a[2] <=> $b[2]; });
                    return $pts;
                };
                $trPts = $tcookie !== '' ? $fetchTrHist($tcookie) : null;
                if (!$trPts) {
                    $fresh = traccarLogin($tbase, (string)$linkx['tr_user'], gps51Crypt((string)$linkx['tr_pass_enc'], false));
                    if ($fresh) { $tcookie = $fresh; $trPts = $fetchTrHist($tcookie); }
                }
                if ($trPts && count($trPts) >= 1) {
                    try { $pdo->prepare('UPDATE gps51_links SET tr_token = ?, tr_token_at = ? WHERE code = ?')->execute([$tcookie, $now, $code]); } catch (Exception $e) { /* yok say */ }
                    out(['ok' => true, 'points' => $trPts, 'source' => 'traccar', 'begin' => $begin, 'end' => $end]);
                }
            }
        } catch (Exception $e) { /* Traccar yoksa aşağıdaki kaynaklar denenir */ }
        // 1) GPS51 gerçek geçmişi (iTrackSafe ile aynı kaynak): tarihleri yazı biçiminde ister
        try {
            if ($deviceIdParam !== '') {
                $st = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? AND device_id = ? LIMIT 1');
                $st->execute([$code, $deviceIdParam]);
            } else {
                $st = $pdo->prepare('SELECT * FROM gps51_links WHERE code = ? LIMIT 1');
                $st->execute([$code]);
            }
            $link = $st->fetch();
            if ($link) {
                $login = gps51Login((string)$link['username'], gps51Crypt((string)$link['pass_enc'], false));
                if ($login) {
                    [$tk, $sid] = $login;
                    $reqBegin = $begin - 12 * 3600 * 1000; // saat dilimi farkına pay bırak
                    $payload = [
                        'deviceid' => (string)$link['device_id'],
                        'begintime' => gmdate('Y-m-d H:i:s', (int)($reqBegin / 1000)),
                        'endtime' => gmdate('Y-m-d H:i:s', (int)($now / 1000)),
                    ];
                    foreach (['https://web.itracksafe.com/webapi', 'https://gps51.com/webapi'] as $base) {
                        $d = gps51HttpPost($base . '?action=querytracks&token=' . urlencode($tk) . '&extend=self&serverid=' . (int)$sid, $payload);
                        if ($d && !empty($d['records']) && is_array($d['records'])) {
                            $gpsPts = [];
                            foreach ($d['records'] as $rec) {
                                if (isset($rec['callat'], $rec['callon'])) {
                                    $ts = (int)($rec['updatetime'] ?? $rec['starttime'] ?? 0);
                                    if ($ts > 0 && $ts < $reqBegin) continue;
                                    $gpsPts[] = [(float)$rec['callat'], (float)$rec['callon'], $ts, (float)($rec['speed'] ?? 0)];
                                }
                            }
                            if (count($gpsPts) >= 2) { $points = $gpsPts; $source = 'gps51'; break; }
                        }
                    }
                }
            }
        } catch (Exception $e) { /* GPS51 yoksa ONT kaydı kullanılır */ }
        // 2) ONT'nin kendi kaydettiği araç noktaları
        if (count($points) < 2) {
            try {
                if ($deviceIdParam !== '') {
                    $st = $pdo->prepare('SELECT lat, lon, gpsts, speed FROM vehicle_points WHERE code = ? AND device_id = ? AND gpsts >= ? AND gpsts <= ? ORDER BY gpsts ASC LIMIT 5000');
                    $st->execute([$code, $deviceIdParam, $begin, $end]);
                } else {
                    $st = $pdo->prepare('SELECT lat, lon, gpsts, speed FROM vehicle_points WHERE code = ? AND gpsts >= ? AND gpsts <= ? ORDER BY gpsts ASC LIMIT 5000');
                    $st->execute([$code, $begin, $end]);
                }
                $dbPts = [];
                foreach ($st->fetchAll() as $r) {
                    $dbPts[] = [(float)$r['lat'], (float)$r['lon'], (int)$r['gpsts'], (float)$r['speed']];
                }
                if (count($dbPts) > count($points)) $points = $dbPts;
            } catch (Exception $e) { /* tablo yoksa boş dön */ }
        }
        out(['ok' => true, 'points' => $points, 'source' => $source, 'begin' => $begin, 'end' => $end]);
    }

    // Buradan sonrası oturum gerekli
    $me = authUser($pdo, $body);
    $myId = (int)$me['id'];

    if ($action === 'me') {
        out(bundle($pdo, $me));
    }

    if ($action === 'profile') {
        $name = mb_substr(trim(strip_tags((string)($body['name'] ?? ''))), 0, 24);
        if ($name !== '') {
            $pdo->prepare('UPDATE users SET name = ? WHERE id = ?')->execute([$name, $myId]);
            $me['name'] = $name;
        }
        out(bundle($pdo, $me));
    }

    if ($action === 'regenerate_code') {
        $code = generateCode($pdo);
        $pdo->prepare('UPDATE users SET my_code = ? WHERE id = ?')->execute([$code, $myId]);
        $me['my_code'] = $code;
        out(bundle($pdo, $me));
    }

    if ($action === 'set_code') {
        // Cihazın mevcut kişisel kodunu hesaba bağlar (Android eşleştirme için)
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçerli bir kod girin (en az 4 karakter)');
        $st = $pdo->prepare('SELECT id FROM users WHERE my_code = ? AND id != ? LIMIT 1');
        $st->execute([$code, $myId]);
        if ($st->fetch()) err('Bu kod başka bir hesap tarafından kullanılıyor');
        $pdo->prepare('UPDATE users SET my_code = ? WHERE id = ?')->execute([$code, $myId]);
        $fresh = $pdo->prepare('SELECT * FROM users WHERE id = ? LIMIT 1');
        $fresh->execute([$myId]);
        out(bundle($pdo, $fresh->fetch()));
    }

    if ($action === 'friends_add') {
        $code = normalizeCode($body['code'] ?? '');
        if (strlen($code) < 4) err('Geçerli bir kod girin (en az 4 karakter)');
        if ($code === $me['my_code']) err('Bu senin kendi kodun');
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        try {
            if ($driver === 'mysql') {
                $pdo->prepare('INSERT IGNORE INTO friendships (user_id, code) VALUES (?, ?)')->execute([$myId, $code]);
            } else {
                $pdo->prepare('INSERT OR IGNORE INTO friendships (user_id, code) VALUES (?, ?)')->execute([$myId, $code]);
            }
        } catch (Exception $e) { /* mükerrer kayıt yoksayılır */ }
        out(bundle($pdo, $me));
    }

    if ($action === 'friends_remove') {
        $code = normalizeCode($body['code'] ?? '');
        $pdo->prepare('DELETE FROM friendships WHERE user_id = ? AND code = ?')->execute([$myId, $code]);
        out(bundle($pdo, $me));
    }

    if ($action === 'steps_sync') {
        $day = (string)($body['day'] ?? '');
        $steps = (int)($body['steps'] ?? 0);
        if (!preg_match('/^\d{4}-\d{2}-\d{2}$/', $day)) err('Geçersiz tarih');
        if ($steps < 0) $steps = 0;
        if ($steps > 200000) $steps = 200000;
        $driver = $pdo->getAttribute(PDO::ATTR_DRIVER_NAME);
        if ($driver === 'mysql') {
            $pdo->prepare('INSERT INTO step_daily (user_id, day, steps) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE steps = VALUES(steps)')
                ->execute([$myId, $day, $steps]);
        } else {
            $pdo->prepare('INSERT OR REPLACE INTO step_daily (user_id, day, steps) VALUES (?, ?, ?)')
                ->execute([$myId, $day, $steps]);
        }
        $fresh = $pdo->prepare('SELECT * FROM users WHERE id = ? LIMIT 1');
        $fresh->execute([$myId]);
        out(bundle($pdo, $fresh->fetch()));
    }

    if ($action === 'messages_save') {
        $peerCode = normalizeCode($body['peer_code'] ?? '');
        $text = mb_substr(trim((string)($body['text'] ?? '')), 0, 500);
        $ts = (int)($body['ts'] ?? (time() * 1000));
        $mine = !empty($body['mine']);
        $senderName = mb_substr(trim(strip_tags((string)($body['sender_name'] ?? ''))), 0, 60);
        if ($text === '' || strlen($peerCode) < 4) err('Mesaj veya kod eksik');
        $peerId = null;
        $ps = $pdo->prepare('SELECT id, name FROM users WHERE my_code = ? LIMIT 1');
        $ps->execute([$peerCode]);
        $peer = $ps->fetch();
        if ($peer) $peerId = (int)$peer['id'];
        if ($mine) {
            $pdo->prepare('INSERT INTO messages (from_user, to_user, from_code, to_code, sender_name, text, ts) VALUES (?, ?, ?, ?, ?, ?, ?)')
                ->execute([$myId, $peerId, $me['my_code'], $peerCode, $me['name'], $text, $ts]);
        } else {
            $pdo->prepare('INSERT INTO messages (from_user, to_user, from_code, to_code, sender_name, text, ts) VALUES (?, ?, ?, ?, ?, ?, ?)')
                ->execute([$peerId, $myId, $peerCode, $me['my_code'], $senderName !== '' ? $senderName : ($peer['name'] ?? 'Arkadaş'), $text, $ts]);
        }
        out(['ok' => true]);
    }

    if ($action === 'messages_get') {
        $peerCode = normalizeCode($body['peer_code'] ?? '');
        $st = $pdo->prepare('SELECT * FROM messages WHERE (from_user = ? AND to_code = ?) OR (to_user = ? AND from_code = ?) OR (from_code = ? AND to_code = ?) OR (to_code = ? AND from_code = ?) ORDER BY ts ASC LIMIT 300');
        $st->execute([$myId, $peerCode, $myId, $peerCode, $me['my_code'], $peerCode, $me['my_code'], $peerCode]);
        $rows = [];
        foreach ($st->fetchAll() as $r) {
            $rows[] = [
                'from_code' => $r['from_code'],
                'to_code' => $r['to_code'],
                'sender_name' => $r['sender_name'],
                'text' => $r['text'],
                'ts' => (int)$r['ts'],
                'kind' => $r['kind'] ?? 'chat',
                'deviceId' => $r['device_id'] ?? '',
                'mine' => ((int)($r['from_user'] ?? 0) === $myId) || ($r['from_code'] === $me['my_code']),
            ];
        }
        out(['ok' => true, 'messages' => $rows]);
    }

    if ($action === 'leaderboard') {
        $entries = [];
        $mine = totalsOf($pdo, $myId);
        $entries[] = ['code' => $me['my_code'], 'name' => $me['name'], 'isMe' => true,
            'stepsToday' => $mine['today'], 'stepsWeek' => $mine['week'], 'stepsMonth' => $mine['month']];
        $st = $pdo->prepare('SELECT code FROM friendships WHERE user_id = ? ORDER BY id ASC');
        $st->execute([$myId]);
        foreach ($st->fetchAll() as $row) {
            $fu = $pdo->prepare('SELECT * FROM users WHERE my_code = ? LIMIT 1');
            $fu->execute([$row['code']]);
            $f = $fu->fetch();
            if ($f) {
                $ft = totalsOf($pdo, (int)$f['id']);
                $entries[] = ['code' => $row['code'], 'name' => $f['name'], 'isMe' => false,
                    'stepsToday' => $ft['today'], 'stepsWeek' => $ft['week'], 'stepsMonth' => $ft['month']];
            } else {
                $entries[] = ['code' => $row['code'], 'name' => null, 'isMe' => false, 'stepsToday' => 0, 'stepsWeek' => 0, 'stepsMonth' => 0];
            }
        }
        out(['ok' => true, 'entries' => $entries]);
    }

    err('Bilinmeyen işlem: ' . $action, 404);
} catch (Throwable $e) {
    error_log('ONT API error: ' . $e->getMessage());
    err('Sunucu hatası', 500);
}

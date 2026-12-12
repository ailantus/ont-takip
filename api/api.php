<?php
// ONT TAKİP — InfinityFree (PHP + MySQL) backend API
// Tek dosyalık API: ?action=register|login|me|profile|regenerate_code|friends_add|friends_remove|steps_sync|messages_save|messages_get|leaderboard|ping
// Yapılandırma: aynı klasördeki config.php (bkz. config.example.php) veya ONT_DB_DSN / ONT_DB_USER / ONT_DB_PASS ortam değişkenleri.

header("Access-Control-Allow-Origin: *");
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
        ts INTEGER NOT NULL DEFAULT 0
    )");
}

function normalizeCode($raw) {
    $c = strtolower((string)$raw);
    $c = preg_replace('/[^a-z0-9]/', '', $c);
    return substr($c, 0, 32);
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
        $st = $pdo->prepare('SELECT * FROM messages WHERE (from_user = ? AND to_code = ?) OR (to_user = ? AND from_code = ?) ORDER BY ts ASC LIMIT 300');
        $st->execute([$myId, $peerCode, $myId, $peerCode]);
        $rows = [];
        foreach ($st->fetchAll() as $r) {
            $rows[] = [
                'from_code' => $r['from_code'],
                'to_code' => $r['to_code'],
                'sender_name' => $r['sender_name'],
                'text' => $r['text'],
                'ts' => (int)$r['ts'],
                'mine' => ((int)($r['from_user'] ?? 0) === $myId),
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

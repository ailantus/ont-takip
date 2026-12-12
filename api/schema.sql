-- ONT TAKİP — InfinityFree MySQL şeması (phpMyAdmin > SQL sekmesinden içe aktarılabilir)
-- Not: api.php tabloları otomatik de oluşturur; bu dosya yedek/şeffaflık içindir.

CREATE TABLE IF NOT EXISTS users (
    id INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(191) NOT NULL UNIQUE,
    pass_hash VARCHAR(255) NOT NULL,
    name VARCHAR(100) NOT NULL DEFAULT '',
    my_code VARCHAR(32) NOT NULL UNIQUE,
    api_token VARCHAR(64) NOT NULL DEFAULT '',
    created_at INT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS friendships (
    id INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    code VARCHAR(32) NOT NULL,
    CONSTRAINT uq_friendship UNIQUE (user_id, code)
);

CREATE TABLE IF NOT EXISTS step_daily (
    user_id INT NOT NULL,
    day VARCHAR(10) NOT NULL,
    steps INT NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, day)
);

CREATE TABLE IF NOT EXISTS messages (
    id INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    from_user INT NULL,
    to_user INT NULL,
    from_code VARCHAR(32) NOT NULL DEFAULT '',
    to_code VARCHAR(32) NOT NULL DEFAULT '',
    sender_name VARCHAR(100) NOT NULL DEFAULT '',
    text TEXT NOT NULL,
    ts INT NOT NULL DEFAULT 0
);

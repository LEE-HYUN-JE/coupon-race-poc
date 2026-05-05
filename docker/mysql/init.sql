CREATE DATABASE IF NOT EXISTS coupon_race;
USE coupon_race;

CREATE TABLE IF NOT EXISTS coupons (
    id          BIGINT NOT NULL,
    total_count INT    NOT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS coupon_issuances (
    id              BIGINT   NOT NULL AUTO_INCREMENT,
    coupon_id       BIGINT   NOT NULL,
    user_id         BIGINT   NOT NULL,
    sequence_number INT      NOT NULL,
    issued_at       DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_coupon_user (coupon_id, user_id)
) ENGINE=InnoDB;

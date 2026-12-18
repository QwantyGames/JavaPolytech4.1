-- DDL-скрипт инициализации базы данных паромного терминала.
-- Выполняется при старте приложения (TicketRepository.initDatabase()).

-- Основная таблица билетов (аналог subscriptions)
CREATE TABLE IF NOT EXISTS tickets (
    email            VARCHAR(255) PRIMARY KEY,      -- уникальный идентификатор клиента
    phone            VARCHAR(32),                   -- телефон клиента
    owner_name       VARCHAR(255) NOT NULL,         -- имя пассажира / название компании
    ticket_kind      VARCHAR(16)  NOT NULL,         -- USER или CORPORATE
    ticket_type      VARCHAR(64)  NOT NULL,         -- тариф: Пешеход / С мотоциклом / С легковым авто
    base_price       DOUBLE       NOT NULL,         -- базовая стоимость
    licenses_count   INT          DEFAULT 1,        -- лицензии (для CORPORATE)
    balance          DOUBLE       DEFAULT 0,        -- баланс счета клиента
    promo_code       VARCHAR(64),                   -- код примененного промокода
    promo_discount   DOUBLE,                        -- размер скидки, %
    promo_expiration DATE                           -- срок действия промокода
);

-- Таблица подключенных опций, связь "один ко многим" (1:N)
CREATE TABLE IF NOT EXISTS ticket_options (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_email  VARCHAR(255) NOT NULL,
    option_name   VARCHAR(255) NOT NULL,
    option_price  DOUBLE       NOT NULL,
    FOREIGN KEY (ticket_email) REFERENCES tickets(email) ON DELETE CASCADE
);

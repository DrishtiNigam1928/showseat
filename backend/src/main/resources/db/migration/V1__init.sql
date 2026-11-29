-- ShowSeat schema (MySQL 8). Flyway owns the schema; Hibernate only validates it.

CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    name          VARCHAR(100) NOT NULL,
    email         VARCHAR(150) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE events (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    name          VARCHAR(150)  NOT NULL,
    description   VARCHAR(1000) NULL,
    venue         VARCHAR(150)  NOT NULL,
    starts_at     DATETIME(6)   NOT NULL,
    seat_rows     INT           NOT NULL,
    seats_per_row INT           NOT NULL,
    created_at    DATETIME(6)   NOT NULL,
    PRIMARY KEY (id)
);

CREATE TABLE seats (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    event_id    BIGINT        NOT NULL,
    row_label   VARCHAR(5)    NOT NULL,
    seat_number INT           NOT NULL,
    label       VARCHAR(10)   NOT NULL,
    price       DECIMAL(10,2) NOT NULL,
    status      VARCHAR(20)   NOT NULL,
    version     BIGINT        NOT NULL DEFAULT 0,   -- optimistic locking (@Version)
    PRIMARY KEY (id),
    CONSTRAINT uk_seats_event_label UNIQUE (event_id, label),
    CONSTRAINT fk_seats_event FOREIGN KEY (event_id) REFERENCES events (id)
);
CREATE INDEX idx_seats_event_status ON seats (event_id, status);

CREATE TABLE bookings (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    user_id        BIGINT        NOT NULL,
    event_id       BIGINT        NOT NULL,
    seat_id        BIGINT        NOT NULL,
    status         VARCHAR(20)   NOT NULL,          -- HELD -> PAID -> CONFIRMED, or HELD -> EXPIRED
    amount         DECIMAL(10,2) NOT NULL,
    expires_at     DATETIME(6)   NOT NULL,
    ticket_code    VARCHAR(30)   NULL,
    -- Equals seat_id while the booking is active (HELD/PAID/CONFIRMED) and NULL once EXPIRED.
    -- A UNIQUE index on it makes a double booking impossible at the database level,
    -- because MySQL allows many NULLs but only one row per non-NULL value.
    active_seat_id BIGINT        NULL,
    created_at     DATETIME(6)   NOT NULL,
    updated_at     DATETIME(6)   NOT NULL,
    version        BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT uk_bookings_active_seat UNIQUE (active_seat_id),
    CONSTRAINT uk_bookings_ticket_code UNIQUE (ticket_code),
    CONSTRAINT fk_bookings_user  FOREIGN KEY (user_id)  REFERENCES users (id),
    CONSTRAINT fk_bookings_event FOREIGN KEY (event_id) REFERENCES events (id),
    CONSTRAINT fk_bookings_seat  FOREIGN KEY (seat_id)  REFERENCES seats (id)
);
CREATE INDEX idx_bookings_user ON bookings (user_id);
CREATE INDEX idx_bookings_status_expires ON bookings (status, expires_at);

CREATE TABLE payments (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    booking_id BIGINT        NOT NULL,
    amount     DECIMAL(10,2) NOT NULL,
    method     VARCHAR(30)   NOT NULL,
    status     VARCHAR(20)   NOT NULL,
    reference  VARCHAR(40)   NOT NULL,
    created_at DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_payments_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
);
CREATE INDEX idx_payments_booking ON payments (booking_id);

export const CHECKIN_SQL = `
CREATE TABLE IF NOT EXISTS user_checkin_states (
    user_id          TEXT    PRIMARY KEY,
    current_streak   INTEGER NOT NULL DEFAULT 0,
    cycle_day        INTEGER NOT NULL DEFAULT 0,
    total_days       INTEGER NOT NULL DEFAULT 0,
    last_checkin_day TEXT    NOT NULL DEFAULT '',
    updated_at       INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS user_checkin_logs (
    id                  TEXT    PRIMARY KEY,
    user_id             TEXT    NOT NULL,
    checkin_day         TEXT    NOT NULL,
    streak_days         INTEGER NOT NULL,
    cycle_day           INTEGER NOT NULL,
    reward_type         TEXT    NOT NULL,
    extra_quota_granted INTEGER NOT NULL DEFAULT 0,
    vip_days_granted    INTEGER NOT NULL DEFAULT 0,
    vip_level_granted   INTEGER NOT NULL DEFAULT 1,
    device_kind         TEXT    NOT NULL DEFAULT 'unknown',
    device_id           TEXT    NOT NULL DEFAULT '',
    client_ip           TEXT    NOT NULL DEFAULT '',
    created_at          INTEGER NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS ux_user_checkin_logs_user_day
    ON user_checkin_logs(user_id, checkin_day);
CREATE INDEX IF NOT EXISTS idx_user_checkin_logs_day_device
    ON user_checkin_logs(checkin_day, device_kind, device_id);
CREATE INDEX IF NOT EXISTS idx_user_checkin_logs_created
    ON user_checkin_logs(created_at DESC, id);
`;

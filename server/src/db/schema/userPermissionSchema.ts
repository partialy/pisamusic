export const USER_PERMISSION_SQL = `
CREATE TABLE IF NOT EXISTS user_permissions (
    user_id           TEXT    PRIMARY KEY,
    download_mode     TEXT    NOT NULL DEFAULT 'inherit',
    remark            TEXT    NOT NULL DEFAULT '',
    updated_at        INTEGER NOT NULL,
    play_mode         TEXT    NOT NULL DEFAULT 'inherit',
    module_modes_json TEXT    NOT NULL DEFAULT '{}'
);

CREATE INDEX IF NOT EXISTS idx_user_permissions_download_mode
    ON user_permissions(download_mode, updated_at);
`;

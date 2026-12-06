export const DISCOVER_NATIVE_SQL = `
CREATE TABLE IF NOT EXISTS discover_native_config (
    id          INTEGER PRIMARY KEY CHECK (id = 1),
    config_json TEXT    NOT NULL,
    updated_at  INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS discover_image_uploads (
    object_key  TEXT    PRIMARY KEY,
    input_json  TEXT    NOT NULL,
    expires_at  INTEGER NOT NULL,
    file_id     TEXT
);
`;

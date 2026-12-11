export type ConfigJsonValue =
  | string
  | number
  | boolean
  | null
  | ConfigJsonValue[]
  | { [key: string]: ConfigJsonValue };

export type ConfigValueType = "string" | "number" | "boolean" | "string[]" | "json";

export const CONFIG_SECRET_MASK_SENTINEL = "******";

export type ConfigGroup =
  | "download_security"
  | "download_rate_limit"
  | "web_music_rate_limit"
  | "bot_blocking"
  | "encryption"
  | "auth"
  | "verification"
  | "analytics"
  | "nodes"
  | "http"
  | "sync"
  | "fault_reports"
  | "feedback"
  | "shares"
  | "listening"
  | "listen_together"
  | "storage"
  | "announcement"
  | "song_download"
  | "client_request_cache";

export interface ConfigDefinition<T extends ConfigJsonValue = ConfigJsonValue> {
  key: string;
  group: ConfigGroup;
  groupLabel: string;
  label: string;
  description?: string;
  type: ConfigValueType;
  defaultValue: T;
  unit?: string;
  min?: number;
  max?: number;
  options?: readonly string[];
  adminVisible?: boolean;
  adminEditable?: boolean;
  sensitive?: boolean;
  owner?: string;
  restartRequired?: boolean;
  parse?: (value: unknown) => T;
  validate?: (value: T) => string | null;
}

export interface ConfigChange<T extends ConfigJsonValue = ConfigJsonValue> {
  key: string;
  value: T;
}

export interface ConfigItemDTO {
  key: string;
  value: ConfigJsonValue;
  defaultValue: ConfigJsonValue;
  group: ConfigGroup;
  groupLabel: string;
  label: string;
  description?: string;
  type: ConfigValueType;
  unit?: string;
  min?: number;
  max?: number;
  options?: readonly string[];
  adminEditable: boolean;
  sensitive?: boolean;
  hasValue?: boolean;
  restartRequired?: boolean;
  updatedAt: number;
}

export type ConfigChangeListener = (
  changedKeys: readonly string[],
  snapshot: Readonly<Record<string, ConfigJsonValue>>,
) => void;

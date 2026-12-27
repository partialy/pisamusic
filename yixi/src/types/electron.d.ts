import type { LibraryIdentity, UnassociatedPreview, LibraryImportResult } from "./accountLibrary";
import type { AppShareResult } from "./appShare";
import type {
  AccountPasswordResetPayload,
  AccountUser,
  ContributorGrowth,
  LoginPageNotice,
  PublicAccountSession as AccountSession,
} from "./account";
import type {
  ListenTogetherBroadcast,
  ListenTogetherCommandResult,
  ListenTogetherConfig,
  ListenTogetherConnectionEvent,
  ListenTogetherCreateRoomPayload,
  ListenTogetherHttpResult,
  ListenTogetherRoom,
  ListenTogetherSocketCommand,
} from "./listenTogether";
import type { ListenTogetherInvite } from "../listenTogether/listenTogetherShareLink";
import type { ExternalShareInvite } from "../share/shareLink";
import type { DirectMessageUnreadPage } from "./directMessage";
import type {
  DesktopLyricClockSync,
  DesktopLyricPayload,
  DesktopLyricSettingPatch,
  DesktopLyricSettingV2,
  DesktopLyricSnapshot,
} from "./desktopLyric";

type MusicSource = import("../musicQuality/musicSourceRuntime").OnlineMusicSource | "local" | string;
type SearchableMusicSource = Exclude<import("../musicQuality/musicSourceRuntime").OnlineMusicSource, "cloud">;
type PlayableMusicSource = import("../musicQuality/musicSourceRuntime").AllSongSource;

type WindowLyricSettingValue =
  | DesktopLyricSettingV2
  | {
      width: number;
      height: number;
      overlayTaskbar: boolean;
      fontSize: number;
      fontFamily: string;
      textColor: string;
      highlightColor: string;
      fontWeight: number;
    };

type TrackSnapshot = {
  id: string;
  source: MusicSource;
  urlParam?: string;
  name?: string;
  singer?: string;
  album?: string;
  cover?: string;
  d_cover?: string;
  coverSize?: {
    s: string;
    m: string;
    l: string;
    xl: string;
  };
  lyric?: string;
  krc?: string;
  size?: Record<string, number>;
  vip?: boolean;
  duration?: number;
  durationMs?: number;
  filePath?: string;
  showKuwoMusicServiceLabel?: boolean;
  musicServiceExtra?: Record<string, string>;
};

type PlaylistSource = "kg" | "wy" | "local" | "kw" | "qq" | "soda" | "migu" | "qianqian" | "fivesing" | "bilibili" | "apple" | "jamendo" | "joox";

type PlaylistSnapshot = {
  coverResource?: { resourceId: string } | null;
  coverPreset?: string | null;
  id: string;
  source: PlaylistSource;
  name: string;
  desc: string;
  cover: string;
  coverSize?: {
    s: string;
    m: string;
    l: string;
    xl: string;
  };
  tags: {
    name: string;
    id: string;
  }[];
  song_count?: number | string;
  play_count?: number | string;
  collect_count?: number | string;
};

type SettingRecord<T = unknown> = {
  key: string;
  value: T;
  version: number;
  updatedAt: string;
};

type LocalSongNamingMode =
  | "artist-title"
  | "title-artist"
  | "title"
  | "index-title-artist";

type LocalAppSetting = {
  scanDirectories: string[];
  cacheDirectory: string;
  cacheLimitGb: number;
  downloadDirectory: string;
  songNamingMode: LocalSongNamingMode;
};

type MediaCacheStatusValue = {
  enabled: boolean;
  directory: string;
  limitBytes: number;
  usedBytes: number;
  entryCount: number;
  readyCount: number;
  writingCount: number;
  fallbackDirectory: boolean;
};

type LocalLibraryScanStatus = {
  scanning: boolean;
  lastStartedAt: string;
  lastFinishedAt: string;
  lastError: string;
  total: number;
  directories: string[];
  skipped: boolean;
};

type RemoveLocalSongResult = import("./download").LocalFileRemoveResult;

type QueueSnapshot = {
  currentIndex: number;
  queue: TrackSnapshot[];
  updatedAt: string;
};

type FavoriteSongItem = {
  favoriteKey: string;
  trackId: string;
  source: string;
  title: string;
  artist: string;
  album: string;
  artwork: string;
  duration: number;
  payload: TrackSnapshot;
  createdAt: string;
};

type FavoritePlaylistItem = {
  favoriteKey: string;
  playlistId: string;
  source: string;
  name: string;
  description: string;
  artwork: string;
  songCount: string;
  playCount: string;
  collectCount: string;
  payload: PlaylistSnapshot;
  createdAt: string;
};

type UserPlaylistItem = {
  playlistKey: string;
  playlistId: string;
  source: PlaylistSource;
  name: string;
  description: string;
  artwork: string;
  songCount: string;
  playCount: string;
  collectCount: string;
  payload: PlaylistSnapshot;
  createdAt: string;
  updatedAt: string;
};

type UserPlaylistTrackItem = {
  playlistId: string;
  trackKey: string;
  trackId: string;
  source: string;
  title: string;
  artist: string;
  album: string;
  artwork: string;
  duration: number;
  payload: TrackSnapshot;
  createdAt: string;
};

type UserCloudSongItem = {
  cloudSource: string;
  trackKey: string;
  trackId: string;
  source: string;
  title: string;
  artist: string;
  album: string;
  artwork: string;
  duration: number;
  payload: TrackSnapshot;
  updatedAt: string;
};

type BootstrapUserPermissions = {
  downloadEnabled: boolean;
};

type BootstrapMusicQuality = {
  key: string;
  value: string;
  label: string;
  rank: number;
  downloadable: boolean;
};

type BootstrapMusicSource = {
  enabled: boolean;
  trial: boolean;
  capabilities?: string[];
  serviceBaseUrl?: string | null;
  endpointConfigured?: boolean;
  trialLabel?: string | null;
};

type BootstrapKuwoRoutes = {
  legacySearch: boolean;
  musicServiceSearch: boolean;
  playbackRoute?: string | null;
};

type BootstrapMusicSources = {
  apiRouteMode?: "direct" | "proxy";
  apiRouteRevision?: number;
  sources?: Record<string, BootstrapMusicSource>;
  kuwo?: BootstrapKuwoRoutes | null;
  qualities?: Record<string, BootstrapMusicQuality[]>;
};

type BootstrapConfig = {
  playbackQuality?: {
    nonVipQualityCount?: number;
    lowestQualityRouteEnabled?: boolean;
    wyRealIp?: string;
  };
  version: string;
  updatedAt: number;
  endpoints: Record<string, string>;
  musicService?: {
    enabledSources?: string[];
  };
  musicSources?: BootstrapMusicSources;
  batchDownload?: {
    standardMax: number;
    vipLevelMax: Record<string, number>;
  };
  userPermissions?: BootstrapUserPermissions;
  gatewaySign?: {
    secret: string;
    as: string;
  };
  updater?: {
    desktop?: {
      enabled: boolean;
      feedBaseUrl: string;
      checkOnStartup: boolean;
      startupDelayMs: number;
      backupDownloadAvailable?: boolean;
      backupFeedBaseUrl?: string;
    };
  };
};

type StartupServiceState = {
  localMode: boolean;
  reason: string;
  deviceId: string;
  accountBanMessage?: string;
};

type UpdaterDownloadRoute = "primary" | "backup";

type UpdaterStatus =
  | "idle"
  | "disabled"
  | "checking"
  | "available"
  | "not-available"
  | "downloading"
  | "downloaded"
  | "error";

type UpdaterState = {
  status: UpdaterStatus;
  feedUrl: string;
  updateInfo: {
    version?: string;
    releaseName?: string;
    releaseNotes?: string | Array<{ version?: string; note?: string | null }> | null;
    releaseDate?: string;
  } | null;
  progress: {
    percent: number;
    transferred: number;
    total: number;
    bytesPerSecond: number;
  } | null;
  forceUpdate: boolean;
  error: string;
  manual: boolean;
  simulated?: boolean;
  backupDownloadAvailable?: boolean;
  downloadRoute?: UpdaterDownloadRoute | null;
  appName?: string;
  appIconUrl?: string;
  previewImages?: string[] | null;
  skipButtonText?: string;
  skipButtonColor?: string;
  updateButtonText?: string;
  updateButtonColor?: string;
  backupButtonText?: string;
  backupButtonColor?: string;
  officialUrl?: string;
  updateTime?: string;
};

type Announcement = import("./announcement").Announcement;

type AnnouncementReadResult = {
  announcementId: string;
  readAt: number;
  recorded: boolean;
};

type AboutInfo = {
  appName: string;
  websiteLabel: string;
  websiteUrl: string;
  description: string;
  team: string;
  copyright: string;
  contact?: import("./announcement").AnnouncementContent;
  agreement?: TextContentConfig;
  privacy?: TextContentConfig;
};

type TextContentConfig = {
  title: string;
  content: string;
  version: number;
};

type FeedbackImagePayload = {
  name: string;
  type: string;
  size: number;
  data: ArrayBuffer;
};

type FeedbackType = string;
type FeedbackStatus = "pending" | "replied" | "processed";

type FeedbackFormTypeOption = {
  value: string;
  label: string;
  hint: string;
};

type FeedbackFormConfig = {
  types: FeedbackFormTypeOption[];
  maxDescriptionLength: number;
  maxImageBytes: number;
  maxImages: number;
};

type FeedbackPayload = {
  feedback_type: FeedbackType;
  description: string;
  remark?: string;
  device?: Record<string, unknown>;
  images?: FeedbackImagePayload[];
};

type ClientFeedbackItem = {
  id: string;
  createdAt: string;
  feedbackType: FeedbackType;
  description: string;
  contact: string | null;
  status: FeedbackStatus;
  processedAt: string | null;
  remark: string | null;
  replyContent: string | null;
  replyImages: string[];
  repliedAt: string | null;
  replyRead: boolean;
  imageCount: number;
  firstImageUrl: string | null;
  images: string[];
};

type UnreadFeedbackReplyItem = {
  id: string;
  feedbackType: FeedbackType;
  replyPreview: string;
  repliedAt: string;
};

type UnreadFeedbackReplies = {
  total: number;
  limit: number;
  items: UnreadFeedbackReplyItem[];
};

type ClientFeedbackListResult = {
  list: ClientFeedbackItem[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};



type AccountEmailCodePayload = {
  email: string;
  purpose: "register" | "login" | "reset_password";
};

type AccountEmailCodeResult = {
  expiresAt: number;
  nextSendAt: number;
  rateLimited?: boolean;
  message?: string;
};

type AccountPasswordLoginPayload = {
  identifier: string;
  password: string;
};

type AccountCodeLoginPayload = {
  email: string;
  code: string;
};

type AccountRegisterPayload = {
  email: string;
  username: string;
  password: string;
  code: string;
};

type AccountAvatarUploadResult = {
  canceled: boolean;
  session: AccountSession;
};

type AccountProfileUpdatePayload = import("./account").AccountProfileUpdatePayload;

type AccountPasswordChangePayload = {
  currentPassword: string;
  newPassword: string;
};

type SearchHistoryItem = {
  id: number;
  keyword: string;
  source: string | null;
  createdAt: string;
};

type PlayHistoryItem = {
  id: number;
  trackId: string;
  source: string;
  title: string;
  artist: string;
  album: string;
  artwork: string;
  duration: number;
  payload: TrackSnapshot;
  playedAt: string;
};

type NetworkErrorRecordSummary = {
  id: number;
  requestScope: string;
  method: string;
  requestPath: string;
  httpStatus: number | null;
  businessCode: string | null;
  errorMessage: string;
  createdAt: string;
};

type NetworkErrorRecordDetail = NetworkErrorRecordSummary & {
  requestUrl: string;
  requestParams: unknown;
  response: unknown;
};

type NetworkErrorRecordPage = {
  items: NetworkErrorRecordSummary[];
  total: number;
  page: number;
  pageSize: number;
};

type NetworkErrorExportResult = {
  exported: boolean;
  filePath: string | null;
  count: number;
};

type DesktopFaultReportStats = {
  totalCount: number;
  recentSevenDaysCount: number;
  pendingCount: number;
  latestOccurredAt: number | null;
  lastReportedAt: number | null;
  pendingTraceCount?: number;
};

type DesktopFaultReportSubmitResult = {
  reportId: string | null;
  acceptedCount: number;
  duplicateCount: number;
  receivedCount: number;
  createdAt: number;
  remainingCount: number;
  uploadedTraceCount?: number;
  remainingTraceCount?: number;
};

type LogReadResult = {
  error: string | null;
  filePath: string | null;
  fileName: string | null;
  updatedAt: string | null;
  lines: string[];
};

type LogExportResult = {
  exported: boolean;
  filePath: string | null;
};

type BackServerConfig = {
  kgServer: string;
  wyServer: string;
  kwServer: string;
  kgProxy: string;
  wyProxy: string;
  kwProxy: string;
};

type MusicSearchParams = {
  source: SearchableMusicSource;
  keywords: string;
  page?: number;
  pageSize?: number;
  searchRoute?: "legacy" | "music-service";
  preview?: boolean;
};

type MusicSuggestParams = {
  keywords: string;
};

type PlaylistSearchParams = {
  source: "kg" | "wy" | import("../musicQuality/musicSourceRuntime").MusicServiceSource;
  keywords: string;
  page?: number;
  pageSize?: number;
};

type PlaylistTagsParams = {
  source: "kg" | "wy" | import("../musicQuality/musicSourceRuntime").MusicServiceSource;
};

type TopPlaylistParams = {
  source: "kg" | "wy" | import("../musicQuality/musicSourceRuntime").MusicServiceSource;
  categoryId?: string | number;
  cat?: string;
  order?: "hot" | "new";
  page?: number;
  pageSize?: number;
};

type TopSongsParams = {
  source: "kg";
};

type WyPersonalizedPlaylistParams = {
  limit?: number;
};

type WyPersonalizedNewSongParams = {
  limit?: number;
};

type OpenUrlParams = {
  url: string;
  mode?: "window" | "external";
};

type PlaylistDetailParams = {
  source: "kg" | "wy";
  id: string;
  publicOnly?: boolean;
  forceRefresh?: boolean;
};

type PlaylistTracksParams = {
  source: "kg" | "wy" | import("../musicQuality/musicSourceRuntime").MusicServiceSource;
  id: string;
  publicOnly?: boolean;
  expectedSessionKey?: string | null;
  forceRefresh?: boolean;
  offset?: number;
  page?: number;
  pageSize?: number;
};

type DynamicCoverParams = {
  source: "wy";
  id: string | number;
};

type MusicUrlParams = {
  source: SearchableMusicSource | "cloud";
  id: string;
  qualityKey?: string;
  quality?: string;
  br?: number;
  level?: string;
  musicServiceExtra?: Record<string, string>;
};

type MusicLyricParams = {
  source: PlayableMusicSource;
  id?: string;
  hash?: string;
  musicServiceExtra?: Record<string, string>;
  preview?: boolean;
};

type MusicLyricResult = {
  krc: string;
  lrc: string;
  tlyric?: string;
  romalrc?: string;
  ytlrc?: string;
  yromalrc?: string;
};

type DownloadTrackResult = {
  success: boolean;
  filePath?: string;
  cachePath?: string;
  metadataStatus: "embedded" | "sidecar" | "failed";
  message: string;
};

type DownloadTaskSnapshot = import("./download").DownloadTaskSnapshot;

type DownloadRecordItem = {
  id: number;
  source: string;
  songId: string;
  qualityKey: string;
  status: "queued" | "running" | "completed" | "failed";
  downloadDirectory: string;
  filePath?: string;
  cachePath?: string;
  metadataStatus: "embedded" | "sidecar" | "failed";
  metadataJsonPath?: string;
  lyricPath?: string;
  coverPath?: string;
  totalBytes?: number;
  receivedBytes?: number;
  completedAt?: string;
  payload: TrackSnapshot;
  message?: string;
  createdAt: string;
  updatedAt: string;
};

type CookieSource = "kg" | "wy";
type CookieLoginValidity = "valid" | "expired" | "unchecked";

type CookieAccountProfile = {
  source: CookieSource;
  loggedIn: boolean;
  hasCookie: boolean;
  validity: CookieLoginValidity;
  userId: string;
  nickname: string;
  avatar: string;
  isVip: boolean | null;
  expiresAt: string;
  raw?: unknown;
};

type CookieRefreshResult = {
  source: CookieSource;
  success: boolean;
  refreshed: boolean;
  message: string;
  profile?: CookieAccountProfile;
  lastRefreshAt?: string;
};

type CookieAutoRefreshState = {
  autoRefresh: boolean;
  refreshing: boolean;
  lastAttemptAt: number;
  lastSucceeded: boolean | null;
  lastFailedSources: (CookieSource | "qq")[];
};

type CookieBatchRefreshResult = {
  skipped: boolean;
  succeeded: boolean;
  failedSources: (CookieSource | "qq")[];
  results: (CookieRefreshResult | import("./webMusicAccount").QqRefreshResult)[];
  state: CookieAutoRefreshState;
};

type KgQrLoginSnapshot = {
  loginId: string;
  qrcodeImg: string;
  qrUrl?:string;
};

type KgQrLoginStatus = {
  status: "waiting" | "confirming" | "expired" | "success" | "failed";
  message?: string;
  nickname?: string;
  avatar?: string;
  saved: boolean;
};

type WyLoginWindowResult = {
  saved: boolean;
  hasMusicU: boolean;
};

type CookieDebugApiResult = {
  source: CookieSource;
  endpoint: string;
  httpStatus: number;
  ok: boolean;
  cookieHeaderForNextRequest: string;
  body: unknown;
};

type CookieFileExportResult = {
  exported: boolean;
  directory: string | null;
  exportedFiles: string[];
  skippedFiles: string[];
};

type SyncState = {
  identityRevision: number;
  userId: string;
  seededAccountId: string;
  lastVersion: number;
  lastSyncAt: string;
  lastError: string;
};

type ShareType = "song" | "playlist";

type SharePublicRecord = {
  uuid: string;
  type: ShareType;
  source: string;
  sourceId: string;
  title: string;
  description: string;
  coverUrl: string;
  rawJson: Record<string, unknown>;
  sharer: {
    id: string;
    username: string;
    nickname?: string;
    avatarUrl: string;
  };
  createdAt: number;
  updatedAt: number;
  accessCount: number;
  valid: boolean;
};

type ShareCreateResult = {
  uuid: string;
  shareUrl: string;
  appUrl: string;
  share: SharePublicRecord;
};

type ShortcutAction =
  | "prev"
  | "next"
  | "play-toggle"
  | "lyric-lock"
  | "lyric-unlock"
  | "favorite-song";

type ShortcutSetting = {
  enabled: boolean;
  global: boolean;
  bindings: Record<ShortcutAction, string>;
};

type ShortcutRegistrationResult = {
  action: ShortcutAction;
  accelerator: string;
  registered: boolean;
  reason?: string;
};

type CustomSourceRegistry = import("../../electron/customSource/types").Registry;
type CustomSourceRecord = import("../../electron/customSource/types").ScriptRecord;
type CustomSourceCapability = import("../../electron/customSource/types").Capability;
type CustomSourceMode = import("../../electron/customSource/types").ProviderMode;
type CustomSourcePreview = {token:string;metadata:import("../../electron/customSource/types").ScriptMetadata;sha256:string;bytes:number};

type ElectronIpcApi = {
  customSourceList(): Promise<CustomSourceRegistry>;
  customSourceConfigureDownload(mode:CustomSourceMode): Promise<CustomSourceRegistry>;
  customSourceConfigure(enabled:boolean,mode:CustomSourceMode): Promise<CustomSourceRegistry>;
  customSourceSetEnabled(id:string,enabled:boolean): Promise<CustomSourceRegistry>;
  customSourceReorder(ids:string[]): Promise<CustomSourceRegistry>;
  customSourcePreviewFile(updateId?:string): Promise<CustomSourcePreview|null>;
  customSourcePreviewUrl(url:string,updateId?:string): Promise<CustomSourcePreview>;
  customSourceCheckUpdate(id:string): Promise<CustomSourcePreview>;
  customSourcePreviewRollback(id:string): Promise<CustomSourcePreview>;
  customSourceConfirm(token:string): Promise<CustomSourceRecord>;
  customSourceCancel(token:string): Promise<void>;
  customSourceDelete(id:string): Promise<CustomSourceRegistry>;
  customSourceReadCode(id:string): Promise<string>;
  customSourceTest(id:string): Promise<CustomSourceCapability[]>;
  customSourceExport(id:string): Promise<boolean>;
  onCustomSourceChanged(callback:(revision:number)=>void): ()=>void;
  minimizeWindow: () => void;
  maximizeWindow: () => void;
  closeWindow: () => void;
  hideWindow: () => void;
  reloadWindow: () => void;
  restartApp: () => void;
  openDevTools: () => void;
  openUrl: (payload: OpenUrlParams) => Promise<boolean>;
  executeWindowAction: (uri:string) => Promise<boolean>;
  getDiscoverPage: () => Promise<import("./sidebarMenu").WebHostPrepareResult>;
  getDiscoverLayout: () => Promise<import("./discoverNative").DiscoverNativeLayout>;
  redeemCode: (code: string) => Promise<import("./redemption").RedemptionResult>;
  getRedemptionHistory: (payload?: { offset?: number; limit?: number }) => Promise<import("./redemption").RedemptionHistoryPage>;
  getRedeemRule: () => Promise<string>;
  getCheckinStatus: () => Promise<import("./discoverNative").CheckinStatus>;
  submitCheckin: () => Promise<import("./discoverNative").CheckinSubmitResult>;
  getExtraQuotaHistory: (payload?: { offset?: number; limit?: number }) => Promise<import("./discoverNative").ExtraQuotaHistoryPage>;
  getCheckinHistory: (payload?: { offset?: number; limit?: number }) => Promise<import("./discoverNative").CheckinHistoryPage>;
  getSongDownloadQuota: () => Promise<import("./download").SongDownloadQuotaSnapshot>;
  getKgHotSearch: () => Promise<any>;
  prepareWebHostPage: (url: string) => Promise<import("./sidebarMenu").WebHostPrepareResult>;
  syncWebHostTheme: (theme: boolean | import("./sidebarMenu").WebHostThemeState) => Promise<boolean>;
  resolveWebHostH5Url: (routePath: string) => Promise<string>;
  onWebHostAction: (callback:(id:string)=>void)=>()=>void;
  claimWebHostAction: (id:string)=>Promise<string|null>;
  finishWebHostAction: (id:string,result:import("../action/protocol").ActionResult)=>void;
  onWebHostNavigateBack: (callback: () => void) => () => void;
  onWebHostSetTitle: (callback: (title: string) => void) => () => void;
  onWebHostOpenInApp: (callback: (payload: import("./sidebarMenu").WebHostOpenRoutePayload) => void) => () => void;
  notifyStartupReady: () => void;
  isStartupWindowRevealed?: () => Promise<boolean>;
  onStartupWindowRevealed?: (callback: () => void) => () => void;
  getUpdaterState: () => Promise<UpdaterState>;
  checkForUpdates: (options?: { manual?: boolean }) => Promise<UpdaterState>;
  simulateCheckForUpdates: () => Promise<UpdaterState>;
  downloadUpdate: (options?: { route?: UpdaterDownloadRoute }) => Promise<UpdaterState>;
  quitAndInstallUpdate: () => Promise<void>;
  onUpdaterState: (callback: (state: UpdaterState) => void) => () => void;
  onHideWindow: (cb: () => void) => () => void;
  onWindowMinimized: (cb: () => void) => () => void;
  onWindowMaximized: (callback: () => void) => () => void;
  onWindowUnmaximized: (callback: () => void) => () => void;
  onLyricWindowStatus: (callback: (status: boolean) => void) => () => void;

  log: (message: unknown) => Promise<boolean>;
  reportError: (error: unknown, context?: Record<string, unknown>) => Promise<boolean>;
  getLogs: (date?: Date | string) => Promise<LogReadResult>;
  getRecentLogs: (limit?: number) => Promise<LogReadResult>;
  exportRecentLog: () => Promise<LogExportResult>;
  openLogsDir: () => Promise<boolean>;

  openLyricWindow: () => Promise<unknown>;
  closeLyricWindow: () => Promise<boolean>;
  toggleLyricWindow: () => Promise<unknown>;
  getDesktopLyricSnapshot: () => Promise<DesktopLyricSnapshot>;
  syncDesktopLyricClock: (clock: DesktopLyricClockSync) => void;
  setDesktopLyricPayload: (payload: DesktopLyricPayload) => void;
  patchDesktopLyricSetting: (patch: DesktopLyricSettingPatch) => void;
  onDesktopLyricSettingChanged: (callback: (setting: DesktopLyricSettingV2) => void) => () => void;
  setDesktopLyricLocked: (locked: boolean) => void;
  changeCurrentSong: (currentSong: (TrackSnapshot & { url?: string }) | null) => void;
  releaseLocalPlayback: (song: { id: string; source: string; url?: string }) => void;
  commitLocalPlayback: (song: { id: string; source: string; url?: string }) => Promise<void>;
  isPlaying: (isPlaying: boolean) => void;
  updateTime: (t: number) => void;
  mediaControl?: (action: "play" | "pause" | "next" | "prev" | "previous", data?: unknown) => void;
  setLyrics: (lyric: { type: "krc" | "lrc"; data: string }) => void;
  setLyricStyle: (config: WindowLyricSettingValue) => void;
  lockLyric: (lock: boolean) => void;
  onLyricLockedStatus: (callback: (locked: boolean) => void) => () => void;
  onBoundsChanged: (callback: (bounds: { width: number; height: number }) => void) => () => void;
  onMediaControl: (
    callback: (action: "play" | "pause" | "next" | "prev", ...args: any[]) => void
  ) => () => void;

  getAppVersion: () => Promise<string>;
  getBootstrapConfig: () => Promise<BootstrapConfig>;
  getLoginPageNotice: () => Promise<LoginPageNotice | null>;
  getStartupServiceState: () => Promise<StartupServiceState>;
  refreshDesktopStartup?: (reconnect?: boolean) => Promise<{ refreshed: boolean; skipped?: boolean; blocked?: boolean; accountBanMessage?: string; reason?: string }>;
  refreshUserPermissions?: () => Promise<BootstrapConfig | null>;
  onRuntimeConfigChanged?: (callback: () => void) => () => void;
  getRuntimeEndpoints: (fresh?: boolean) => Promise<BackServerConfig>;
  getAnnouncements: (options?: { forceRefresh?: boolean }) => Promise<Announcement[]>;
  getSidebarMenu: (options?: { forceRefresh?: boolean }) => Promise<import("./sidebarMenu").PublicSidebarMenuConfig>;
  markAnnouncementRead: (id: string) => Promise<AnnouncementReadResult>;
  getAboutInfo: () => Promise<AboutInfo>;
  getAppShare: () => Promise<AppShareResult>;
  submitFeedback: (payload: FeedbackPayload & {includeDiagnosticLogs?:boolean}) => Promise<{ id: string; createdAt: string;diagnosticStatus?:"not_requested"|"uploaded"|"empty"|"failed" }>;
  listFeedback: (payload?: { offset?: number; limit?: number }) => Promise<ClientFeedbackListResult>;
  getFeedbackDetail: (id: string) => Promise<ClientFeedbackItem>;
  getFeedbackFormConfig: () => Promise<FeedbackFormConfig>;
  markFeedbackRepliesRead: (payload: { ids: string[] }) => Promise<number>;
  takeUnreadFeedbackReplies: (consume?: boolean, fresh?: boolean) => Promise<UnreadFeedbackReplies | null>;
  getAccountSession: () => Promise<AccountSession>;
  uploadAccountAvatar: (data?: ArrayBuffer) => Promise<AccountAvatarUploadResult>;
  refreshAccountSession: (options?: { forceNetwork?: boolean }) => Promise<AccountSession>;
  logoutAccount: () => Promise<AccountSession>;
  sendAccountEmailCode: (payload: AccountEmailCodePayload) => Promise<AccountEmailCodeResult>;
  sendAccountPhoneResetCode: (payload: { phone: string }) => Promise<AccountEmailCodeResult>;
  loginAccountByPassword: (payload: AccountPasswordLoginPayload) => Promise<AccountSession>;
  loginAccountByCode: (payload: AccountCodeLoginPayload) => Promise<AccountSession>;
  registerAccount: (payload: AccountRegisterPayload) => Promise<AccountSession>;
  listUnreadDirectMessages: () => Promise<DirectMessageUnreadPage>;
  dismissDirectMessage: (id: string) => void;

  // 联系作者 IM
  getImConfig: () => Promise<import("./im").ImUserConfigDto>;
  ensureImAuthorConversation: () => Promise<import("./im").ImEnsureAuthorConversationResult>;
  listImConversations: (params?: {
    offset?: number;
    limit?: number;
    archived?: boolean;
    keyword?: string;
  }) => Promise<import("./im").ImPaginatedConversations>;
  listImMessages: (params: {
    conversationId: string;
    offset?: number;
    limit?: number;
    snapshotSeq?: number;
    afterSeq?: number;
  }) => Promise<import("./im").ImMessagesPageDto>;
  sendImMessage: (params: {
    conversationId: string;
    clientMessageId: string;
    content?: string;
    messageType?: import("./im").ImMessageType;
    fileId?: string;
    isOriginal?: boolean;
  }) => Promise<import("./im").ImSendMessageResultDto>;
  moderateImMessage: (params: {
    conversationId: string;
    messageId: string;
    action: import("./im").ImMessageModerationAction;
  }) => Promise<import("./im").ImModerateMessageResultDto>;
  markImConversationRead: (params: {
    conversationId: string;
    throughSeq: number;
  }) => Promise<import("./im").ImMarkReadResultDto>;
  getImUnreadSummary: () => Promise<import("./im").ImUnreadSummaryDto>;
  muteImUser: (params: {
    userId: string;
    mutedUntil?: number | null;
    reason?: string;
  }) => Promise<import("./im").ImMuteInfo & { userId: string }>;
  unmuteImUser: (userId: string) => Promise<{ userId: string; removed: boolean }>;
  getImUserDetail: (userId: string) => Promise<import("./im").ImUserDetailDto>;
  connectImSocket: () => Promise<{ ok: boolean; msg?: string }>;
  disconnectImSocket: () => Promise<boolean>;
  syncImSocket: (params?: { offset?: number; limit?: number }) => Promise<import("./im").ImSocketAck<import("./im").ImSyncAckData>>;
  setImViewState: (payload: { modalOpen?: boolean; activeConversationId?: string }) => void;
  pickImLocalFile: () => Promise<{ filePath: string; fileName: string; fileSize: number; mimeType: string } | null>;
  uploadImAttachment: (input: {
    uploadId: string;
    conversationId: string;
    kind: "image" | "file";
    fileName: string;
    mimeType: string;
    data?: ArrayBuffer;
    filePath?: string;
    sendOriginal?: boolean;
    policy?: Partial<import("./im").ImAttachmentPolicyDto> | null;
  }) => Promise<import("./im").ImAttachmentUploadResult>;
  handleImAttachmentFileAction: (params: {
    url: string;
    fileName: string;
    fileId?: string;
    action: "open" | "reveal" | "save-as";
  }) => Promise<{ ok: boolean; path?: string; canceled?: boolean }>;
  onImConnection: (callback: (event: import("./im").ImConnectionEvent) => void) => () => void;
  onImEvent: (callback: (payload: import("./im").ImServerPushEvent) => void) => () => void;
  onImUploadProgress: (callback: (payload: import("./im").ImUploadProgressEvent) => void) => () => void;
  onImOpenConversation: (callback: (payload: { conversationId: string }) => void) => () => void;
  onImInAppNotify: (callback: (payload: import("./im").ImInAppNotifyPayload) => void) => () => void;
  sendProfileEmailCode: (payload: { email: string }) => Promise<AccountEmailCodeResult>;
  sendProfilePhoneCode: (payload: { phone: string }) => Promise<AccountEmailCodeResult>;
  updateAccountProfile: (payload: AccountProfileUpdatePayload) => Promise<AccountSession>;
  changeAccountPassword: (payload: AccountPasswordChangePayload) => Promise<{ updated: boolean }>;
  resetAccountPassword: (payload: AccountPasswordResetPayload) => Promise<{ updated: boolean }>;
  getSyncState: () => Promise<SyncState>;
  syncNow: () => Promise<SyncState>;
  clearSyncState: () => Promise<SyncState>;
  notifySyncNetworkOnline?: () => Promise<void>;
  onSyncChanged: (callback: (state: SyncState) => void) => () => void;
  onMineLibraryChanged: (callback: () => void) => () => void;
  createShare: (payload: { type: ShareType; rawJson: unknown }) => Promise<ShareCreateResult>;
  getPublicShare: (uuid: string) => Promise<SharePublicRecord>;
  onExternalShareInvite: (
    callback: (invite: ExternalShareInvite) => void
  ) => () => void;
  searchMusic: <T = any>(payload: MusicSearchParams) => Promise<T>;
  searchSuggest: (payload: MusicSuggestParams) => Promise<string[]>;
  searchPlaylists: <T = any>(payload: PlaylistSearchParams) => Promise<T>;
  parseOnlinePlaylist: (payload: { source: import("../musicQuality/musicSourceRuntime").MusicServiceSource; link: string }) => Promise<{ playlist: import("./song").CommonPlaylist; songs: import("./song").Song[]; sessionKey?: string | null }>;
  getPlaylistSessionKey: (source: "qq" | "wy") => Promise<string | null>;
  getKgPlaylistTags: <T = any>() => Promise<T>;
  getPlaylistTags: <T = any>(payload: PlaylistTagsParams) => Promise<T>;
  getTopPlaylists: <T = any>(payload: TopPlaylistParams) => Promise<T>;
  getTopSongs: <T = any>(payload: TopSongsParams) => Promise<T>;
  listSongComments: (payload: import("./songComments").CommentRequest) => Promise<import("./songComments").CommentPage>;
  writeSongComment: (payload: import("./songComments").CommentWriteRequest) => Promise<import("./songComments").CommentWriteResult>;
  listCommentAccounts: () => Promise<import("./songComments").CommentAccountChoice[]>;
  resolveKgCommentId: (payload: import("./songComments").KgCommentIdentity) => Promise<string | null>;
  resolveQqCommentId: (payload: import("./songComments").QqCommentIdentity) => Promise<string | null>;
  getWyPersonalizedPlaylists: <T = any>(payload?: WyPersonalizedPlaylistParams) => Promise<T>;
  getWyPersonalizedNewSongs: <T = any>(payload?: WyPersonalizedNewSongParams) => Promise<T>;
  getKgDailyRecommend: <T = any>(platform?: string) => Promise<T>;
  getHomeRecommendations: <T = any>(forceRefresh?: boolean) => Promise<T>;
  getPlaylistDetail: <T = any>(payload: PlaylistDetailParams) => Promise<T>;
  getPlaylistTracks: <T = any>(payload: PlaylistTracksParams) => Promise<T>;
  getDynamicCover: <T = any>(payload: DynamicCoverParams) => Promise<T>;
  getDownloadSongQualities: (payload: import("./songDownloadQualities").SongDownloadQualityParams) => Promise<import("./songDownloadQualities").SongDownloadQualityResult>;
  getKgLiteSongQualities: (payload: import("./kgLite").KgLiteSongQualitiesParams) => Promise<import("./kgLite").KgLiteSongQualitiesDto>;
  resolveMusicUrl: <T = any>(payload: MusicUrlParams) => Promise<T>;
  onPlaybackQualityChanged: (callback: (change: { cacheKey: string; url: string; qualityKey: string }) => void) => () => void;
  onGuestPlaybackQuota: (callback: (failure: import("@/composables/useGuestPlaybackQuota").GuestPlaybackQuotaFailure & { cacheKey: string }) => void) => () => void;
  resolvePlayableUrl: (track: TrackSnapshot | {
    source: PlayableMusicSource;
    urlParam?: string;
    id?: string;
    filePath?: string;
    qualityKey?: string;
    quality?: string;
    br?: number;
    level?: string;
    name?: string;
    singer?: string;
    album?: string;
    duration?: number;
    durationMs?: number;
    listenTogetherActive?: boolean;
    triggerReason?: string;
    excludedCandidates?: string[];
    forceOriginalSource?: boolean;
    allowFallback?: boolean;
    kgMixSongId?: string;
  }) => Promise<
    | {
        url: string;
        qualityKey?: string;
        actualSource?: string;
        actualSongId?: string;
        isSwitched?: boolean;
        fromCache?: boolean;
      }
    | { noAvailableSource: true; originExhausted?: boolean; message: string }
    | import("@/composables/useGuestPlaybackQuota").GuestPlaybackQuotaFailure
  >;
  fetchLyrics: (payload: MusicLyricParams) => Promise<MusicLyricResult>;
  extraOpenWebLogin: (source: import("./webMusicAccount").ExtraWebMusicSource) => Promise<{saved:boolean} & import("./webMusicAccount").WebMusicAccountStatus>;
  extraWebLoginStatus: (source: import("./webMusicAccount").ExtraWebMusicSource) => Promise<import("./webMusicAccount").WebMusicAccountStatus>;
  extraClearWebLogin: (source: import("./webMusicAccount").ExtraWebMusicSource) => Promise<import("./webMusicAccount").WebMusicAccountStatus>;
  qqOpenWebLogin: () => Promise<{ saved: boolean } & import("./webMusicAccount").QqWebStatus>;
  qqWebLoginStatus: () => Promise<import("./webMusicAccount").QqWebStatus>;
  qqRefreshWebLogin: () => Promise<import("./webMusicAccount").QqRefreshResult>;
  qqClearWebLogin: () => Promise<import("./webMusicAccount").QqWebStatus>;
  getQqPlaylistCandidates: (refresh?: boolean) => Promise<{ sessionKey: string | null; items: import("./song").CommonPlaylist[] | null }>;
  getUserCookie: (source: CookieSource) => Promise<string>;
  clearUserCookie: (source: CookieSource) => Promise<boolean>;
  kgSendCaptcha: <T = any>(payload: { mobile: string }) => Promise<T>;
  kgLoginWithCode: (payload: { mobile: string; code: string; selectedUserid?:string }) => Promise<CookieAccountProfile | {state:"select_account";candidates:{userid:string;nickname:string}[]}>;
  kgCancelLocalLogin: () => Promise<void>;
  kgStartQrLogin: () => Promise<KgQrLoginSnapshot>;
  kgCheckQrLogin: (payload: { loginId: string }) => Promise<KgQrLoginStatus>;
  wyOpenLoginWindow: (payload: { mode: "pc" | "mobile" }) => Promise<WyLoginWindowResult>;
  conceptVipList: (scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipAccountView[]>;
  klImportChoices: (scope:"auto"|"personal") => Promise<import("./conceptVip").KlImportChoice[]>;
  klImportAccount: (scope:"auto"|"personal",uid:string,from:string,to:string|null) => Promise<boolean>;
  conceptVipStartQr: (uid?:string,scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipQrView>;
  conceptVipPollQr: (id:string,scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipQrView>;
  conceptVipCancelQr: (id?:string,scope?:"auto"|"personal") => Promise<void>;
  conceptVipSmsSend: (mobile: string, uid?: string,scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipSmsSendResult>;
  conceptVipSmsVerify: (code: string, selectedUserid?: string,scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipSmsVerifyResult>;
  conceptVipSmsCancel: (scope?:"auto"|"personal") => Promise<void>;
  conceptVipRemove: (uid:string,scope?:"auto"|"personal") => Promise<import("./conceptVip").ConceptVipAccountView[]>;
  conceptVipQuery: (uid:string) => Promise<import("./conceptVip").ConceptVipVipView>;
  conceptVipHistory: (uid:string) => Promise<import("./conceptVip").ConceptVipHistoryView>;
  conceptVipVerifyReceipt: (uid:string) => Promise<import("./conceptVip").ConceptVipReceiptView>;
  conceptVipBindDevice: (uid:string) => Promise<"bound"|"already_bound"|"busy"|"unconfirmed"|"stale">;
  conceptVipMonitorView: () => Promise<import("./conceptVip").ConceptVipMonitorData>;
  conceptVipMonitorSettings: (settings:import("./conceptVip").ConceptVipMonitorSettings) => Promise<import("./conceptVip").ConceptVipMonitorData>;
  conceptVipRunCheckin: (uids: string[]) => Promise<import("./conceptVip").ConceptVipCheckinOutcome[]>;
  conceptVipCancelCheckin: () => Promise<boolean>;
  conceptVipRunState: () => Promise<import("./conceptVip").ConceptVipRunState>;
  conceptVipTodayRecords: () => Promise<Record<string, import("./conceptVip").ConceptVipDailyRecord>>;
  conceptVipLogsToday: () => Promise<import("./conceptVip").ConceptVipLogEvent[]>;
  conceptVipLogsClear: () => Promise<void>;
  conceptVipCalendarMonth: (uid: string, month: string) => Promise<import("./conceptVip").ConceptVipDailyRecord[]>;
  conceptVipCalendarSync: (uid: string, month?: string) => Promise<number>;
  conceptVipAutoSettingsGet: () => Promise<import("./conceptVip").ConceptVipAutoSettings>;
  conceptVipAutoSettingsSave: (settings: import("./conceptVip").ConceptVipAutoSettings) => Promise<import("./conceptVip").ConceptVipAutoSettings>;
  onConceptVipLogEvent: (cb: (event: import("./conceptVip").ConceptVipLogEvent) => void) => () => void;
  onConceptVipLogsCleared: (cb: () => void) => () => void;
  onConceptVipRunState: (cb: (state: import("./conceptVip").ConceptVipRunState) => void) => () => void;
  onConceptVipCheckinCompleted: (
    cb: (payload: import("./conceptVip").ConceptVipCheckinCompletedPayload) => void,
  ) => () => void;
  onConceptVipOpenPage: (cb: () => void) => () => void;
  conceptVipRefreshStates: () => Promise<Record<string, import("./conceptVip").ConceptVipRefreshState>>;
  conceptVipRefreshToken: (uid: string) => Promise<import("./conceptVip").ConceptVipRefreshFlowResult>;
  contributionCapabilities: () => Promise<import("./credentialContribution").ContributionCapabilities>;
  discoverContributionLeaderboard: () => Promise<import("./credentialContribution").ContributionLeaderboard | null>;
  contributionLeaderboard: () => Promise<import("./credentialContribution").ContributionLeaderboard | null>;
  contributionStart: (input: import("./credentialContribution").ContributionStart) => Promise<import("./credentialContribution").ContributionSession>;
  contributionStatus: (id: string, retry?:boolean) => Promise<import("./credentialContribution").ContributionSession>;
  contributionSendSms: (id: string, phone: string) => Promise<import("./credentialContribution").ContributionSession>;
  contributionVerifySms: (id: string, code: string, selectedUserid?:string) => Promise<import("./credentialContribution").ContributionSession>;
  contributionCancel: (id: string) => Promise<import("./credentialContribution").ContributionSession | { canceled: boolean }>;
  contributionRewards: (offset: number, source?: import("./credentialContribution").ContributionSource | "") => Promise<import("./credentialContribution").RewardPage>;
  listMyCookieContributions: (offset: number) => Promise<import("./credentialContribution").ContributionMinePage>;
  withdrawCookieContribution: (id:string,userId:string) => Promise<{withdrawn:boolean}>;
  getCookieAccountProfile: (payload: { source: CookieSource }) => Promise<CookieAccountProfile>;
  refreshCookieAccount: (payload: { source: CookieSource }) => Promise<CookieRefreshResult>;
  getCookieRefreshState: () => Promise<CookieAutoRefreshState>;
  setCookieAutoRefresh: (enabled: boolean) => Promise<CookieAutoRefreshState>;
  refreshAllCookieAccounts: () => Promise<CookieBatchRefreshResult>;
  klPersonalProfile: () => Promise<{
    hasCookie: boolean;
    validity: "valid" | "expired" | "unchecked";
    userId: string;
    nickname: string;
    avatar: string;
    isVip: boolean | null;
    checkedAt: number;
  }>;
  klPersonalClear: () => Promise<boolean>;
  thirdPartyLoginStart: (payload: { source: "kg" | "kg-lite" | "wy" | "qq"; method: "qr" | "sms" }) => Promise<import("../../electron/login/unifiedLoginService").PublicLoginSessionView>;
  thirdPartyLoginPoll: (sessionId: string) => Promise<import("../../electron/login/unifiedLoginService").PublicLoginSessionView>;
  thirdPartyLoginSendSms: (payload: { sessionId: string; phone: string }) => Promise<import("../../electron/login/unifiedLoginService").PublicLoginSessionView>;
  thirdPartyLoginVerifySms: (payload: { sessionId: string; code: string; selectedUserid?: string }) => Promise<import("../../electron/login/unifiedLoginService").PublicLoginSessionView>;
  thirdPartyLoginCancel: (sessionId: string) => Promise<{ canceled: boolean }>;
  getCookieDebugUserInfo: (source: CookieSource) => Promise<CookieDebugApiResult>;
  exportCookieFiles: () => Promise<CookieFileExportResult>;
  getCookieUserPlaylists: <T = any>(payload: {
    source: CookieSource;
    page?: number;
    pageSize?: number;
    uid?: string | number;
    offset?: number;
  }) => Promise<T>;
  getWyCloudSongs: <T = any>(payload: {
    page?: number;
    pageSize?: number;
    offset?: number;
  }) => Promise<T>;
  startDownloadTask: (payload: {
    song: TrackSnapshot;
    qualityKey?: string;
    directory: string;
  }) => Promise<DownloadTaskSnapshot>;
  enqueueDownloads: (items: import("./download").DownloadEnqueueItem[], options?: import("./download").DownloadEnqueueOptions) => Promise<import("./download").DownloadEnqueueResult>;
  pauseDownload: (id: string) => Promise<DownloadTaskSnapshot>;
  resumeDownload: (id: string) => Promise<DownloadTaskSnapshot>;
  pauseAllDownloads: () => Promise<DownloadTaskSnapshot[]>;
  resumeAllDownloads: () => Promise<DownloadTaskSnapshot[]>;
  cancelDownload: (id: string) => Promise<DownloadTaskSnapshot>;
  retryDownload: (id: string) => Promise<DownloadTaskSnapshot>;
  getDownloadDetail: (id: string) => Promise<import("./download").DownloadDetail>;
  selectDownloadTaskDirectory: (id: string) => Promise<import("./download").DownloadTaskSnapshot | null>;
  previewDownloadDelete: (input: { targets?: import("./download").DownloadFileTarget[]; all?: boolean }) => Promise<import("./download").DownloadDeletePreview>;
  deleteDownloads: (input: { previewId: string; deleteFiles: boolean; confirmed?: boolean }) => Promise<import("./download").DownloadDeleteResult>;
  getDownloadFileDetail: (target: import("./download").DownloadFileTarget) => Promise<import("./download").DownloadFileDetail>;
  revealDownloadFile: (target: import("./download").DownloadFileTarget) => Promise<void>;
  openDownloadDirectory: (target: import("./download").DownloadFileTarget) => Promise<void>;
  repairDownloadFile: (target: import("./download").DownloadFileTarget) => Promise<import("./download").DownloadFileDetail>;
  repairDownloadFiles: (targets: import("./download").DownloadFileTarget[]) => Promise<import("./download").DownloadBatchRepairResult>;
  listDownloadFiles: () => Promise<import("./download").DownloadFileSnapshot[]>;
  listDownloadTasks: () => Promise<DownloadTaskSnapshot[]>;
  listDownloadRecords: () => Promise<DownloadRecordItem[]>;
  listDownloadedSongs: () => Promise<TrackSnapshot[]>;
  onDownloadChanged: (callback: (event: import("./download").DownloadChangeEvent) => void) => () => void;

  onRequestCacheStale: (callback: () => void) => () => void;
  getLibraryBackupCounts: () => Promise<import("../settings/dataManagementTypes").LibraryBackupCounts & {identityRevision:number}>;
  exportLibraryBackup: () => Promise<import("../settings/dataManagementTypes").LibraryBackupCounts|null>;
  previewLibraryBackup: () => Promise<import("../settings/dataManagementTypes").LibraryBackupPreview|null>;
  restoreLibraryBackup: (confirmationId:string) => Promise<import("../settings/dataManagementTypes").LibraryRestoreResult>;
  clearLocalBackupLibrary: (revision:number) => Promise<boolean>;
  getStorageBreakdown: () => Promise<import("../settings/dataManagementTypes").StorageSnapshot>;
  clearStorageCategory: (category:import("../settings/dataManagementTypes").StorageCategory,revision:number) => Promise<import("../settings/dataManagementTypes").StorageSnapshot>;
  clearAllStorageCaches: (revision:number) => Promise<import("../settings/dataManagementTypes").StorageSnapshot>;
  getImageCacheStatus: () => Promise<{ usedBytes: number; maxBytes: number; entryCount: number; directory: string }>;
  isImageCached: (url: string) => Promise<boolean>;
  readCachedImage: (url: string) => Promise<{ bytes: Uint8Array; contentType: string } | null>;
  fetchCachedImage: (url: string, forceRefresh?: boolean) => Promise<{ bytes: Uint8Array; contentType: string } | null>;
  evictCachedImage: (url: string) => Promise<boolean>;
  clearImageCache: () => Promise<{ usedBytes: number; maxBytes: number; entryCount: number; directory: string }>;
  getRequestCacheStatus: () => Promise<{ localEnabled: boolean; enabled: boolean; bytes: number; entries: number; hits: number; misses: number; coalesced: number; staleHits: number }>;
  clearRequestCache: (operation?: string) => ReturnType<ElectronIpc["getRequestCacheStatus"]>;
  setRequestCacheEnabled: (enabled: boolean) => ReturnType<ElectronIpc["getRequestCacheStatus"]>;
  getMediaCacheStatus: () => Promise<MediaCacheStatusValue>;
  listMediaCacheSongs: (keyword:string,offset:number,limit:number)=>Promise<{total:number;list:{cacheKey:string;source:string;songId:string;qualityKey:string;name:string;singer:string;album:string;status:"ready"|"partial";cachedBytes:number;totalBytes:number;hitCount:number;lastAccessedAt:string}[]}>;
  refreshMediaCachePolicy: () => Promise<MediaCacheStatusValue>;
  clearMediaCache: () => Promise<MediaCacheStatusValue>;

  getSetting: <T = unknown>(key: string) => Promise<SettingRecord<T> | null>;
  setSetting: (key: string, value: unknown, version?: number) => Promise<SettingRecord | null>;
  deleteSetting: (key: string) => Promise<boolean>;
  selectDirectory: (title?: string) => Promise<string | null>;
  selectPlaylistCover: () => Promise<import("./playlistCover").PlaylistCoverSelection | null>;
  // 本机封面管理（独立于下载 IPC）
  selectManagedPlaylistCover: () => Promise<import("./playlistCover").PlaylistCoverSelection | null>;
  importManagedPlaylistCover: (data: ArrayBuffer) => Promise<import("./playlistCover").PlaylistCoverSelection>;
  savePlaylistEdit: (input: import("./playlistCover").PlaylistEditInput) => Promise<UserPlaylistItem>;
  retryPlaylistCover: (input: { playlistId: string; identityRevision: number }) => Promise<void>;
  compressCoverImage: (data: ArrayBuffer) => Promise<ArrayBuffer>;
  importBackgroundImage: (data: ArrayBuffer) => Promise<string>;
  selectBackgroundImage: () => Promise<string | null>;
  selectBackgroundImages: () => Promise<string[]>;
  deleteBackgroundImage: (fileUrl: string) => Promise<boolean>;
  applyShortcutSetting: (setting: ShortcutSetting) => Promise<ShortcutRegistrationResult[]>;
  onShortcutTrigger: (callback: (action: ShortcutAction) => void) => () => void;
  addSearchHistory: (payload: { keyword: string; source?: string | null }) => Promise<SearchHistoryItem | null>;
  listSearchHistory: (limit?: number) => Promise<SearchHistoryItem[]>;
  clearSearchHistory: () => Promise<boolean>;
  deleteSearchHistory: (id: number) => Promise<boolean>;
  addPlayHistory: (track: any) => Promise<PlayHistoryItem | null>;
  listPlayHistory: (limit?: number) => Promise<PlayHistoryItem[]>;
  listPersonalCloud:(source:import('./personalCloud').PersonalCloudSource,page:number)=>Promise<import('./personalCloud').PersonalCloudPage>;
  downloadPersonalCloud:(source:import('./personalCloud').PersonalCloudSource,id:string)=>Promise<boolean>;
  deletePersonalCloud:(source:import('./personalCloud').PersonalCloudSource,id:string)=>Promise<boolean>;
  personalCloudUploadEnabled:()=>Promise<boolean>;
  uploadPersonalCloud:(source:import('./personalCloud').PersonalCloudSource)=>Promise<import('./personalCloud').PersonalCloudUploadQueue|null>;
  deletePersonalCloudMany:(source:import('./personalCloud').PersonalCloudSource,ids:string[])=>Promise<import('./personalCloud').PersonalCloudDeleteResult>;
  getPersonalCloudUploadQueue:(source:import('./personalCloud').PersonalCloudSource)=>Promise<import('./personalCloud').PersonalCloudUploadQueue|null>;
  controlPersonalCloudUpload:(source:import('./personalCloud').PersonalCloudSource,id:string,action:import('./personalCloud').PersonalCloudUploadAction)=>Promise<import('./personalCloud').PersonalCloudUploadQueue>;
  listQueueHistory:(revision:number)=>Promise<(QueueSnapshot & {id:string;currentSong?:{source:string;id:string};positionSeconds?:number;playNextQueue?:TrackSnapshot[]})[]>;
  clearQueueHistory:(revision:number)=>Promise<boolean>;
  deleteQueueHistory:(id:string,revision:number)=>Promise<boolean>;
  updateQueueHistoryPosition:(song:{source:string;id:string},position:number,revision:number)=>Promise<void>;
  getQueueSnapshot: () => Promise<QueueSnapshot>;
  saveQueueSnapshot: (snapshot: { currentIndex: number; queue: any[];currentSong?:{source:string;id:string};positionSeconds?:number;playNextQueue?:any[] },revision?:number) => Promise<QueueSnapshot>;
  getLibrarySort: (scope: string) => Promise<import("../utils/librarySort").LibrarySortState>;
  setLibrarySort: (input: import("../utils/librarySort").LibrarySortWrite) => Promise<import("../utils/librarySort").LibrarySortState>;
  listFavoriteSongs: () => Promise<FavoriteSongItem[]>;
  addFavoriteSong: (track: TrackSnapshot) => Promise<FavoriteSongItem | null>;
  ensureFavoriteSong: (track: TrackSnapshot) => Promise<{ added: boolean }>;
  removeFavoriteSong: (payload: { source: string; id: string }) => Promise<boolean>;
  toggleFavoriteSong: (track: TrackSnapshot) => Promise<{ collected: boolean; item: FavoriteSongItem | null }>;
  containsFavoriteSong: (payload: { source: string; id: string }) => Promise<boolean>;
  listFavoritePlaylists: () => Promise<FavoritePlaylistItem[]>;
  addFavoritePlaylist: (playlist: PlaylistSnapshot) => Promise<FavoritePlaylistItem | null>;
  removeFavoritePlaylist: (payload: { source: string; id: string }) => Promise<boolean>;
  toggleFavoritePlaylist: (playlist: PlaylistSnapshot) => Promise<{ collected: boolean; item: FavoritePlaylistItem | null }>;
  containsFavoritePlaylist: (payload: { source: string; id: string }) => Promise<boolean>;
  onFavoritesChanged: (callback: () => void) => () => void;
  listUserPlaylists: (payload?: { source?: PlaylistSource | "all" }) => Promise<UserPlaylistItem[]>;
  getLibraryIdentity: () => Promise<LibraryIdentity>;
  onAccountIdentityChanged: (callback: (revision: number) => void) => () => void;
  previewUnassociatedLibrary: () => Promise<UnassociatedPreview>;
  getUnassociatedImportPrompt: () => Promise<UnassociatedPreview | null>;
  importUnassociatedLibrary: (confirmationId: string) => Promise<LibraryImportResult>;
  resolveLocalTracks: (tracks: TrackSnapshot[]) => Promise<TrackSnapshot[]>;
  createUserPlaylistWithTracks: (payload: { playlist: Partial<PlaylistSnapshot>; tracks: TrackSnapshot[]; identityRevision?: number }) => Promise<{ playlist: UserPlaylistItem; added: string[]; existing: string[]; tracks: UserPlaylistTrackItem[] }>;
  updateUserPlaylist: (payload: { playlistId: string; patch: Partial<Omit<PlaylistSnapshot, "id" | "source">> }) => Promise<UserPlaylistItem>;
  removeUserPlaylist: (payload: { source: string; id: string; identityRevision?: number }) => Promise<boolean>;
  bulkAddUserPlaylistTracks: (payload: { playlistId: string; tracks: TrackSnapshot[] }) => Promise<{ added: string[]; existing: string[]; tracks: UserPlaylistTrackItem[] }>;
  bulkRemoveUserPlaylistTracks: (payload: { playlistId: string; keys: { source: string; id: string }[] }) => Promise<{ removed: string[]; tracks: UserPlaylistTrackItem[] }>;
  createUserPlaylist: (playlist: Partial<PlaylistSnapshot>) => Promise<UserPlaylistItem | null>;
  upsertUserPlaylist: (playlist: PlaylistSnapshot) => Promise<UserPlaylistItem | null>;
  replaceUserPlaylists: (payload: {
    source: Exclude<PlaylistSource, "local">;
    playlists: PlaylistSnapshot[];
    identityRevision?: number;
  }) => Promise<UserPlaylistItem[]>;
  importUserPlaylists: (payload: {
    qqSessionKey?: string;
    playlists: PlaylistSnapshot[];
    identityRevision?: number;
  }) => Promise<{ added: number; skipped: number }>;
  listUserPlaylistTracks: (payload: { playlistId: string }) => Promise<UserPlaylistTrackItem[]>;
  addUserPlaylistTrack: (payload: {
    playlistId: string;
    track: TrackSnapshot;
  }) => Promise<UserPlaylistTrackItem[]>;
  listUserCloudSongs: (payload?: { cloudSource?: string | "all" }) => Promise<UserCloudSongItem[]>;
  replaceUserCloudSongs: (payload: {
    cloudSource: string;
    songs: TrackSnapshot[];
  }) => Promise<UserCloudSongItem[]>;
  listLocalLyricMatchKeys: () => Promise<import("./localLyricMatch").LocalLyricMatchKeys>;
  saveLocalLyricMatch: (input: import("./localLyricMatch").SaveLocalLyricMatchPayload) => Promise<{saved:boolean;songKey:string;filePathNorm:string}>;
  removeLocalLyricMatch: (input: import("./localLyricMatch").LocalLyricTarget) => Promise<{removed:boolean}>;
  getOnlineLyricMatch: (input: import("./localLyricMatch").OnlineLyricTarget) => Promise<import("./localLyricMatch").OnlineLyricMatch | null>;
  saveOnlineLyricMatch: (input: import("./localLyricMatch").SaveOnlineLyricMatchPayload) => Promise<void>;
  removeOnlineLyricMatch: (input: import("./localLyricMatch").OnlineLyricTarget) => Promise<{removed:boolean}>;
  listLocalSongs: () => Promise<TrackSnapshot[]>;
  getLocalLibraryScanStatus: () => Promise<LocalLibraryScanStatus>;
  refreshLocalLibrary: () => Promise<LocalLibraryScanStatus>;
  localMediaMatchEnabled:()=>Promise<boolean>;
  getMediaMatchTask:()=>Promise<import("./localMediaMatch").MediaMatchTaskSnapshot>;
  startMediaMatchTask:(input:import("./localMediaMatch").StartMediaMatchInput)=>Promise<import("./localMediaMatch").MediaMatchTaskSnapshot>;
  controlMediaMatchTask:(id:string,action:import("./localMediaMatch").MediaMatchAction)=>Promise<import("./localMediaMatch").MediaMatchTaskSnapshot>;
  getMediaMatchStorage:()=>Promise<import("./localMediaMatch").MediaMatchStorageStats>;
  clearMediaMatchStorage:()=>Promise<import("./localMediaMatch").MediaMatchStorageStats>;
  searchMediaMatchReview:(taskId:string,itemId:string,keyword:string)=>Promise<import("./localMediaMatch").MediaMatchCandidate[]>;
  previewMediaMatchCandidate:(input:import("./localMediaMatch").MediaMatchCandidateRequest)=>Promise<import("./localMediaMatch").MediaMatchCandidatePreview>;
  confirmMediaMatchCandidate:(input:import("./localMediaMatch").MediaMatchCandidateRequest&{lyrics:boolean;cover:boolean})=>Promise<import("./localMediaMatch").MediaMatchTaskSnapshot>;
  getLocalSongCover: (filePath: string) => Promise<string>;
  removeLocalSongFromList: (payload: {
    filePath?: string;
    deleteFile?: boolean;
    localId?: string;
    fileId?: string;
  }) => Promise<RemoveLocalSongResult>;
  onLocalLibraryScanStarted: (callback: (status: LocalLibraryScanStatus) => void) => () => void;
  onLocalLibraryScanFinished: (callback: (status: LocalLibraryScanStatus) => void) => () => void;
  onLocalLibraryScanFailed: (callback: (status: LocalLibraryScanStatus) => void) => () => void;

  getListenTogetherConfig: () => Promise<ListenTogetherHttpResult<ListenTogetherConfig>>;
  createListenTogetherRoom: (
    payload: ListenTogetherCreateRoomPayload
  ) => Promise<ListenTogetherHttpResult<ListenTogetherRoom>>;
  getListenTogetherRoom: (roomId: string) => Promise<ListenTogetherHttpResult<ListenTogetherRoom>>;
  connectListenTogetherSocket: () => Promise<{ ok: boolean; msg?: string }>;
  disconnectListenTogetherSocket: () => Promise<boolean>;
  emitListenTogetherCommand: <T = unknown>(
    command: ListenTogetherSocketCommand
  ) => Promise<ListenTogetherCommandResult<T>>;
  onListenTogetherConnectionState: (
    callback: (event: ListenTogetherConnectionEvent) => void
  ) => () => void;
  onListenTogetherBroadcast: (
    callback: (message: ListenTogetherBroadcast) => void
  ) => () => void;
  onListenTogetherInvite: (
    callback: (invite: ListenTogetherInvite) => void
  ) => () => void;

  getColorFromUrl: (url: string) => Promise<string>;
  isDevelopmentRuntime: () => Promise<boolean>;
  getProcessMetrics: () => Promise<{
    sampledAt: number;
    totalCpuPercent: number;
    totalMemoryMB: number;
    rendererCpuPercent: number;
    gpuCpuPercent: number;
    browserCpuPercent: number;
    utilityCpuPercent: number;
    rendererMemoryMB: number;
    gpuMemoryMB: number;
    browserMemoryMB: number;
    utilityMemoryMB: number;
    processes: Array<{
      pid: number;
      type: string;
      name: string;
      cpuPercent: number;
      memoryMB: number;
    }>;
  }>;
  listNetworkErrors: (payload?: { page?: number; pageSize?: number }) => Promise<NetworkErrorRecordPage>;
  getNetworkErrorDetail: (id: number) => Promise<NetworkErrorRecordDetail | null>;
  exportNetworkErrors: (limit: 10 | 100) => Promise<NetworkErrorExportResult>;
  getFaultReportStats: () => Promise<DesktopFaultReportStats>;
  getClientLogStats: (legacy?:boolean) => Promise<import("./clientLogs").ClientLogStats>;
  listClientLogs: (query?:import("./clientLogs").ClientLogQuery) => Promise<import("./clientLogs").ClientLogPage>;
  uploadClientLogs: () => Promise<import("./clientLogs").ClientLogUploadResult>;
  clearClientLogs: () => Promise<import("./clientLogs").ClientLogStats>;
  getClientLogDetail:(id:string,legacy?:boolean)=>Promise<import("./clientLogs").ClientLogRow|null>;
  getClientLogTrace:(id:string,legacy?:boolean)=>Promise<import("./clientLogs").ClientLogPage>;
  uploadClientLogTrace:(id:string)=>Promise<import("./clientLogs").ClientLogUploadResult>;
  exportClientLogs: (format?:"json"|"zip",query?:import("./clientLogs").ClientLogQuery) => Promise<boolean>;
  submitPendingFaultReport: () => Promise<DesktopFaultReportSubmitResult>;

  getCloudMusicSummary: () => Promise<import("./cloudMusic").CloudMusicSummary>;
  searchCloudMusic: (input?: {
    keyword?: string;
    offset?: number;
    limit?: number;
  }) => Promise<import("./cloudMusic").CloudMusicSearchResult>;
  getCloudMusicTrack: (uuid: string) => Promise<import("./cloudMusic").CloudMusicTrackDto>;
  createCloudMusicSubmitSession: (
    input: import("./cloudMusic").CloudMusicUploadSessionRequest
  ) => Promise<import("./cloudMusic").CloudMusicUploadSession>;
  reserveCloudMusicSubmitAsset: (payload: {
    uuid: string;
    input: import("./cloudMusic").CloudMusicAssetReserveRequest;
  }) => Promise<import("./cloudMusic").CloudMusicAssetUploadTicket>;
  cloudMusicUploadR2Blob: (payload: { id: string; data: ArrayBuffer; partNumber: number | null }) => Promise<void>;
  completeCloudMusicSubmitAsset: (payload: {
    uuid: string;
    kind: "audio" | "cover-uploaded" | "lyrics";
  }) => Promise<import("./cloudMusic").CloudMusicTrackDto>;
  removeCloudMusicSubmitCover: (payload: {
    uuid: string;
  }) => Promise<import("./cloudMusic").CloudMusicTrackDto>;
  saveCloudMusicSubmission: (payload: {
    uuid: string;
    input: import("./cloudMusic").CloudMusicUserSubmitInput;
  }) => Promise<import("./cloudMusic").CloudMusicTrackDto>;
  getMyCloudMusicSubmissions: (payload?: {
    offset?: number;
    limit?: number;
  }) => Promise<import("./cloudMusic").CloudMusicSubmissionHistoryResult>;
  resubmitCloudMusicTrack: (payload: {
    uuid: string;
    input: import("./cloudMusic").CloudMusicUserSubmitInput;
  }) => Promise<import("./cloudMusic").CloudMusicTrackDto>;

  observeListeningPlayback: (observation: import("./listening").ListeningPlaybackObservation) => void;
  getListeningSummary: (options?: { forceRefresh?: boolean }) => Promise<import("./listening").ListeningSummary>;
  getListeningInsights: (days?: 7 | 30) => Promise<import("./listening").ListeningInsights | null>;
  getListeningTracks: (payload?: import("./listening").ListeningTrackQuery) => Promise<import("./listening").ListeningTracksPage>;
  onListeningSummaryUpdated?: (
    callback: (payload: { accountId: string; summary: import("./listening").ListeningSummary }) => void,
  ) => () => void;

  startPlayerControlsTracking: () => void;
  stopPlayerControlsTracking: () => void;
  notifyPlayerControlsInteraction: () => void;
  onPlayerControlsVisibility: (
    callback: (event: import("./playerControls").PlayerControlsVisibilityEvent) => void,
  ) => () => void;

  onRouteSettings: (callback: () => void) => () => void;
  getLowPowerState: () => Promise<import("./lowPower").LowPowerState>;
  setAutoLowPower: (enabled: boolean) => Promise<import("./lowPower").LowPowerState>;
  enterLowPowerMode: (options?: { hideWindow?: boolean }) => Promise<import("./lowPower").LowPowerState>;
  exitLowPowerMode: (options?: { showWindow?: boolean }) => Promise<import("./lowPower").LowPowerState>;
  onLowPowerStateChanged: (
    callback: (state: import("./lowPower").LowPowerState) => void,
  ) => () => void;

  searchArtists: (payload: {
    source: import("./artist").ArtistSource;
    keyword: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistPage<import("./artist").ArtistSummary>>;
  getArtistDetail: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistDetail>;
  getArtistSongs: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
    role?: import("./artist").ArtistRole;
    sort?: import("./artist").ArtistSongSort;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistPage<import("./song").Song>>;
  getArtistAvailableRoles: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
  }) => Promise<import("./artist").ArtistRole[]>;
  getArtistAlbums: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistPage<import("./artist").ArtistAlbum>>;
  getArtistBiography: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistBiography>;
  getAlbumDetail: (payload: {
    source: import("./artist").ArtistSource;
    albumId: string;
    fallback?: import("./artist").ArtistAlbum | null;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistAlbumDetail>;
  getAlbumTracks: (payload: {
    source: import("./artist").ArtistSource;
    albumId: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./artist").ArtistPage<import("./song").Song>>;
  resolveSongArtists: (song: {
    source: string;
    id: string;
    singer: string;
    kgMixSongId?: string;
    artists?: import("./artist").ArtistRef[];
  }) => Promise<import("./artist").ArtistRef[]>;
  switchArtistSource: (payload: {
    targetSource: import("./artist").ArtistSource;
    artistName: string;
  }) => Promise<import("./artist").ArtistSwitchResult>;
  listFavoriteArtists: () => Promise<import("./artist").FavoriteArtistItem[]>;
  containsFavoriteArtist: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
  }) => Promise<boolean>;
  addFavoriteArtist: (
    payload: import("./artist").ArtistRef,
  ) => Promise<import("./artist").FavoriteArtistItem>;
  removeFavoriteArtist: (payload: {
    source: import("./artist").ArtistSource;
    artistId: string;
  }) => Promise<boolean>;
  toggleFavoriteArtist: (payload: import("./artist").ArtistRef) => Promise<{
    collected: boolean;
    item: import("./artist").FavoriteArtistItem | null;
  }>;
  onFavoriteArtistsChanged: (callback: () => void) => () => void;
  getThirdPartyFavoriteSummaries: () => Promise<import("./thirdPartyFavorites").ThirdPartyFavoriteSummary[]>;
  getThirdPartyFavoriteSnapshot: (
    source: import("./thirdPartyFavorites").ThirdPartyFavoriteSource,
  ) => Promise<import("./thirdPartyFavorites").ThirdPartyFavoriteSnapshot>;
  refreshThirdPartyFavoritesIfDue: (
    source: import("./thirdPartyFavorites").ThirdPartyFavoriteSource,
  ) => Promise<import("./thirdPartyFavorites").ThirdPartyFavoriteRefreshOutcome>;
  refreshThirdPartyFavoritesNow: (
    source: import("./thirdPartyFavorites").ThirdPartyFavoriteSource,
  ) => Promise<import("./thirdPartyFavorites").ThirdPartyFavoriteRefreshOutcome>;
  onThirdPartyFavoritesChanged: (
    callback: (source: import("./thirdPartyFavorites").ThirdPartyFavoriteSource | "all") => void,
  ) => () => void;
  getQaPublicList: (
    query?: import("./qa").QaListQuery,
  ) => Promise<import("./qa").QaPaginatedList<import("./qa").QaPublicListItem>>;
  getQaItemDetail: (id: string) => Promise<import("./qa").QaDetailItem>;
  getQaItemComments: (
    id: string,
    query?: import("./qa").QaPageQuery,
  ) => Promise<import("./qa").QaPaginatedList<import("./qa").QaCommentItem>>;
  getQaCommentReplies: (
    commentId: string,
    query?: import("./qa").QaPageQuery,
  ) => Promise<import("./qa").QaPaginatedList<import("./qa").QaReplyItem>>;
  submitQaQuestion: (
    input: import("./qa").QaSubmitQuestionInput,
  ) => Promise<import("./qa").QaMyQuestionItem>;
  getMyQaQuestions: (
    query?: import("./qa").QaPageQuery,
  ) => Promise<import("./qa").QaPaginatedList<import("./qa").QaMyQuestionItem>>;
  getMyQaQuestionDetail: (id: string) => Promise<import("./qa").QaMyQuestionItem>;
  postQaComment: (
    id: string,
    input: import("./qa").QaPostCommentInput,
  ) => Promise<import("./qa").QaPostCommentResult>;
  lanLinkClockUs: () => Promise<number>;
  lanLinkGetState: () => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkStartHost: (pinRequired?: boolean) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkStop: () => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkStartScan: () => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkStopScan: () => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkConnect: (params: {
    hostIp: string;
    hostIdHint?: string;
    wsPort: number;
    pin?: string | null;
    deviceOffsetMs?: number;
  }) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkDisconnect: () => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkSetPinPolicy: (payload: {
    pinRequired: boolean;
    pinCode?: string;
  }) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkRegenPin: () => Promise<string | null>;
  lanLinkUpdateSyncConfig: (
    partial: Partial<import("./lanLink").LanLinkSyncConfig>,
  ) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkSetCalibrationTone: (
    enabled: boolean,
  ) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkControlClient: (payload: {
    clientId: string;
    muted?: boolean;
    volume?: number;
    deviceOffsetMs?: number;
  }) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkKickClient: (clientId: string) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkSetClientOffset: (
    offsetMs: number,
  ) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkSetClientMuted: (muted: boolean) => Promise<import("./lanLink").LanLinkManagerSnapshot>;
  lanLinkUpdateTrack: (payload: {
    track: import("./lanLink").LanLinkTrackSnapshot | null;
    resetStream?: boolean;
  }) => Promise<void>;
  lanLinkUpdatePlayback: (payload: {
    status: import("./lanLink").LanLinkPlaybackSnapshot["status"];
    positionMs: number;
    playbackRate?: number;
    resetReason?: string;
  }) => Promise<void>;
  lanLinkSendHostPcm: (pcm: Uint8Array, sampleCount?: number, playAtHostUs?: number, epoch?: number) => void;
  lanLinkSendClientMetrics: (telemetry: {
    syncState?: import("./lanLink").LanLinkSyncState;
    driftMs?: number;
    bufferFillMs?: number;
    droppedFrames?: number;
    underruns?: number;
    hardResyncCount?: number;
  }) => void;
  onLanLinkStateChanged: (
    callback: (snapshot: import("./lanLink").LanLinkManagerSnapshot) => void,
  ) => () => void;
  onLanLinkClientStreamReset: (
    callback: (payload: { epoch: number; reason: string; clearBuffer: boolean }) => void,
  ) => () => void;
  onLanLinkClientAudioFrame: (
    callback: (frame: import("../utils/lanLink/lanClientAudio").LanClientAudioFrameEvent) => void,
  ) => () => void;
  getNotificationSummary: (
    fresh?: boolean,
  ) => Promise<import("./notification").NotificationSummary>;
  listNotifications: (
    query?: import("./notification").NotificationListQuery,
  ) => Promise<import("./notification").NotificationListResult>;
  getNotificationDetail: (
    id: string,
    markRead?: boolean,
  ) => Promise<import("./notification").NotificationDetail>;
  markNotificationRead: (
    id: string,
  ) => Promise<{ id: string } & import("./notification").NotificationSummary>;
  markAllNotificationsRead: (
    category?: import("./notification").NotificationCategory | "all",
  ) => Promise<{ markedCount: number } & import("./notification").NotificationSummary>;
  appealNotification20028: (
    credentialId: string,
    notificationId?: string,
  ) => Promise<import("./notification").Appeal20028Response>;
  lyricFontGetState: () => Promise<import("./lyricFont").LyricFontStateSnapshot>;
  lyricFontRefreshCatalog: () => Promise<import("./lyricFont").LyricFontStateSnapshot>;
  lyricFontDownload: (
    item: import("./lyricFont").RemoteLyricFontItem,
  ) => Promise<import("./lyricFont").LyricFontStateSnapshot>;
  lyricFontImportLocal: () => Promise<{
    canceled: boolean;
    record?: import("./lyricFont").InstalledLyricFontRecord;
    state: import("./lyricFont").LyricFontStateSnapshot;
  }>;
  lyricFontSelect: (fontId: string) => Promise<import("./lyricFont").LyricFontStateSnapshot>;
  lyricFontDelete: (fontId: string) => Promise<import("./lyricFont").LyricFontStateSnapshot>;
  lyricFontReadActiveBinary: () => Promise<import("./lyricFont").ActiveLyricFontBinaryPayload>;
  onLyricFontChanged: (
    callback: (snapshot: import("./lyricFont").LyricFontStateSnapshot) => void,
  ) => () => void;
  onLyricFontDownloadProgress: (
    callback: (payload: { fontId: string; progress: number }) => void,
  ) => () => void;
  matchAudioPcm: (payload: import("./audioMatch").AudioMatchRequest) => Promise<import("./audioMatch").AudioMatchResult>;
  listAudioMatchHistory: () => Promise<import("./audioMatch").AudioMatchHistoryItem[]>;
  addAudioMatchHistory: (
    track: import("./audioMatch").AudioMatchTrack,
  ) => Promise<import("./audioMatch").AudioMatchHistoryItem[]>;
  removeAudioMatchHistory: (
    recordId: string,
  ) => Promise<import("./audioMatch").AudioMatchHistoryItem[]>;
  clearAudioMatchHistory: () => Promise<import("./audioMatch").AudioMatchHistoryItem[]>;
  fmGetKgScenes: () => Promise<import("./fm").KgConceptSceneDto[]>;
  fmGetKgSceneSongs: (tagId: number) => Promise<import("./song").Song[]>;
  fmGetKgCatalog: (forceRefresh?: boolean) => Promise<import("./fm").KgFmCatalogDto>;
  fmGetKgStationSongs: (payload: {
    fmId: string;
    fmType?: number;
    offset?: number;
    size?: number;
  }) => Promise<import("./fm").KgStationSongsPageDto>;
  fmGetWyPersonal: (payload: {
    mode: import("./fm").WyFmMoodKey | "SCENE_RCMD";
    submode?: import("./fm").WyFmSceneKey;
  }) => Promise<import("./song").Song[]>;
  fmGetWySportBpm: (bpm: number) => Promise<import("./song").Song[]>;
  fmGetWyStyleConfigs: () => Promise<import("./fm").WyDailyStyleDimDto[]>;
  fmGetWyStyleSongs: (payload: {
    categoryId: number;
    tagId: number;
  }) => Promise<import("./song").Song[]>;
  fmGetQqGuess: () => Promise<import("./song").Song[]>;
  fmGetQqSimilar: (
    seedSong: import("./song").Song,
  ) => Promise<import("./fm").QqSimilarBundleDto>;
  rankingGetHub: (
    source: import("./ranking").RankingSource,
    forceRefresh?: boolean,
  ) => Promise<import("./ranking").RankingHubData>;
  rankingGetDetail: (payload: {
    source: import("./ranking").RankingSource;
    id: string;
    secondaryId?: number;
    page?: number;
    pageSize?: number;
    updateText?: string;
    updateCycleSec?: number;
    isHistoricalVol?: boolean;
    forceRefresh?: boolean;
  }) => Promise<import("./ranking").RankingDetailPage>;
  rankingGetKgVols: (payload: {
    rankId: string;
    rankCid?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./ranking").RankingVolOption[]>;
  rankingGetKgNewSongs: (payload: {
    tab: import("./ranking").KgNewSongTab;
    page?: number;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => Promise<import("./ranking").RankingTrackItem[]>;
  rankingGetWyNewSongs: (payload?: {
    type?: import("./ranking").WyNewSongArea;
    forceRefresh?: boolean;
  }) => Promise<import("./ranking").RankingTrackItem[]>;
  rankingGetWyArtists: (
    forceRefresh?: boolean,
  ) => Promise<import("./ranking").RankingArtistItem[]>;
  rankingGetWyNewAlbums: (
    forceRefresh?: boolean,
  ) => Promise<import("./ranking").RankingNewAlbumItem[]>;
  rankingGetWyNewAlbumsCatalog: (
    forceRefresh?: boolean,
  ) => Promise<import("./ranking").RankingWyNewAlbumsData>;
};

declare global {
  type WindowLyricSetting = WindowLyricSettingValue;
  type ElectronIpc = ElectronIpcApi;
  type MediaCacheStatus = MediaCacheStatusValue;

  interface Window {
    electronAPI: ElectronIpcApi;
    desktopLyricWindow?: import("./desktopLyric").DesktopLyricWindowBridge;
  }
}


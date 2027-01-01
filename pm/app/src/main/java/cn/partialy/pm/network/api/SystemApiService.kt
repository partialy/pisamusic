package cn.partialy.pm.network.api

import cn.partialy.pm.appshare.AppShareResponse
import cn.partialy.pm.network.credentialcontribution.*
import cn.partialy.pm.download.quota.SongDownloadAcquireRequest
import cn.partialy.pm.download.quota.SongDownloadAcquireResponse
import cn.partialy.pm.download.quota.SongDownloadQuotaResponse
import cn.partialy.pm.model.AndroidStartupRequest
import cn.partialy.pm.model.AndroidStartupResponse
import cn.partialy.pm.model.BootstrapConfigResponse
import cn.partialy.pm.model.KgSongUrlResponse
import cn.partialy.pm.network.wy.WySongUrlResponse
import cn.partialy.pm.network.musicservice.MusicServiceResponse
import com.google.gson.JsonObject
import retrofit2.Response
import cn.partialy.pm.model.CheckUpdateResponse
import cn.partialy.pm.model.DiscoverResponse
import cn.partialy.pm.model.DynamicConfigResponse
import cn.partialy.pm.model.SidebarMenuResponse
import cn.partialy.pm.model.AgreementResponse
import cn.partialy.pm.model.AboutResponse
import cn.partialy.pm.model.AnnouncementResponse
import cn.partialy.pm.model.AnnouncementReadRequest
import cn.partialy.pm.model.AnnouncementReadResponse
import cn.partialy.pm.model.AccountAuthResponse
import cn.partialy.pm.model.AccountAvatarUploadTokenRequest
import cn.partialy.pm.model.AccountAvatarUploadTokenResponse
import cn.partialy.pm.model.AccountCodeLoginRequest
import cn.partialy.pm.model.AccountEmailCodeRequest
import cn.partialy.pm.model.AccountEmailCodeResponse
import cn.partialy.pm.model.AccountPhoneCodeRequest
import cn.partialy.pm.model.AccountMeResponse
import cn.partialy.pm.model.AccountPasswordLoginRequest
import cn.partialy.pm.model.AccountPasswordChangeRequest
import cn.partialy.pm.model.AccountPasswordResetRequest
import cn.partialy.pm.model.AccountPasswordUpdateResponse
import cn.partialy.pm.model.AccountProfileEmailCodeRequest
import cn.partialy.pm.model.AccountProfilePhoneCodeRequest
import okhttp3.RequestBody
import cn.partialy.pm.model.AccountRegisterRequest
import cn.partialy.pm.model.DeviceReportRequest
import cn.partialy.pm.model.DeviceReportResponse
import cn.partialy.pm.directmessage.DirectMessageReadResponse
import cn.partialy.pm.directmessage.DirectMessageUnreadResponse
import cn.partialy.pm.model.SyncChangesResponse
import cn.partialy.pm.model.SyncPushRequest
import cn.partialy.pm.model.SyncPushResponse
import cn.partialy.pm.listen.ListenTogetherCreateRoomRequest
import cn.partialy.pm.listen.ListenTogetherRoomResponse
import cn.partialy.pm.share.ShareCreateRequest
import cn.partialy.pm.share.ShareCreateResponse
import cn.partialy.pm.share.SharePublicResponse
import cn.partialy.pm.fault.FaultReportRequest
import cn.partialy.pm.fault.FaultReportSubmitResponse
import cn.partialy.pm.network.cloudmusic.CloudMusicEnvelope
import cn.partialy.pm.network.cloudmusic.CloudMusicSearchDto
import cn.partialy.pm.network.cloudmusic.CloudMusicSignedResourceDto
import cn.partialy.pm.network.cloudmusic.CloudMusicAssetReserveRequest
import cn.partialy.pm.network.cloudmusic.CloudMusicAssetUploadTicketDto
import cn.partialy.pm.network.cloudmusic.CloudMusicSubmissionHistoryDto
import cn.partialy.pm.network.cloudmusic.CloudMusicSubmissionInput
import cn.partialy.pm.network.cloudmusic.CloudMusicSummaryDto
import cn.partialy.pm.network.cloudmusic.CloudMusicTrackDto
import cn.partialy.pm.network.cloudmusic.CloudMusicUploadSessionDto
import cn.partialy.pm.network.cloudmusic.CloudMusicUploadSessionRequest
import cn.partialy.pm.listening.ListeningBatchRequest
import cn.partialy.pm.listening.ListeningBatchResponse
import cn.partialy.pm.listening.ListeningInsightsResponse
import cn.partialy.pm.listening.ListeningSummaryResponse
import cn.partialy.pm.listening.ListeningTracksResponse
import cn.partialy.pm.network.checkin.CheckinHistoryResponse
import cn.partialy.pm.network.checkin.CheckinStatusResponse
import cn.partialy.pm.network.checkin.CheckinSubmitResponse
import cn.partialy.pm.network.qa.QaApiResponse
import cn.partialy.pm.network.qa.QaCommentDto
import cn.partialy.pm.network.qa.QaDetailDto
import cn.partialy.pm.network.qa.QaMyQuestionDto
import cn.partialy.pm.network.qa.QaPaginatedList
import cn.partialy.pm.network.qa.QaPostCommentRequest
import cn.partialy.pm.network.qa.QaPublicListItemDto
import cn.partialy.pm.network.qa.QaReplyDto
import cn.partialy.pm.network.qa.QaSubmitQuestionRequest
import com.google.gson.JsonElement
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.HeaderMap
import retrofit2.http.PATCH
import retrofit2.http.Path
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url

interface SystemApiService {
    @GET("api/music/v2/kw/song/search")
    suspend fun searchKuwoLegacy(
        @Query("keywords") keywords: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): MusicServiceResponse<cn.partialy.pm.network.kw.KwSearchPage>

    @POST("api/music/v2/{source}/song/url?purpose=play")
    suspend fun getMusicServicePlaybackLink(
        @Path("source") source: String,
        @HeaderMap headers: Map<String, String>,
        @Body body: MusicLinkPlayRequest,
    ): Response<MusicServiceResponse<String>>

    @POST("api/music/v2/cloud/song/url?purpose=play")
    suspend fun getCloudPlaybackLink(
        @HeaderMap headers: Map<String, String>,
        @Body body: MusicLinkPlayRequest,
    ): CloudMusicSignedResourceDto

    @POST("api/song-downloads/v2/prepare")
    suspend fun prepareMusicDownloads(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: SongDownloadAcquireRequest,
    ): SongDownloadAcquireResponse

    @POST("api/song-downloads/v3/prepare")
    suspend fun prepareMusicDownloadsV3(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: SongDownloadAcquireRequest,
    ): SongDownloadAcquireResponse

    @POST("api/song-downloads/v3/link")
    suspend fun getPreparedDownloadLinkV3(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: MusicLinkDownloadRequest,
    ): Response<JsonObject>

    @POST("api/music/v2/{source}/song/url?purpose=download")
    suspend fun getPreparedDownloadLink(
        @Path("source") source: String,
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: MusicLinkDownloadRequest,
    ): Response<JsonObject>

    @GET("api/music/v2/kg/song/url?purpose=play")
    suspend fun getKgPlaybackLink(
        @HeaderMap headers: Map<String, String>,
        @Query("hash") hash: String,
        @Query("quality") quality: String,
    ): Response<KgSongUrlResponse>

    @POST("api/music/v2/kg-lite/song/url?purpose=play")
    suspend fun getKgLitePlaybackLink(
        @HeaderMap headers: Map<String, String>,
        @Body body: KgLitePlayLinkRequest,
    ): Response<JsonObject>

    @POST("api/audio/match")
    suspend fun matchAudio(
        @Body body: cn.partialy.pm.recognition.AudioMatchRequest,
    ): cn.partialy.pm.recognition.AudioMatchResponse

    @GET("api/music/v2/{source}/song/download-qualities")
    suspend fun getDownloadSongQualities(
        @Path("source") source: String,
        @HeaderMap headers: Map<String, String>,
        @Query("id") id: String,
        @Query("album_id") albumId: String? = null,
        @Query("album_audio_id") albumAudioId: String? = null,
    ): Response<JsonObject>

    @GET("api/music/v2/kg-lite/song/qualities")
    suspend fun getKgLiteSongQualities(
        @HeaderMap headers: Map<String, String>,
        @Query("hash") hash: String,
        @Query("album_id") albumId: String? = null,
        @Query("album_audio_id") albumAudioId: String? = null,
    ): Response<KgLiteSongQualitiesResponse>

    @GET("api/music/v2/wy/song/url?purpose=play")
    suspend fun getWyPlaybackLink(
        @HeaderMap headers: Map<String, String>,
        @Query("id") id: String,
        @Query("br") bitrate: Int,
    ): Response<WySongUrlResponse>

    @GET("api/music/v2/wy/song/url/v1?purpose=play")
    suspend fun getWyLevelPlaybackLink(
        @HeaderMap headers: Map<String, String>,
        @Query("id") id: String,
        @Query("level") level: String,
    ): Response<WySongUrlResponse>

    @POST("api/playlist-covers/upload-token")
    suspend fun coverUploadToken(@Header("Authorization") authorization: String,
        @Body body: cn.partialy.pm.playlistcover.CoverTokenRequest): cn.partialy.pm.playlistcover.CoverEnvelope<cn.partialy.pm.playlistcover.CoverToken>

    @POST("api/playlist-covers/complete")
    suspend fun completeCover(@Header("Authorization") authorization: String,
        @Body body: cn.partialy.pm.playlistcover.CoverCompleteRequest): cn.partialy.pm.playlistcover.CoverEnvelope<cn.partialy.pm.playlistcover.CoverResource>

    @GET("api/playlist-covers/{resourceId}")
    suspend fun queryCover(@Header("Authorization") authorization: String,
        @Path("resourceId") resourceId: String): cn.partialy.pm.playlistcover.CoverEnvelope<cn.partialy.pm.playlistcover.CoverResource>

    @GET("api/config/app-share")
    suspend fun getAppShare(
        @Header("x-pm-device-token") deviceToken: String,
        @Header("Authorization") authorization: String?,
    ): AppShareResponse

    @GET("api/song-downloads/extra-logs")
    suspend fun getExtraQuotaHistory(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-token") deviceToken: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20,
    ): cn.partialy.pm.download.quota.ExtraQuotaHistoryResponse

    @GET("api/song-downloads/quota")
    suspend fun getSongDownloadQuota(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String,
    ): SongDownloadQuotaResponse

    @GET
    suspend fun getBootstrapConfig(@Url path: String): BootstrapConfigResponse

    @GET("api/config/user-permissions")
    suspend fun getUserPermissions(
        @Header("Authorization") authorization: String?,
    ): cn.partialy.pm.model.UserPermissionsResponse

    @POST("api/config/v2/startup")
    suspend fun androidStartup(
        @Header("Authorization") authorization: String?,
        @Body body: AndroidStartupRequest,
    ): AndroidStartupResponse

    @GET("api/config/v2/check-update")
    suspend fun getCheckUpdate(@Query("currentVersion") currentVersion: String): CheckUpdateResponse

    @GET
    suspend fun resolveBackupDownloadUrl(@Url url: String): cn.partialy.pm.model.BackupDownloadUrlResponse

    @GET("api/config/discover")
    suspend fun getDiscover(): DiscoverResponse

    @GET("api/config/sidebar-menu")
    suspend fun getSidebarMenu(
        @Header("Authorization") authorization: String?,
        @Query("schemaVersion") schemaVersion: Int = 3,
    ): SidebarMenuResponse

    @GET("api/config/agreement")
    suspend fun getAgreement(): AgreementResponse

    @GET("api/config/about")
    suspend fun getAbout(): AboutResponse

    @GET("api/config/get")
    suspend fun getDynamicConfig(@Query("id") id: String): DynamicConfigResponse

    @GET("api/config/feedback-form")
    suspend fun getFeedbackFormConfig(): cn.partialy.pm.model.FeedbackFormConfigResponse

    @GET("api/config/announcements")
    suspend fun getAnnouncements(
        @Query("announcementVersion") announcementVersion: Int,
        @Query("appVersion") appVersion: String,
        @Query("type") type: String,
    ): AnnouncementResponse

    @POST("api/announcements/{id}/read")
    suspend fun markAnnouncementRead(
        @Path("id") id: String,
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: AnnouncementReadRequest,
    ): AnnouncementReadResponse

    @POST("api/device/report")
    suspend fun reportDevice(@Body body: DeviceReportRequest, @Header("Authorization") authorization: String? = null): DeviceReportResponse

    @GET("api/messages/unread")
    suspend fun getUnreadDirectMessages(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String?,
        @Query("limit") limit: Int = 50,
    ): DirectMessageUnreadResponse

    @POST("api/messages/{id}/read")
    suspend fun markDirectMessageRead(
        @Path("id") id: String,
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-token") deviceToken: String?,
        @Body body: Map<String, String> = emptyMap(),
    ): DirectMessageReadResponse

    @POST("api/fault-reports")
    suspend fun submitFaultReport(
        @Header("Authorization") authorization: String?,
        @Body body: FaultReportRequest,
    ): FaultReportSubmitResponse

    @POST("api/playback-source-traces")
    suspend fun submitPlaybackSourceTraces(
        @Header("Authorization") authorization: String?,
        @Header("x-pm-device-id") deviceId: String?,
        @Body body: cn.partialy.pm.player.source.PlaybackSourceTraceUploadRequest,
    ): cn.partialy.pm.player.source.PlaybackSourceTraceUploadResponse

    @POST("api/client-logs/batches")
    suspend fun submitClientLogBatch(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-id") deviceId: String?,
        @Body body: cn.partialy.pm.logging.upload.ClientLogBatchUploadRequest,
    ): cn.partialy.pm.logging.upload.ClientLogBatchUploadResponse

    @GET("api/feedback")
    suspend fun getMyFeedbackHistory(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20,
    ): cn.partialy.pm.feedback.FeedbackHistoryResponse

    @GET("api/feedback/{id}")
    suspend fun getMyFeedbackDetail(
        @Path("id") id: String,
        @Header("Authorization") authorization: String,
    ): cn.partialy.pm.feedback.FeedbackDetailResponse

    @POST("api/feedback/replies/mark-read")
    suspend fun markFeedbackRepliesRead(
        @Header("Authorization") authorization: String,
        @Body body: cn.partialy.pm.feedback.FeedbackMarkReadRequest,
    ): cn.partialy.pm.model.FeedbackMarkReadResponse

    @POST("api/auth/email-code")
    suspend fun sendAccountEmailCode(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountEmailCodeRequest): AccountEmailCodeResponse

    @POST("api/auth/phone-code")
    suspend fun sendAccountPhoneCode(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountPhoneCodeRequest): AccountEmailCodeResponse

    @POST("api/auth/register")
    suspend fun registerAccount(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountRegisterRequest): AccountAuthResponse

    @POST("api/auth/login/password")
    suspend fun loginAccountByPassword(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountPasswordLoginRequest): AccountAuthResponse

    @POST("api/auth/login/code")
    suspend fun loginAccountByCode(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountCodeLoginRequest): AccountAuthResponse

    @POST("api/auth/password/reset")
    suspend fun resetAccountPassword(@Header("x-pm-device-token") deviceToken: String, @Body body: AccountPasswordResetRequest): AccountPasswordUpdateResponse

    @POST("api/auth/password/change")
    suspend fun changeAccountPassword(
        @Header("Authorization") authorization: String,
        @Body body: AccountPasswordChangeRequest,
    ): AccountPasswordUpdateResponse

    @POST("api/auth/refresh")
    suspend fun refreshAccountToken(@Header("Authorization") authorization: String): AccountAuthResponse

    @GET("api/auth/me")
    suspend fun getAccountMe(@Header("Authorization") authorization: String): AccountMeResponse

    @POST("api/auth/avatar/upload-token")
    suspend fun getAccountAvatarUploadToken(
        @Header("Authorization") authorization: String,
        @Body body: AccountAvatarUploadTokenRequest,
    ): AccountAvatarUploadTokenResponse

    @POST("api/auth/profile/email-code")
    suspend fun sendAccountProfileEmailCode(
        @Header("x-pm-device-token") deviceToken: String,
        @Header("Authorization") authorization: String,
        @Body body: AccountProfileEmailCodeRequest,
    ): AccountEmailCodeResponse

    @POST("api/auth/profile/phone-code")
    suspend fun sendAccountProfilePhoneCode(
        @Header("x-pm-device-token") deviceToken: String,
        @Header("Authorization") authorization: String,
        @Body body: AccountProfilePhoneCodeRequest,
    ): AccountEmailCodeResponse

    @PATCH("api/auth/profile")
    suspend fun updateAccountProfile(
        @Header("Authorization") authorization: String,
        @Body body: RequestBody,
    ): AccountAuthResponse

    @GET("api/sync/changes")
    suspend fun getSyncChanges(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-id") deviceId: String,
        @Query("since") since: Long,
        @Query("protocol") protocol: Int = 2,
        @Query("snapshotVersion") snapshotVersion: Long? = null,
        @Query("cursor") cursor: String? = null,
        @Query("librarySort") librarySort: Int = 1,
    ): SyncChangesResponse

    @POST("api/sync/changes")
    suspend fun pushSyncChanges(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-id") deviceId: String,
        @Body body: SyncPushRequest,
    ): SyncPushResponse

    @POST("api/listening/fragments/batch")
    suspend fun uploadListeningFragments(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-id") deviceId: String,
        @Body body: ListeningBatchRequest,
    ): ListeningBatchResponse

    @GET("api/listening/summary")
    suspend fun getListeningSummary(
        @Header("Authorization") authorization: String,
    ): ListeningSummaryResponse

    @GET("api/listening/insights")
    suspend fun getListeningInsights(
        @Header("Authorization") authorization: String,
        @Query("days") days: Int = 7,
    ): ListeningInsightsResponse

    @GET("api/listening/tracks")
    suspend fun getListeningTracks(
        @Header("Authorization") authorization: String,
        @Query("source") source: String? = null,
        @Query("sort") sort: String = "listenedMs",
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20,
    ): ListeningTracksResponse

    @POST("api/redemption-codes/redeem")
    suspend fun redeemCode(
        @Header("Authorization") authorization: String,
        @Body body: cn.partialy.pm.network.redemption.RedemptionRequest,
    ): retrofit2.Response<cn.partialy.pm.network.redemption.RedemptionResponse>

    @GET("api/redemption-codes/history")
    suspend fun getRedemptionHistory(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): retrofit2.Response<cn.partialy.pm.network.redemption.RedemptionHistoryResponse>

    @GET("api/checkin/status")
    suspend fun getCheckinStatus(
        @Header("Authorization") authorization: String?,
    ): CheckinStatusResponse

    @POST("api/checkin")
    suspend fun submitCheckin(
        @Header("Authorization") authorization: String,
        @Header("x-pm-device-token") deviceToken: String,
        @Body body: Map<String, String> = emptyMap(),
    ): CheckinSubmitResponse

    @GET("api/checkin/history")
    suspend fun getCheckinHistory(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int = 0,
        @Query("limit") limit: Int = 20,
    ): CheckinHistoryResponse

    @POST("api/listen-together/rooms")
    suspend fun createListenTogetherRoom(
        @Header("Authorization") authorization: String,
        @Body body: ListenTogetherCreateRoomRequest,
    ): ListenTogetherRoomResponse

    @GET("api/listen-together/rooms/{roomId}")
    suspend fun getListenTogetherRoom(
        @Header("Authorization") authorization: String,
        @Path("roomId") roomId: String,
    ): ListenTogetherRoomResponse

    @POST("api/shares")
    suspend fun createShare(
        @Header("Authorization") authorization: String,
        @Body body: ShareCreateRequest,
    ): ShareCreateResponse

    @GET("api/shares/public/{uuid}")
    suspend fun getPublicShare(
        @Path("uuid") uuid: String,
    ): SharePublicResponse

    @GET("api/cloud-music/summary")
    suspend fun getCloudMusicSummary(
        @Header("Authorization") authorization: String? = null,
    ): CloudMusicEnvelope<CloudMusicSummaryDto>

    @GET("api/cloud-music/v2/search")
    suspend fun searchCloudMusic(
        @Query("keyword") keyword: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): CloudMusicEnvelope<CloudMusicSearchDto>

    @GET("api/cloud-music/tracks/{uuid}")
    suspend fun getCloudMusicTrack(
        @Path("uuid") uuid: String,
    ): CloudMusicEnvelope<CloudMusicTrackDto>

    @GET("api/cloud-music/tracks/{uuid}/lyrics-url")
    suspend fun getCloudMusicLyricsUrl(
        @Path("uuid") uuid: String,
        @Query("includeText") includeText: Int = 1,
    ): CloudMusicEnvelope<CloudMusicSignedResourceDto>

    @POST("api/storage/uploads/{id}/parts")
    suspend fun storageUploadParts(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
        @Body body: cn.partialy.pm.network.storage.StorageUploadPartRequest,
    ): CloudMusicEnvelope<List<cn.partialy.pm.network.storage.StorageUploadPart>>

    @POST("api/cloud-music/submit/upload-sessions")
    suspend fun createCloudMusicUploadSession(
        @Header("Authorization") authorization: String,
        @Body body: CloudMusicUploadSessionRequest,
    ): CloudMusicEnvelope<CloudMusicUploadSessionDto>

    @POST("api/cloud-music/submit/{uuid}/assets/{kind}/reserve")
    suspend fun reserveCloudMusicAsset(
        @Header("Authorization") authorization: String,
        @Path("uuid") uuid: String,
        @Path("kind") kind: String,
        @Body body: CloudMusicAssetReserveRequest,
    ): CloudMusicEnvelope<CloudMusicAssetUploadTicketDto>

    @POST("api/cloud-music/submit/{uuid}/assets/{kind}/complete")
    suspend fun completeCloudMusicAsset(
        @Header("Authorization") authorization: String,
        @Path("uuid") uuid: String,
        @Path("kind") kind: String,
    ): CloudMusicEnvelope<CloudMusicTrackDto>

    @DELETE("api/cloud-music/submit/{uuid}/cover")
    suspend fun removeCloudMusicCover(
        @Header("Authorization") authorization: String,
        @Path("uuid") uuid: String,
    ): CloudMusicEnvelope<CloudMusicTrackDto>

    @POST("api/cloud-music/submit/{uuid}/save")
    suspend fun saveCloudMusicSubmission(
        @Header("Authorization") authorization: String,
        @Path("uuid") uuid: String,
        @Body body: CloudMusicSubmissionInput,
    ): CloudMusicEnvelope<CloudMusicTrackDto>

    @GET("api/cloud-music/v2/submit/my-history")
    suspend fun getCloudMusicSubmissionHistory(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): CloudMusicEnvelope<CloudMusicSubmissionHistoryDto>

    @POST("api/cloud-music/submit/{uuid}/resubmit")
    suspend fun resubmitCloudMusicSubmission(
        @Header("Authorization") authorization: String,
        @Path("uuid") uuid: String,
        @Body body: CloudMusicSubmissionInput,
    ): CloudMusicEnvelope<CloudMusicTrackDto>

    @GET("api/music-credentials/v2/leaderboard")
    suspend fun getContributionLeaderboardV2(
        @Header("Authorization") authorization: String?,
    ): Response<ContributionLoginResponse<MusicContributionLeaderboard>>

    @GET("api/music-credentials/leaderboard")
    suspend fun getContributionLeaderboard(
        @Header("Authorization") authorization: String,
    ): Response<ContributionLoginResponse<MusicContributionLeaderboard>>

    @GET("api/music-credentials/mine")
    suspend fun getMyMusicContributions(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): MusicContributionListResponse

    @GET("api/music-credentials/rewards/history")
    suspend fun getMyContributionRewards(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
        @Query("source") source: String? = null,
    ): ContributionLoginResponse<MusicContributionRewardPage>

    @POST("api/music-credentials/{id}/withdraw")
    suspend fun withdrawMusicContribution(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
    ): Response<MusicCredentialContributeResponse>

    @POST("api/music-credentials/{id}/appeal-20028")
    suspend fun appealMusicCredential20028(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
        @Body body: cn.partialy.pm.notification.Appeal20028Request = cn.partialy.pm.notification.Appeal20028Request(),
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.Appeal20028ResultDto>>

    @GET("api/music-credentials/login/capabilities")
    suspend fun getContributionLoginCapabilities(@Header("Authorization") authorization: String): Response<ContributionLoginResponse<ContributionLoginCapabilities>>
    @POST("api/music-credentials/login/sessions")
    suspend fun startContributionLogin(@Header("Authorization") authorization: String, @Body input: ContributionLoginStart): Response<ContributionLoginResponse<ContributionLoginSession>>
    @GET("api/music-credentials/login/sessions/{id}")
    suspend fun pollContributionLogin(@Header("Authorization") authorization: String, @Path("id") id: String): Response<ContributionLoginResponse<ContributionLoginSession>>
    @POST("api/music-credentials/login/sessions/{id}/sms/send")
    suspend fun sendContributionLoginSms(@Header("Authorization") authorization: String, @Path("id") id: String, @Body input: ContributionLoginPhone): Response<ContributionLoginResponse<ContributionLoginSession>>
    @POST("api/music-credentials/login/sessions/{id}/sms/verify")
    suspend fun verifyContributionLoginSms(@Header("Authorization") authorization: String, @Path("id") id: String, @Body input: ContributionLoginCode): Response<ContributionLoginResponse<ContributionLoginSession>>
    @DELETE("api/music-credentials/login/sessions/{id}")
    suspend fun cancelContributionLogin(@Header("Authorization") authorization: String, @Path("id") id: String): Response<ContributionLoginResponse<com.google.gson.JsonObject>>

    @GET("api/client/qa/list")
    suspend fun getQaPublicList(
        @Header("Authorization") authorization: String?,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
        @Query("keyword") keyword: String? = null,
    ): Response<QaApiResponse<QaPaginatedList<QaPublicListItemDto>>>

    @GET("api/client/qa/items/{id}")
    suspend fun getQaItemDetail(
        @Header("Authorization") authorization: String?,
        @Path("id") id: String,
    ): Response<QaApiResponse<QaDetailDto>>

    @GET("api/client/qa/items/{id}/comments")
    suspend fun getQaItemComments(
        @Header("Authorization") authorization: String?,
        @Path("id") id: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): Response<QaApiResponse<QaPaginatedList<QaCommentDto>>>

    @GET("api/client/qa/comments/{commentId}/replies")
    suspend fun getQaCommentReplies(
        @Header("Authorization") authorization: String?,
        @Path("commentId") commentId: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): Response<QaApiResponse<QaPaginatedList<QaReplyDto>>>

    @POST("api/client/qa/questions")
    suspend fun submitQaQuestion(
        @Header("Authorization") authorization: String,
        @Body body: QaSubmitQuestionRequest,
    ): Response<QaApiResponse<QaMyQuestionDto>>

    @GET("api/client/qa/my-questions")
    suspend fun getMyQaQuestions(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): Response<QaApiResponse<QaPaginatedList<QaMyQuestionDto>>>

    @GET("api/client/qa/my-questions/{id}")
    suspend fun getMyQaQuestionDetail(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
    ): Response<QaApiResponse<QaMyQuestionDto>>

    @POST("api/client/qa/items/{id}/comments")
    suspend fun postQaComment(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
        @Body body: QaPostCommentRequest,
    ): Response<QaApiResponse<JsonElement>>

    @GET("api/notifications/summary")
    suspend fun getNotificationSummary(
        @Header("Authorization") authorization: String,
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.StartupNotificationSummaryDto>>

    @GET("api/notifications")
    suspend fun listNotifications(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
        @Query("category") category: String? = null,
        @Query("unreadOnly") unreadOnly: String? = null,
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.NotificationListPageDto>>

    @GET("api/notifications/{id}")
    suspend fun getNotificationDetail(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
        @Query("markRead") markRead: String = "1",
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.NotificationDetailDto>>

    @POST("api/notifications/{id}/read")
    suspend fun markNotificationRead(
        @Header("Authorization") authorization: String,
        @Path("id") id: String,
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.NotificationMarkReadResultDto>>

    @POST("api/notifications/read-all")
    suspend fun markAllNotificationsRead(
        @Header("Authorization") authorization: String,
        @Body body: cn.partialy.pm.notification.NotificationMarkAllReadRequest,
    ): Response<cn.partialy.pm.notification.NotificationApiResponse<cn.partialy.pm.notification.NotificationMarkReadResultDto>>
}

data class MusicCredentialContributeResponse(
    val msg: String = "",
    val code: Int = 0,
    val success: Boolean = false,
    val data: MusicCredentialDecision? = null,
)

data class MusicCredentialDecision(
    val status: String? = null,
    val decision: String? = null,
    val reason: String? = null,
    val credentialId: String? = null,
    val submissionId: String? = null,
    val enabled: Boolean = false,
    val refreshScheduled: Boolean = false,
)

data class MusicContributionSelfSummary(
    val isContributor: Boolean = false,
    val rank: Int? = null,
    val level: Int? = null,
    val levelName: String? = null,
    val totalDownloadsEarned: Long = 0,
    val gapToTop3: Long? = null,
)

data class MusicContributionLeaderboard(
    val list: List<MusicContributionRank> = emptyList(),
    val limit: Int = 10,
    val updatedAt: Long = 0,
    val enabled: Boolean = true,
    val revision: Long = 0,
    val rankGap: Long? = null,
    val selfSummary: MusicContributionSelfSummary? = null,
)

data class MusicContributionRank(
    val rank: Int = 0,
    val displayName: String = "***",
    val avatarUrl: String? = null,
    val isContributor: Boolean = false,
    val level: Int? = null,
    val levelName: String? = null,
    val totalDownloadsEarned: Long? = null,
    val rewardDisplay: String? = null,
    val isSelf: Boolean = false,
)

data class MusicContributionListResponse(
    val success: Boolean = false,
    val msg: String = "",
    val data: MusicContributionList? = null,
)
data class MusicContributionList(
    val list: List<MusicContributionAccount> = emptyList(),
    val submissions: List<MusicContributionSubmission> = emptyList(),
    val rewards: List<MusicContributionReward> = emptyList(),
    val summary: MusicContributionSummary? = null,
    val hasMore: Boolean = false,
    val submissionsHasMore: Boolean? = null,
)
data class MusicContributionSummary(
    val isContributor: Boolean = false,
    val activeAccountCount: Int = 0,
    val totalDownloadsEarned: Long = 0,
    val todayContributionCount: Long? = null,
    val contributorGrowth: cn.partialy.pm.model.ContributorGrowth? = null,
    val recheckHour: Int? = null,
)
data class MusicContributionAccount(
    val id: String,
    val source: String,
    val enabled: Int,
    @com.google.gson.annotations.SerializedName("review_status") val reviewStatus: String? = null,
    @com.google.gson.annotations.SerializedName("check_status") val checkStatus: String? = null,
    @com.google.gson.annotations.SerializedName("valid_until") val validUntil: Long? = null,
    @com.google.gson.annotations.SerializedName("next_check_at") val nextCheckAt: Long? = null,
    @com.google.gson.annotations.SerializedName("refresh_next_run_at") val refreshNextRunAt: Long? = null,
    @com.google.gson.annotations.SerializedName("withdrawn_at") val withdrawnAt: Long? = null,
    val todayCount: Long = 0,
)
data class MusicContributionSubmission(
    val submissionId: String,
    val source: String,
    val decision: String,
    val reason: String? = null,
)
data class MusicContributionRewardPage(
    val list: List<MusicContributionReward> = emptyList(),
    val total: Long = 0,
    val offset: Int = 0,
    val limit: Int = 20,
    val hasMore: Boolean = false,
    val sourceFilter: String? = null,
)
data class MusicContributionReward(
    @com.google.gson.annotations.SerializedName("credential_id") val credentialId: String = "",
    val source: String = "",
    @com.google.gson.annotations.SerializedName("day_key") val dayKey: String = "",
    @com.google.gson.annotations.SerializedName("eligible_count") val eligibleCount: Long = 0,
    @com.google.gson.annotations.SerializedName("ratio_bps") val ratioBps: Int = 0,
    val amount: Long = 0,
    val status: String = "",
    @com.google.gson.annotations.SerializedName("created_at") val createdAt: Long = 0,
    @com.google.gson.annotations.SerializedName("updated_at") val updatedAt: Long = 0,
)

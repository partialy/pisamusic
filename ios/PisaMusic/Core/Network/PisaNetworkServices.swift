import Foundation

/// 应用级服务组。系统请求与音源网关共用连接能力，但分别管理鉴权与签名。
final class PisaNetworkServices {
    #if canImport(UIKit)
    static let shared = PisaNetworkServices(environment: .current, metadata: .current())
    #endif

    let environment: APIEnvironment
    let vault: CredentialVault
    let system: SystemAPIClient
    let device: DeviceIdentityService
    let gateway: MusicGatewayClient
    let bootstrap: AppBootstrapStore
    let nativeMusic: NativeMusicClient
    let qqNative: QQNativeClient
    let publicPlaylists: PublicPlaylistRepository
    let account: AccountAPI
    let profile: AccountProfileAPI
    let library: AccountLibraryAPI
    let playback: SystemPlaybackLinkResolver
    let qualities: SongQualityRepository
    let downloads: SongDownloadAPI
    let lyrics: LyricRepository
    let home: HomeCatalogRepository
    let cloudMusic: CloudMusicRepository
    let search: MusicSearchRepository

    init(environment: APIEnvironment, metadata: DeviceMetadata, signingMaterial: SystemSigningMaterial? = nil) {
        self.environment = environment
        let transport = APITransport()
        let vault = CredentialVault(environment: environment)
        let system = SystemAPIClient(environment: environment, deviceModel: metadata.model, transport: transport, signingMaterial: signingMaterial)
        let device = DeviceIdentityService(api: system, metadata: metadata, vault: vault)
        self.vault = vault
        self.system = system
        self.device = device
        let gateway = MusicGatewayClient(system: system, transport: transport)
        self.gateway = gateway
        bootstrap = AppBootstrapStore(gateway: gateway, device: device, environment: environment)
        let nativeMusic = NativeMusicClient(transport: transport)
        self.nativeMusic = nativeMusic
        let qqNative = QQNativeClient(transport: transport)
        self.qqNative = qqNative
        let publicPlaylists = PublicPlaylistRepository(gateway: gateway, native: nativeMusic)
        self.publicPlaylists = publicPlaylists
        account = AccountAPI(system: system, device: device)
        profile = AccountProfileAPI(system: system, device: device)
        library = AccountLibraryAPI(system: system, device: device)
        lyrics = LyricRepository(system: system, gateway: gateway)
        cloudMusic = CloudMusicRepository(system: system)
        home = HomeCatalogRepository(gateway: gateway, native: nativeMusic, publicPlaylists: publicPlaylists)
        search = MusicSearchRepository(system: system, gateway: gateway, publicPlaylists: publicPlaylists, native: nativeMusic, qqNative: qqNative)
        playback = SystemPlaybackLinkResolver(system: system, device: device, gateway: gateway)
        qualities = SongQualityRepository(system: system, gateway: gateway, device: device)
        downloads = SongDownloadAPI(system: system, device: device)
    }
}

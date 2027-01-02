import Foundation
import AVFoundation
#if canImport(UIKit)
import MediaPlayer
import UIKit
#endif

/// 原生播放服务统一协调队列、取链、音频引擎、定时器和系统媒体控制。
@MainActor
final class NativePlaybackService: PlaybackService {
    private enum Phase { case idle, resolving, preparing, ready, failed }
    private var queueState: PlaybackQueueState
    private let resolver: any PlaybackLinkResolving
    private let lyrics: (any LyricLoading)?
    private var lyricTask: Task<Void, Never>?
    private var lyricState: PlaybackLyricState = .idle
    private var playbackSessionID: UUID?
    private var clockSampleUptime: TimeInterval?
    private var lastSystemPublication = -Double.infinity
    private var lastQueueSave = -Double.infinity
    private let audio: AVPlayerAudioEngine
    private let environment: APIEnvironment
    private var observer: ((PlaybackSnapshot) -> Void)?
    private var identityProvider: () -> PlaybackIdentity = { .init() }
    private var identity = PlaybackIdentity()
    private var phase: Phase = .idle
    private var generation = 0
    private var seekRevision = 0
    private var resolution: Task<Void, Never>?
    private var sleepTask: Task<Void, Never>?
    private var requested = false
    private var pendingSeek: TimeInterval?
    private var seeking = false
    private var qualityKey: String?
    private var qualityLabel: String?
    private var qualityPreferences: [String: String]
    private var qualityResolution: Task<Void, Never>?
    private var pendingQualityKey: String?
    private var qualityRequestID = UUID()
    private var qualityRollback: QualityRollback?

    private struct QualityRollback {
        let url: URL
        let key: String?
        let label: String?
        let source: String
        let preference: String?
    }

    private var currentPreferredQuality: String? {
        snapshotTrackSource.flatMap { qualityPreferences[$0] }
    }
    private var snapshotTrackSource: String? { queueState.snapshot.currentTrack?.syncSource }
    private var qualityPreferencesKey: PreferenceKey<[String: String]> { PreferenceKeys.qualities(environment) }

    private var activeLink: URL?
    private var retriedMedia = false
    private var failure: PlaybackFailure?
    private var notificationObservers: [NSObjectProtocol] = []
    private var resumeAfterInterruption = false
    #if canImport(UIKit)
    private var mediaArtworkID: String?
    private var mediaArtwork: MPMediaItemArtwork?
    private var mediaArtworkTask: Task<Void, Never>?
    #endif

    var snapshot: PlaybackSnapshot {
        var result = queueState.snapshot
        result.playbackSessionID = playbackSessionID
        result.clockSampleUptime = clockSampleUptime
        result.clockRevision = seekRevision
        result.lyricState = lyricState
        result.effectiveQualityLabel = qualityLabel
        result.requestedQualityKey = pendingQualityKey ?? currentPreferredQuality
        result.isSwitchingQuality = qualityResolution != nil || qualityRollback != nil
        return result
    }
    var isNative: Bool { true }

    init(resolver: any PlaybackLinkResolving, environment: APIEnvironment, lyrics: (any LyricLoading)? = nil, audio: AVPlayerAudioEngine? = nil, initialIdentity: PlaybackIdentity = .init()) {
        self.environment = environment
        identity = initialIdentity
        identityProvider = { initialIdentity }
        qualityPreferences = PreferenceStore.shared.value(PreferenceKeys.qualities(environment))
        self.resolver = resolver
        self.lyrics = lyrics
        self.audio = audio ?? .init()
        queueState = PlaybackQueueState(startsPlaying: false, historyRepository: .init(environment: environment, userID: initialIdentity.userID), includeExamples: false)
        queueState.selectQuality(PreferenceStore.shared.value(PreferenceKeys.defaultQuality(environment)))
        restorePlaybackPreferences()
        self.audio.setVolume(snapshot.volume)
        self.audio.onEvent = { [weak self] event in self?.handle(event) }
        configureSystemControls()
    }

    func observe(_ observer: ((PlaybackSnapshot) -> Void)?) { self.observer = observer }

    func configureIdentity(_ provider: @escaping () -> PlaybackIdentity) {
        identityProvider = provider
        let next = provider()
        if next.userID != identity.userID || next.generation != identity.generation {
            synchronizePosition()
            queueState.persistCurrent(replaceTracks: false)
            let quality = snapshot.selectedQuality
            cancelLyrics(); cancelMedia(); requested = false; phase = .idle; failure = nil; qualityKey = nil; qualityLabel = nil
            audio.deactivateSession()
            queueState = PlaybackQueueState(startsPlaying: false, historyRepository: .init(environment: environment, userID: next.userID), includeExamples: false)
            queueState.selectQuality(quality); restorePlaybackPreferences()
            sleepTask?.cancel(); sleepTask = nil
            lastQueueSave = -Double.infinity
            publish()
        }
        identity = next
    }

    func play(_ track: TrackSummary, queue: [TrackSummary], queueTitle: String?) {
        synchronizePosition()
        queueState.play(track, queue: queue, queueTitle: queueTitle)
        begin(position: 0, play: true)
        persistQueue(replaceTracks: true, includeHistory: true)
    }
    func selectTrack(at index: Int) {
        guard snapshot.queue.indices.contains(index) else { return }
        if snapshot.index == index { if !requested { togglePlayback() }; return }
        synchronizePosition(); queueState.selectTrack(at: index); begin(position: 0, play: true)
        persistQueue()
    }
    func togglePlayback() { setPlayback(!requested) }

    private func setPlayback(_ play: Bool) {
        resumeAfterInterruption = false
        guard snapshot.currentTrack != nil, play != requested else { return }
        requested = play
        if play {
            switch phase {
            case .idle, .failed: begin(position: snapshot.elapsed, play: true, newSession: playbackSessionID == nil)
            case .ready where !seeking: startAudio()
            default: publish()
            }
        } else {
            audio.pause()
            publish()
            persistQueue()
            audio.deactivateSession(after: .milliseconds(350))
        }
    }

    func skip(by offset: Int) {
        guard !snapshot.queue.isEmpty else { return }
        synchronizePosition(); queueState.skip(by: offset); begin(position: 0, play: true)
        persistQueue()
    }
    func seek(to position: TimeInterval) {
        guard snapshot.currentTrack != nil, position.isFinite else { return }
        let duration = snapshot.currentTrack?.duration ?? 0
        let target = duration > 0 ? min(max(0, position), duration) : max(0, position)
        pendingSeek = target
        if phase == .ready { performSeek(target) }
        else { seekRevision += 1; publish(position: target) }
        persistQueue()
    }
    func appendToQueue(_ tracks: [TrackSummary]) -> TrackAddResult {
        let hadTrack = snapshot.currentTrack != nil
        let result = queueState.appendToQueue(tracks)
        guard result.added > 0 else { return result }
        if !hadTrack, let track = snapshot.currentTrack { startLyricsSession(track) }
        publish()
        persistQueue(replaceTracks: true)
        return result
    }

    @discardableResult
    func enqueueNext(_ tracks: [TrackSummary]) -> Bool {
        let hadTrack = snapshot.currentTrack != nil
        guard queueState.enqueueNext(tracks) else { return false }
        if !hadTrack, let track = snapshot.currentTrack { startLyricsSession(track) }
        publish()
        persistQueue(replaceTracks: true)
        return true
    }
    func moveQueueTracks(from offsets: IndexSet, to destination: Int) {
        queueState.moveQueueTracks(from: offsets, to: destination); publish()
        persistQueue(replaceTracks: true)
    }
    func restoreQueueHistory(id: UUID) {
        guard snapshot.queueHistory.contains(where: { $0.id == id }) else { return }
        synchronizePosition(); queueState.restoreQueueHistory(id: id)
        PreferenceStore.shared.set(snapshot.playMode, for: PreferenceKeys.playMode)
        begin(position: snapshot.elapsed, play: true)
        persistQueue(replaceTracks: true, includeHistory: true)
    }
    func togglePlayMode() {
        queueState.togglePlayMode()
        PreferenceStore.shared.set(snapshot.playMode, for: PreferenceKeys.playMode)
        publish()
        persistQueue()
    }
    func toggleFavorite(_ trackID: String) { queueState.toggleFavorite(trackID); publish() }
    func selectQuality(_ option: AudioQualityOption) {
        guard snapshot.selectedQuality != option || currentPreferredQuality != nil else { return }
        synchronizePosition()
        queueState.selectQuality(option)
        PreferenceStore.shared.set(option, for: PreferenceKeys.defaultQuality(environment))
        if let source = snapshotTrackSource, !["local", "cloud"].contains(source) {
            switchQuality(key: nil, source: source)
        } else { publish() }
    }

    func selectQuality(key: String) {
        guard let source = snapshotTrackSource, !["local", "cloud"].contains(source),
              key.hasPrefix(source + ":") || (source == "wy" && (key.hasPrefix("wy-level:") || key.hasPrefix("wy-br:"))) else { return }
        guard key != pendingQualityKey, key != currentPreferredQuality || key != qualityKey else { return }
        if qualityResolution == nil, phase == .ready, key == qualityKey {
            saveQuality(key, source: source); publish(); return
        }
        switchQuality(key: key, source: source)
    }

    private func saveQuality(_ key: String?, source: String) {
        qualityPreferences[source] = key
        PreferenceStore.shared.set(qualityPreferences, for: qualityPreferencesKey)
    }

    /// 先取得新档位链接，成功后才替换当前 AVPlayerItem，保留 Session 与最新进度。
    private func switchQuality(key: String?, source: String) {
        guard let track = snapshot.currentTrack else { return }
        synchronizePosition()
        guard phase == .ready, let previousURL = activeLink else {
            saveQuality(key, source: source)
            if phase != .idle { begin(position: snapshot.elapsed, play: requested, newSession: false) }
            else { publish() }
            return
        }
        qualityResolution?.cancel()
        let id = UUID(), expected = generation, scope = identityProvider(), option = snapshot.selectedQuality
        qualityRequestID = id
        pendingQualityKey = key
        failure = nil
        qualityResolution = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await resolver.resolve(track: track, quality: option, exactQualityKey: key, identity: scope)
                try Task.checkCancellation()
                guard self.qualityRequestID == id, self.generation == expected, self.identityProvider().generation == scope.generation else { return }
                self.synchronizePosition()
                let position = self.pendingSeek ?? self.snapshot.elapsed
                let rollback = QualityRollback(url: previousURL, key: self.qualityKey, label: self.qualityLabel, source: source, preference: self.currentPreferredQuality)
                self.qualityResolution = nil
                self.cancelMedia()
                self.qualityRollback = rollback
                self.saveQuality(key, source: source)
                self.pendingSeek = position
                self.phase = .preparing
                self.activeLink = result.url
                self.qualityKey = result.qualityKey
                self.qualityLabel = result.qualityLabel
                self.loadMedia(result, track: track)
                self.publish(position: position)
            } catch {
                guard self.qualityRequestID == id, self.generation == expected, !Task.isCancelled else { return }
                self.qualityResolution = nil; self.pendingQualityKey = nil
                self.failure = .init(message: error.localizedDescription, kind: self.failureKind(for: error))
                self.publish()
            }
        }
        publish()
    }
    func updateTuning(_ tuning: PlaybackTuning) {
        // AVPlayer 提供保音高倍速；独立升降调需后续 DSP 音频处理。
        queueState.updateTuning(.init(speed: tuning.speed, pitchSemitones: 0))
        PreferenceStore.shared.set(snapshot.tuning, for: PreferenceKeys.tuning)
        audio.updateSpeed(snapshot.tuning.speed); publish()
    }
    func setSleepTimer(_ minutes: Int?) {
        sleepTask?.cancel(); queueState.setSleepTimer(minutes); publish()
        if let minutes, minutes > 0 {
            sleepTask = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(Double(minutes) * 60)) } catch { return }
                guard let self else { return }
                self.queueState.setSleepTimer(nil); self.setPlayback(false); self.publish()
            }
        }
    }
    func setVolume(_ volume: Double) {
        queueState.setVolume(volume)
        audio.setVolume(snapshot.volume)
        PreferenceStore.shared.set(snapshot.volume, for: PreferenceKeys.volume)
        observer?(snapshot)
    }
    func updateFlowBackgroundConfig(_ config: FlowBackgroundConfig) {
        queueState.updateFlowBackgroundConfig(config)
        PreferenceStore.shared.set(snapshot.flowBackgroundConfig, for: PreferenceKeys.flowBackground)
        publish()
    }

    private func restorePlaybackPreferences() {
        let preferences = PreferenceStore.shared
        queueState.setPlayMode(preferences.value(PreferenceKeys.playMode))
        queueState.updateTuning(preferences.value(PreferenceKeys.tuning))
        queueState.setVolume(preferences.value(PreferenceKeys.volume))
        queueState.updateFlowBackgroundConfig(preferences.value(PreferenceKeys.flowBackground))
    }

    private func cancelLyrics() {
        lyricTask?.cancel(); lyricTask = nil
        playbackSessionID = nil
        lyricState = .idle
        clockSampleUptime = nil
    }

    private func startLyricsSession(_ track: TrackSummary) {
        cancelLyrics()
        let session = UUID()
        playbackSessionID = session
        loadLyrics(track, session: session)
    }

    func retryLyrics() {
        guard let track = snapshot.currentTrack, let session = playbackSessionID, lyricState == .failed else { return }
        loadLyrics(track, session: session)
        observer?(snapshot)
    }

    private func loadLyrics(_ track: TrackSummary, session: UUID) {
        guard let lyrics, track.syncID != nil || track.localMedia != nil else { lyricState = .unavailable; return }
        lyricTask?.cancel()
        lyricState = .loading
        lyricTask = Task { [weak self] in
            do {
                let document = try await lyrics.lyrics(for: track)
                try Task.checkCancellation()
                guard let self, self.playbackSessionID == session else { return }
                self.lyricState = document.map(PlaybackLyricState.available) ?? .unavailable
                self.observer?(self.snapshot)
            } catch is CancellationError {} catch {
                guard let self, self.playbackSessionID == session, !Task.isCancelled else { return }
                self.lyricState = .failed
                self.observer?(self.snapshot)
            }
        }
    }

    private func begin(position: TimeInterval, play: Bool, newSession: Bool = true) {
        guard let track = snapshot.currentTrack else { return }
        if newSession || playbackSessionID == nil { startLyricsSession(track) }
        cancelMedia(); requested = play; phase = .resolving; pendingSeek = max(0, position); failure = nil; qualityKey = nil; qualityLabel = nil
        let expected = generation, choice = snapshot.selectedQuality, scope = identityProvider()
        let exactKey = track.downloadTaskID == nil ? currentPreferredQuality : nil
        publish(position: pendingSeek)
        resolution = Task { [weak self] in
            guard let self else { return }
            do {
                let result: ResolvedPlaybackLink
                do {
                    result = try await resolver.resolve(track: track, quality: choice, exactQualityKey: exactKey, identity: scope)
                } catch PlaybackLinkError.qualityUnavailable {
                    guard self.generation == expected, !Task.isCancelled else { return }
                    if let source = track.syncSource { self.saveQuality(nil, source: source) }
                    result = try await resolver.resolve(track: track, quality: choice, identity: scope)
                } catch PlaybackLinkError.unavailable where newSession && exactKey != nil {
                    guard self.generation == expected, !Task.isCancelled else { return }
                    result = try await resolver.resolve(track: track, quality: .standard, identity: scope)
                } catch let error as APIError where newSession && exactKey != nil && error.httpStatus == 502 {
                    guard self.generation == expected, !Task.isCancelled else { return }
                    result = try await resolver.resolve(track: track, quality: .standard, identity: scope)
                }
                try Task.checkCancellation()
                let active = identityProvider()
                guard generation == expected, snapshot.currentTrack?.id == track.id, active.userID == scope.userID, active.generation == scope.generation else { return }
                activeLink = result.url; qualityKey = result.qualityKey; qualityLabel = result.qualityLabel; phase = .preparing
                loadMedia(result, track: track); publish(position: pendingSeek)
            } catch is CancellationError {} catch {
                guard generation == expected else { return }
                fail(error.localizedDescription, kind: failureKind(for: error))
            }
        }
    }

    private func loadMedia(_ result: ResolvedPlaybackLink, track: TrackSummary) {
        let descriptor: AudioCacheDescriptor?
        if PreferenceStore.shared.value(PreferenceKeys.audioCacheEnabled),
           let source = track.syncSource, !["local", "cloud"].contains(source),
           let id = track.syncID, let quality = result.qualityKey,
           quality.hasPrefix(source + ":") || (source == "wy" && (quality.hasPrefix("wy-level:") || quality.hasPrefix("wy-br:"))),
           result.url.scheme == "https" {
            descriptor = .init(identity: "\(environment.rawValue)|\(identityProvider().userID ?? "guest")|\(source)|\(id)|\(quality)")
        } else { descriptor = nil }
        audio.load(result.url, cache: descriptor)
    }

    private func cancelMedia() {
        generation += 1; seekRevision += 1; resolution?.cancel(); resolution = nil; pendingSeek = nil; seeking = false
        qualityResolution?.cancel(); qualityResolution = nil; qualityRequestID = UUID(); pendingQualityKey = nil; qualityRollback = nil
        activeLink = nil; retriedMedia = false
        audio.stop()
    }

    private func handle(_ event: AVPlayerAudioEngine.Event) {
        switch event {
        case .ready:
            guard phase == .preparing else { return }
            phase = .ready
            qualityRollback = nil
            if let position = pendingSeek, position > 0 { performSeek(position) }
            else { pendingSeek = nil; if requested { startAudio() } else { publish() } }
        case .changed:
            if phase == .ready || phase == .preparing { publish(position: seeking || phase == .preparing ? pendingSeek : nil) }
        case .clockSample:
            if phase == .ready { publish(position: seeking ? pendingSeek : nil, refreshSystemControls: false) }
        case .ended:
            guard phase == .ready, requested else { return }
            if snapshot.playMode == .single { begin(position: 0, play: true) }
            else { skip(by: 1) }
        case .failed:
            guard phase == .ready || phase == .preparing else { return }
            if audio.usesCacheLoader, let url = activeLink {
                // Range 或媒体类型不兼容时立即退回原生 AVPlayer，保留进度和音质。
                pendingSeek = pendingSeek ?? snapshot.elapsed
                phase = .preparing
                audio.load(url)
                publish(position: pendingSeek)
            } else if let rollback = qualityRollback { restoreQuality(rollback) }
            else { retryInitialMediaOrFail() }
        }
    }

    private func restoreQuality(_ rollback: QualityRollback) {
        let position = pendingSeek ?? snapshot.elapsed
        cancelMedia()
        saveQuality(rollback.preference, source: rollback.source)
        qualityKey = rollback.key; qualityLabel = rollback.label; activeLink = rollback.url
        pendingSeek = position; phase = .preparing
        failure = .init(message: "新音质播放失败，已恢复原音质")
        audio.load(rollback.url); publish(position: position)
    }

    /// 首次起播的瞬时媒体错误允许同一已发放链接重建一次，不重复取链或扣游客次数。
    private func retryInitialMediaOrFail() {
        guard requested, !retriedMedia, let url = activeLink, phase == .preparing || audio.state.position < 0.2 else {
            fail(PlaybackLinkError.mediaFailed.localizedDescription)
            return
        }
        retriedMedia = true
        let expected = generation
        phase = .preparing
        pendingSeek = pendingSeek ?? snapshot.elapsed
        audio.stop(); publish(position: pendingSeek)
        resolution = Task { [weak self] in
            do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
            guard let self, self.generation == expected, self.phase == .preparing else { return }
            self.audio.load(url)
        }
    }

    private func performSeek(_ position: TimeInterval) {
        seekRevision += 1
        let seekID = seekRevision, expected = generation
        seeking = true; pendingSeek = position
        audio.cancelPendingStart()
        publish(position: position)
        audio.seek(to: position) { [weak self] success in
            guard let self, generation == expected, seekRevision == seekID else { return }
            seeking = false; pendingSeek = nil
            if requested && success { startAudio() }
            else { publish() }
        }
    }

    private func startAudio() {
        guard requested, phase == .ready, !seeking else { return }
        // 先刷新播放意图，系统会话激活在后台完成后才启动实际音频。
        publish()
        audio.play(speed: snapshot.tuning.speed) { [weak self] result in
            guard let self, self.requested, self.phase == .ready, !self.seeking else { return }
            switch result {
            case .success: self.publish()
            case .failure: self.fail("无法启用音频播放，请重试")
            }
        }
    }

    private func failureKind(for error: Error) -> PlaybackFailure.Kind {
        guard let api = error as? APIError else { return .general }
        switch api.errorKey {
        case "GUEST_PLAYBACK_QUOTA_EXCEEDED": return .guestPlaybackQuotaExceeded
        case "GUEST_PLAYBACK_QUOTA_BUSY": return .guestPlaybackQuotaBusy
        default: return .general
        }
    }

    private func fail(_ message: String, kind: PlaybackFailure.Kind = .general) {
        let position = pendingSeek ?? (phase == .ready ? audio.state.position : snapshot.elapsed)
        qualityResolution?.cancel(); qualityResolution = nil; qualityRequestID = UUID(); pendingQualityKey = nil; qualityRollback = nil
        requested = false; phase = .failed; failure = .init(message: message, kind: kind)
        activeLink = nil
        audio.stop(); audio.deactivateSession(); pendingSeek = nil; seeking = false; publish(position: position)
    }

    private func synchronizePosition() {
        if phase == .ready { publish(position: pendingSeek ?? audio.state.position, notify: false) }
    }

    private func publish(
        position: TimeInterval? = nil, notify: Bool = true, refreshSystemControls: Bool = true
    ) {
        let state = audio.state
        let isReady = phase == .ready
        let elapsed = position ?? pendingSeek ?? (isReady ? state.position : snapshot.elapsed)
        let buffering = requested && (phase == .resolving || phase == .preparing || (isReady && !state.playing))
        queueState.synchronize(position: elapsed, duration: isReady ? state.duration : nil,
            playing: isReady && requested && state.playing && !seeking, requested: requested, buffering: buffering,
            failure: failure, qualityKey: qualityKey)
        let now = ProcessInfo.processInfo.systemUptime
        clockSampleUptime = now
        if isReady, requested, state.playing, now - lastQueueSave >= 10 { persistQueue() }
        if notify {
            observer?(snapshot)
            if refreshSystemControls || now - lastSystemPublication >= 2 {
                lastSystemPublication = now
                updateSystemNowPlaying()
            }
        }
    }

    private func persistQueue(replaceTracks: Bool = false, includeHistory: Bool = false) {
        queueState.persistCurrent(replaceTracks: replaceTracks, includeHistory: includeHistory)
        lastQueueSave = ProcessInfo.processInfo.systemUptime
    }

    private func configureSystemControls() {
        #if canImport(UIKit)
        notificationObservers.append(NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.synchronizePosition(); self?.persistQueue() }
        })
        let commands = MPRemoteCommandCenter.shared()
        commands.playCommand.addTarget { [weak self] _ in Task { @MainActor in self?.setPlayback(true) }; return .success }
        commands.pauseCommand.addTarget { [weak self] _ in Task { @MainActor in self?.setPlayback(false) }; return .success }
        commands.togglePlayPauseCommand.addTarget { [weak self] _ in Task { @MainActor in self?.togglePlayback() }; return .success }
        commands.nextTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.skip(by: 1) }; return .success }
        commands.previousTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.skip(by: -1) }; return .success }
        commands.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let position = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime else { return .commandFailed }
            Task { @MainActor in self?.seek(to: position) }; return .success
        }
        notificationObservers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let options = note.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
            Task { @MainActor in
                guard let self else { return }
                if type == AVAudioSession.InterruptionType.began.rawValue {
                    let wasRequested = self.requested; self.setPlayback(false); self.resumeAfterInterruption = wasRequested
                } else if type == AVAudioSession.InterruptionType.ended.rawValue {
                    let shouldResume = self.resumeAfterInterruption && AVAudioSession.InterruptionOptions(rawValue: options).contains(.shouldResume)
                    self.resumeAfterInterruption = false
                    if shouldResume { self.setPlayback(true) }
                }
            }
        })
        notificationObservers.append(NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] note in
            let reason = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt
            if reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { Task { @MainActor in self?.setPlayback(false) } }
        })
        #endif
    }

    private func updateSystemNowPlaying() {
        #if canImport(UIKit)
        let commands = MPRemoteCommandCenter.shared()
        let hasTrack = snapshot.currentTrack != nil
        commands.playCommand.isEnabled = hasTrack; commands.pauseCommand.isEnabled = hasTrack
        commands.togglePlayPauseCommand.isEnabled = hasTrack; commands.changePlaybackPositionCommand.isEnabled = hasTrack
        commands.nextTrackCommand.isEnabled = snapshot.queue.count > 1; commands.previousTrackCommand.isEnabled = hasTrack
        guard let track = snapshot.currentTrack else {
            mediaArtworkTask?.cancel(); mediaArtworkID = nil; mediaArtwork = nil
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        if mediaArtworkID != track.id {
            mediaArtworkTask?.cancel(); mediaArtworkID = track.id; mediaArtwork = nil
            if let placeholder = UIImage(named: track.artwork) { mediaArtwork = MPMediaItemArtwork(boundsSize: placeholder.size) { _ in placeholder } }
            let candidates = track.artworkReference?.candidates(size: 720) ?? track.remoteArtworkURL.map { [$0] } ?? []
            if !candidates.isEmpty {
                mediaArtworkTask = Task { [weak self] in
                    guard let image = await ArtworkLoader.shared.image(candidates: candidates, size: 720, publicArtwork: track.artworkReference?.permitsPublicCache == true),
                          let self, !Task.isCancelled, self.snapshot.currentTrack?.id == track.id else { return }
                    self.mediaArtwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                    self.updateSystemNowPlaying()
                }
            }
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: track.title, MPMediaItemPropertyArtist: track.artist, MPMediaItemPropertyAlbumTitle: track.album,
            MPMediaItemPropertyPlaybackDuration: track.duration, MPNowPlayingInfoPropertyElapsedPlaybackTime: snapshot.elapsed,
            MPNowPlayingInfoPropertyPlaybackRate: snapshot.isPlaying ? snapshot.tuning.speed : 0
        ]
        if let mediaArtwork { info[MPMediaItemPropertyArtwork] = mediaArtwork }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        #endif
    }
}

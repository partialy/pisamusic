import SwiftUI
import WebKit

/// 独立非持久 WKWebView 登录容器（关闭即释放 Cookie 与缓存）：
/// - 遵循 `WebMusicLoginSpec` 的 HTTPS 域名白名单与桌面 UA；
/// - 处理 `target="_blank"` / `window.open` OAuth 弹窗并在当前视图内打开；
/// - 导入前校验当前主页面是否位于目标官网域；
/// - 右上角点击「导入COOKIE」抓取目标域有效 Cookie（千千额外读取 `localStorage`）。
struct ThirdPartyWebLoginSheet: View {
    let spec: WebMusicLoginSpec
    let onAuthorized: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(ThirdPartyAccountStore.self) private var store
    @State private var controller = WebLoginController()
    @State private var attempt: ThirdPartyLoginAttempt?
    @State private var isImporting = false
    @State private var notice: PisaMessage?

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: "\(spec.provider.title)网页登录", onBack: { cancelAttempt(); dismiss() }) {
                Button(isImporting ? "导入中…" : "导入COOKIE") {
                    attempt?.run { candidate in await importCredentials(candidate) }
                }
                .font(.subheadline.weight(.semibold))
                .disabled(isImporting || attempt?.isActive != true)
                .accessibilityIdentifier("thirdParty.web.importCookie")
            }

            if let notice {
                PisaMessageText(message: notice)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 6)
            }

            ZStack(alignment: .top) {
                ThirdPartyWebViewRepresentable(spec: spec, controller: controller)
                if controller.isLoading {
                    ProgressView()
                        .progressViewStyle(.linear)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(PisaTheme.canvas)
        .task {
            if attempt == nil { attempt = store.beginLogin(spec.provider) }
            if attempt == nil { notice = .init("正在清除凭据，请稍后重试", tone: .warning) }
        }
        .onChange(of: attempt?.isActive) { _, active in
            if active == false { dismiss() }
        }
        .onDisappear {
            cancelAttempt()
            controller.cleanup()
        }
    }

    private func cancelAttempt() {
        if let attempt {
            self.attempt = nil
            store.cancelLogin(attempt)
        }
    }

    private func importCredentials(_ candidate: ThirdPartyLoginAttempt) async {
        guard candidate.isActive, !Task.isCancelled, !isImporting else { return }
        guard let currentURL = controller.currentURL, spec.isTargetOrigin(url: currentURL) else {
            notice = .init("请先在当前网页完成登录，返回官网页面后再点击导入", tone: .warning)
            return
        }
        isImporting = true
        notice = nil
        defer { isImporting = false }
        let (cookies, storage) = await controller.captureCredentials(spec: spec)
        do {
            try candidate.check()
            guard let url = controller.currentURL, spec.isTargetOrigin(url: url) else {
                throw ThirdPartyAuthError.invalidInput("当前网页已离开官网，请重新导入")
            }
            try await store.importWebCookie(attempt: candidate, cookieMap: cookies, localStorage: storage)
            try candidate.check()
            onAuthorized()
            dismiss()
        } catch is CancellationError {
            if candidate.isActive && !Task.isCancelled {
                notice = .init("导入请求已中止，请重试", tone: .warning)
            }
        } catch {
            guard candidate.isActive else { return }
            notice = .init(error.localizedDescription, tone: .error)
        }
    }
}

@Observable
private final class WebLoginController {
    var isLoading = false
    @ObservationIgnored weak var webView: WKWebView?

    var currentURL: URL? {
        webView?.url
    }

    func captureCredentials(spec: WebMusicLoginSpec) async -> ([String: String], [String: String]) {
        guard let webView else { return ([:], [:]) }
        let cookieStore = webView.configuration.websiteDataStore.httpCookieStore
        let allCookies = await cookieStore.allCookies()
        let now = Date()
        var map: [String: String] = [:]
        for cookie in allCookies where spec.matchesCookieDomain(cookie.domain) {
            if let exp = cookie.expiresDate, exp <= now { continue }
            if !cookie.value.isEmpty {
                map[cookie.name] = cookie.value
            }
        }
        var storage: [String: String] = [:]
        if spec.readsQianqianLocalStorage {
            let script = """
            (function() {
                try {
                    return {
                        access_token: localStorage.getItem('access_token') || '',
                        uid: localStorage.getItem('uid') || ''
                    };
                } catch (e) {
                    return {};
                }
            })();
            """
            if let result = try? await webView.evaluateJavaScript(script) as? [String: Any] {
                for (key, value) in result {
                    if let str = value as? String, !str.isEmpty {
                        storage[key] = str
                    }
                }
            }
        }
        return (map, storage)
    }

    func cleanup() {
        guard let webView else { return }
        webView.stopLoading()
        webView.navigationDelegate = nil
        webView.uiDelegate = nil
        let dataStore = webView.configuration.websiteDataStore
        let types = WKWebsiteDataStore.allWebsiteDataTypes()
        dataStore.removeData(ofTypes: types, modifiedSince: .distantPast) {}
    }
}

private struct ThirdPartyWebViewRepresentable: UIViewRepresentable {
    let spec: WebMusicLoginSpec
    let controller: WebLoginController

    func makeCoordinator() -> Coordinator {
        Coordinator(spec: spec, controller: controller)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        let webView = WKWebView(frame: .zero, configuration: config)
        if spec.usesDesktopUserAgent {
            webView.customUserAgent = WebMusicLoginSpec.desktopUserAgent
        }
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        controller.webView = webView
        webView.load(URLRequest(url: spec.loginURL))
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        let spec: WebMusicLoginSpec
        let controller: WebLoginController

        init(spec: WebMusicLoginSpec, controller: WebLoginController) {
            self.spec = spec
            self.controller = controller
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.cancel)
                return
            }
            if url.absoluteString == "about:blank" {
                decisionHandler(.allow)
                return
            }
            // 子框架放行 HTTPS 以确保 QQ/微信扫码与滑块验证码 iframe 正常加载；主文档严格校验域名白名单。
            if let targetFrame = navigationAction.targetFrame, !targetFrame.isMainFrame {
                let isHTTPS = url.scheme?.lowercased() == "https"
                decisionHandler(isHTTPS ? .allow : .cancel)
                return
            }
            decisionHandler(spec.permits(url: url) ? .allow : .cancel)
        }

        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if navigationAction.targetFrame == nil,
               let url = navigationAction.request.url,
               spec.permits(url: url) {
                webView.load(navigationAction.request)
            }
            return nil
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            controller.isLoading = true
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            controller.isLoading = false
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            controller.isLoading = false
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            controller.isLoading = false
        }
    }
}

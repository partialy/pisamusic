import SwiftUI

/// 对齐 Android `SongDownloadQuotaDialog`：区分单日硬上限、常规/永久配额不足与游客登录引导。
struct DownloadQuotaSheet: View {
    let presentation: SongDownloadQuotaPresentation
    let onDismiss: () -> Void
    let onLogin: () -> Void
    let onRedeem: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            HStack(spacing: 10) {
                Image(systemName: presentation.isDailyHardLimit ? "clock.badge.exclamationmark" : "arrow.down.circle.fill")
                    .font(.title2)
                    .foregroundStyle(presentation.isDailyHardLimit ? .orange : PisaTheme.brand)
                Text(presentation.title)
                    .font(.headline.bold())
                    .foregroundStyle(PisaTheme.text)
                Spacer()
            }

            ScrollView {
                Text(presentation.message)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .lineSpacing(4)
            }
            .frame(maxHeight: 240)

            VStack(spacing: 10) {
                if presentation.showsLogin {
                    PisaActionButton(title: "去登录") {
                        onDismiss()
                        onLogin()
                    }
                }
                HStack(spacing: 10) {
                    if presentation.showsRedeem {
                        PisaActionButton(title: "使用兑换码", style: .secondary) {
                            onDismiss()
                            onRedeem()
                        }
                    }
                    PisaActionButton(
                        title: presentation.confirmTitle,
                        style: presentation.showsLogin ? .secondary : .primary
                    ) {
                        onDismiss()
                    }
                }
            }
        }
        .padding(20)
        .background(PisaTheme.canvas)
    }
}

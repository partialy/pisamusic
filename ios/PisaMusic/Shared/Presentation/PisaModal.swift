import SwiftUI
import UIKit

/// iPad 使用原生居中卡片，手机使用原生底部 sheet，可按内容选择卡片尺寸。
struct PisaModal<Content: View>: View {
    enum Size { case compact, form }

    var size: Size = .form
    var phoneDetents: Set<PresentationDetent> = [.medium, .large]
    var tabletIdealHeight: CGFloat? = nil
    var usesMaterial = false
    @ViewBuilder var content: () -> Content

    @Environment(\.isPhoneLayoutPreview) private var phonePreview

    private var usesBottomSheet: Bool {
        UIDevice.current.userInterfaceIdiom == .phone || phonePreview
    }

    var body: some View {
        if usesMaterial {
            presentedContent.presentationBackground(.thinMaterial)
        } else {
            presentedContent
        }
    }

    private var presentedContent: some View {
        Group {
            if usesBottomSheet {
                content()
                    .presentationDetents(phoneDetents)
                    .presentationDragIndicator(.visible)
            } else {
                switch size {
                case .compact:
                    content()
                        .frame(idealWidth: 480, maxWidth: 500, idealHeight: tabletIdealHeight, maxHeight: tabletIdealHeight)
                        .presentationSizing(.fitted)
                        .presentationDragIndicator(.hidden)
                case .form:
                    content()
                        .presentationSizing(.form)
                        .presentationDragIndicator(.hidden)
                }
            }
        }
        .presentationCornerRadius(30)
    }
}

/// 页面和弹层共享的原生玻璃关闭/返回栏。
struct PisaModalHeader<Trailing: View>: View {
    let title: String
    var showsClose = true
    var titleIdentifier = "modal.title"
    var backIdentifier = "modal.back"
    let onBack: () -> Void
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        HStack(spacing: 12) {
            Button(action: onBack) {
                Group {
                    if showsClose {
                        Image(systemName: "xmark").font(.system(size: 18, weight: .semibold))
                    } else {
                        PisaIcon("chevron.left", size: 22)
                    }
                }
                .foregroundStyle(PisaTheme.text)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
                .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(showsClose ? "关闭" : "返回")
            .accessibilityIdentifier(backIdentifier)

            Text(title)
                .font(.headline)
                .foregroundStyle(PisaTheme.text)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier(titleIdentifier)
            trailing()
        }
        .padding(.horizontal, 18)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }
}

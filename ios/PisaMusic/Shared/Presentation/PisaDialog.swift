import SwiftUI

/// 使用平台原生确认对话框及按钮角色，统一调用方式。
struct PisaDialog: Identifiable {
    let id = UUID()
    let title: String
    var message: String?
    var confirmTitle = "确定"
    var cancelTitle: String? = "取消"
    var destructive = false
    var onCancel: (() -> Void)? = nil
    var onDismiss: (() -> Void)? = nil
    let onConfirm: () -> Void
}

extension View {
    func pisaDialog(_ dialog: Binding<PisaDialog?>) -> some View {
        let isPresented = Binding(
            get: { dialog.wrappedValue != nil },
            set: { presented in
                guard !presented, let current = dialog.wrappedValue else { return }
                dialog.wrappedValue = nil
                current.onDismiss?()
            }
        )
        return alert(dialog.wrappedValue?.title ?? "", isPresented: isPresented, presenting: dialog.wrappedValue) { current in
            if let cancelTitle = current.cancelTitle {
                Button(cancelTitle, role: .cancel) { current.onCancel?() }
            }
            Button(current.confirmTitle, role: current.destructive ? .destructive : nil, action: current.onConfirm)
        } message: { current in
            if let message = current.message {
                Text(message)
            }
        }
    }

    func pisaTextPrompt(
        _ title: String,
        isPresented: Binding<Bool>,
        text: Binding<String>,
        placeholder: String,
        keyboardType: UIKeyboardType = .default,
        confirmTitle: String = "确定",
        onConfirm: @escaping (String) -> Void
    ) -> some View {
        alert(title, isPresented: isPresented) {
            TextField(placeholder, text: text).keyboardType(keyboardType)
            Button("取消", role: .cancel) {}
            Button(confirmTitle) { onConfirm(text.wrappedValue) }
        }
    }
}

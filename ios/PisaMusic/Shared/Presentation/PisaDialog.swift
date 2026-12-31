import SwiftUI

/// 使用平台原生确认对话框及按钮角色，统一调用方式。
struct PisaDialog: Identifiable {
    let id = UUID()
    let title: String
    var message: String?
    var confirmTitle = "确定"
    var cancelTitle: String? = "取消"
    var destructive = false
    let onConfirm: () -> Void

    fileprivate var alert: Alert {
        let confirm: Alert.Button = destructive
            ? .destructive(Text(confirmTitle), action: onConfirm)
            : .default(Text(confirmTitle), action: onConfirm)
        if let cancelTitle {
            return Alert(
                title: Text(title),
                message: message.map { Text($0) },
                primaryButton: confirm,
                secondaryButton: .cancel(Text(cancelTitle))
            )
        }
        return Alert(title: Text(title), message: message.map { Text($0) }, dismissButton: confirm)
    }
}

extension View {
    func pisaDialog(_ dialog: Binding<PisaDialog?>) -> some View {
        alert(item: dialog) { $0.alert }
    }
}

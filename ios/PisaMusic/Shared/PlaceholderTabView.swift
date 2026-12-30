import SwiftUI

struct PlaceholderTabView: View {
    let tab: AppTab
    let message: String
    @Environment(AppRouter.self) private var router

    var body: some View {
        ContentUnavailableView {
            Label { Text(tab.title) } icon: { PisaIcon(tab.symbol, size: 42) }
        } description: {
            Text(message)
        }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { AmbientBackdrop() }
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                RootTitleToolbarItem(tab: tab) {
                    router.select(tab)
                }
                RootToolbar()
            }
    }
}

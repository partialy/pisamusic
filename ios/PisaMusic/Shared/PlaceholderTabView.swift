import SwiftUI

struct PlaceholderTabView: View {
    let title: String
    let symbol: String
    let message: String

    var body: some View {
        ContentUnavailableView(title, systemImage: symbol, description: Text(message))
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { AmbientBackdrop() }
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Text(title)
                        .font(.headline.bold())
                        .foregroundStyle(PisaTheme.text)
                }
                .sharedBackgroundVisibility(.hidden)
                RootToolbar()
            }
    }
}

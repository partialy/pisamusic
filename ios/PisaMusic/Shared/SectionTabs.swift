import SwiftUI

struct SectionTabs<Selection>: View where Selection: Hashable & Identifiable & RawRepresentable, Selection.RawValue == String {
    let items: [Selection]
    @Binding var selection: Selection

    var body: some View {
        Picker("栏目", selection: $selection) {
            ForEach(items) { item in
                Text(item.rawValue).tag(item)
            }
        }
        .pickerStyle(.segmented)
    }
}

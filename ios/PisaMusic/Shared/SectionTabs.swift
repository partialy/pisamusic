import SwiftUI

struct SectionTabs<Selection>: View where Selection: Hashable & Identifiable & RawRepresentable, Selection.RawValue == String {
    let items: [Selection]
    @Binding var selection: Selection
    @Environment(\.horizontalSizeClass) private var sizeClass

    var body: some View {
        if sizeClass == .regular {
            Picker("栏目", selection: $selection) {
                ForEach(items) { item in
                    Text(item.rawValue).tag(item)
                }
            }
            .pickerStyle(.segmented)
        } else {
            HStack(spacing: 16) {
                ForEach(items) { item in
                    Button {
                        selection = item
                    } label: {
                        VStack(spacing: 5) {
                            Text(item.rawValue)
                                .font(.headline.weight(selection == item ? .bold : .medium))
                                .foregroundStyle(selection == item ? PisaTheme.text : PisaTheme.tertiary)
                                .fixedSize()
                            Capsule()
                                .fill(selection == item ? PisaTheme.brand : .clear)
                                .frame(width: 19, height: 3)
                        }
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selection == item ? .isSelected : [])
                }
            }
            .fixedSize(horizontal: true, vertical: false)
        }
    }
}

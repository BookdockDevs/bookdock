import SwiftUI

struct MorandiPalette: Identifiable {
    let id: String
    let lightBackground: Color
    let lightForeground: Color
    let darkBackground: Color
    let darkForeground: Color

    func background(for scheme: ColorScheme) -> Color {
        scheme == .dark ? darkBackground : lightBackground
    }

    func foreground(for scheme: ColorScheme) -> Color {
        scheme == .dark ? darkForeground : lightForeground
    }

    static let all: [MorandiPalette] = [
        MorandiPalette(id: "stone",
                       lightBackground: Color(red: 0.90, green: 0.89, blue: 0.87),
                       lightForeground: Color(red: 0.27, green: 0.25, blue: 0.23),
                       darkBackground: Color(red: 0.18, green: 0.17, blue: 0.16),
                       darkForeground: Color(red: 0.90, green: 0.89, blue: 0.87)),
        MorandiPalette(id: "sage",
                       lightBackground: Color(red: 0.85, green: 0.93, blue: 0.89),
                       lightForeground: Color(red: 0.12, green: 0.36, blue: 0.27),
                       darkBackground: Color(red: 0.11, green: 0.24, blue: 0.19),
                       darkForeground: Color(red: 0.82, green: 0.94, blue: 0.88)),
        MorandiPalette(id: "slate",
                       lightBackground: Color(red: 0.88, green: 0.90, blue: 0.93),
                       lightForeground: Color(red: 0.22, green: 0.27, blue: 0.34),
                       darkBackground: Color(red: 0.15, green: 0.18, blue: 0.23),
                       darkForeground: Color(red: 0.88, green: 0.91, blue: 0.95)),
        MorandiPalette(id: "amber",
                       lightBackground: Color(red: 0.96, green: 0.91, blue: 0.80),
                       lightForeground: Color(red: 0.48, green: 0.29, blue: 0.08),
                       darkBackground: Color(red: 0.27, green: 0.19, blue: 0.09),
                       darkForeground: Color(red: 0.96, green: 0.88, blue: 0.72)),
        MorandiPalette(id: "rose",
                       lightBackground: Color(red: 0.96, green: 0.88, blue: 0.90),
                       lightForeground: Color(red: 0.50, green: 0.16, blue: 0.24),
                       darkBackground: Color(red: 0.29, green: 0.13, blue: 0.17),
                       darkForeground: Color(red: 0.96, green: 0.84, blue: 0.87)),
        MorandiPalette(id: "teal",
                       lightBackground: Color(red: 0.84, green: 0.93, blue: 0.92),
                       lightForeground: Color(red: 0.11, green: 0.37, blue: 0.36),
                       darkBackground: Color(red: 0.10, green: 0.24, blue: 0.24),
                       darkForeground: Color(red: 0.81, green: 0.94, blue: 0.93)),
        MorandiPalette(id: "sky",
                       lightBackground: Color(red: 0.86, green: 0.92, blue: 0.96),
                       lightForeground: Color(red: 0.12, green: 0.33, blue: 0.48),
                       darkBackground: Color(red: 0.11, green: 0.21, blue: 0.30),
                       darkForeground: Color(red: 0.84, green: 0.92, blue: 0.97)),
        MorandiPalette(id: "violet",
                       lightBackground: Color(red: 0.91, green: 0.89, blue: 0.96),
                       lightForeground: Color(red: 0.33, green: 0.21, blue: 0.52),
                       darkBackground: Color(red: 0.21, green: 0.15, blue: 0.31),
                       darkForeground: Color(red: 0.89, green: 0.86, blue: 0.97)),
        MorandiPalette(id: "orange",
                       lightBackground: Color(red: 0.97, green: 0.89, blue: 0.83),
                       lightForeground: Color(red: 0.52, green: 0.24, blue: 0.10),
                       darkBackground: Color(red: 0.29, green: 0.17, blue: 0.11),
                       darkForeground: Color(red: 0.97, green: 0.86, blue: 0.78)),
        MorandiPalette(id: "zinc",
                       lightBackground: Color(red: 0.89, green: 0.89, blue: 0.91),
                       lightForeground: Color(red: 0.25, green: 0.25, blue: 0.28),
                       darkBackground: Color(red: 0.17, green: 0.17, blue: 0.19),
                       darkForeground: Color(red: 0.89, green: 0.89, blue: 0.91)),
    ]

    static func palette(for key: String, customID: String? = nil) -> MorandiPalette {
        if let customID, let matched = all.first(where: { $0.id == customID }) {
            return matched
        }
        var h: UInt32 = 0
        for code in key.utf16 {
            h = h &* 31 &+ UInt32(code)
        }
        return all[Int(h) % all.count]
    }
}

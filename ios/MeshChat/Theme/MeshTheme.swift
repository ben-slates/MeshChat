import SwiftUI

enum MeshTheme {
    static let background     = Color(red: 0.043, green: 0.078, blue: 0.102) // #0B141A
    static let topBar         = Color(red: 0.075, green: 0.118, blue: 0.149) // #131E26
    static let cardSurface    = Color(red: 0.094, green: 0.145, blue: 0.180) // #18252E
    static let outgoingBubble = Color(red: 0.000, green: 0.361, blue: 0.294) // #005C4B
    static let incomingBubble = Color(red: 0.118, green: 0.169, blue: 0.204) // #1E2B34
    static let primaryAccent  = Color(red: 0.000, green: 0.659, blue: 0.518) // #00A884
    static let readTickBlue   = Color(red: 0.325, green: 0.741, blue: 0.922) // #53BDEB
    static let primaryText    = Color(red: 0.929, green: 0.949, blue: 0.957)
    static let secondaryText  = Color(red: 0.541, green: 0.608, blue: 0.659)
}

struct ContactAvatar: View {
    let name: String
    var isGroup: Bool = false
    var size: CGFloat = 46

    var body: some View {
        ZStack {
            Circle().fill(MeshTheme.primaryAccent)
            if isGroup {
                Image(systemName: "person.3.fill").foregroundColor(.white)
            } else {
                Text(String(name.prefix(1)).uppercased())
                    .font(.system(size: size * 0.42, weight: .bold))
                    .foregroundColor(.white)
            }
        }
        .frame(width: size, height: size)
    }
}

struct OnlineIndicator: View {
    let isOnline: Bool
    var isMultiHop: Bool = false

    var body: some View {
        Circle()
            .fill(isOnline ? (isMultiHop ? MeshTheme.readTickBlue : MeshTheme.primaryAccent) : .gray)
            .frame(width: 12, height: 12)
            .overlay(Circle().stroke(MeshTheme.background, lineWidth: 1.5))
    }
}

struct SettingsTile: View {
    let icon: String
    let title: String
    let subtitle: String

    var body: some View {
        HStack(spacing: 14) {
            Image(systemName: icon).foregroundColor(MeshTheme.primaryAccent).frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundColor(MeshTheme.primaryText).font(.body.weight(.medium))
                Text(subtitle).foregroundColor(MeshTheme.secondaryText).font(.caption)
            }
        }
    }
}

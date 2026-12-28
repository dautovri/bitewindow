// Shared design rules for every app. Edit the original in app-events/clients/design, never a copy.
//
// Don't make me think, and let things show how they work:
// 1. One primary action per screen, filled. Everything else is plain or bordered.
// 2. Only what can be tapped wears the accent color, and it is at least 44 pt (60 pt on TV).
// 3. Every tap answers at once: pressed state, progress or a result. A disabled button says why nearby.
// 4. Put a control next to what it changes. Same word, icon and place for the same action everywhere.
// 5. Space groups things before lines do: inside a group `tight`, between groups `l`.
// 6. An icon alone only for actions everyone knows (close, share, add, search); otherwise add its name.
// 7. Text uses system text styles (.body, .headline …), so Dynamic Type works. No .system(size:).
import SwiftUI

enum DS {
    /// The only paddings and gaps. 2 is for a label under its value.
    enum Space {
        static let hair: CGFloat = 2, tight: CGFloat = 4, s: CGFloat = 8, m: CGFloat = 12
        static let l: CGFloat = 16, xl: CGFloat = 24, xxl: CGFloat = 32, hero: CGFloat = 48
    }
    /// Three corners and the capsule. A corner inside a card is smaller than the card's own.
    enum Radius {
        static let small: CGFloat = 8    // chips, thumbnails, badges
        static let medium: CGFloat = 12  // wells, fields, rows, buttons that are not capsules
        static let large: CGFloat = 20   // cards, sheets, banners
    }
    /// Three line widths: around things, around the chosen one, around the focused one.
    enum Line {
        static let hairline: CGFloat = 1, selected: CGFloat = 2, focus: CGFloat = 3
    }
    #if os(tvOS)
    static let minTarget: CGFloat = 60
    #else
    static let minTarget: CGFloat = 44
    #endif
    static let readableWidth: CGFloat = 640
}

extension View {
    /// A card: padded, rounded, with the app's own fill and hairline.
    func dsCard(fill: some ShapeStyle, stroke: some ShapeStyle = .separator, padding: CGFloat = DS.Space.l) -> some View {
        let shape = RoundedRectangle(cornerRadius: DS.Radius.large, style: .continuous)
        return self.padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(fill, in: shape)
            .overlay(shape.strokeBorder(stroke, lineWidth: DS.Line.hairline))
    }

    /// A recessed strip inside a card.
    func dsWell(fill: some ShapeStyle) -> some View {
        self.padding(.horizontal, DS.Space.m)
            .padding(.vertical, DS.Space.s)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(fill, in: .rect(cornerRadius: DS.Radius.medium, style: .continuous))
    }

    /// Makes a small control as easy to hit as a large one, without making it look larger.
    func dsTarget() -> some View {
        frame(minWidth: DS.minTarget, minHeight: DS.minTarget).contentShape(.rect)
    }
}

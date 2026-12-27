import Foundation

extension String {
    /// A translated text that has a number written into it, in the digits the phone writes numbers
    /// in: Arabic ones in Saudi Arabia, or as set under Language & Region.
    var localDigits: String { digits(of: .current) }

    func digits(of locale: Locale) -> String {
        guard let zero = 0.formatted(.number.locale(locale)).unicodeScalars.first, zero != "0" else { return self }
        return String(String.UnicodeScalarView(unicodeScalars.map {
            ("0"..."9").contains($0) ? UnicodeScalar(zero.value + $0.value - 48)! : $0
        }))
    }
}

extension Int {
    /// A whole number in the phone's own digits, without grouping. `"\(number)"` always writes 0-9.
    var localDigits: String { formatted(.number.grouping(.never)) }
}

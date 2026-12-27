import Foundation
import Testing
@testable import BiteWindow

struct LocalDigitsTests {
    @Test func followsThePhonesDigits() {
        #expect("50+ 0–100".digits(of: Locale(identifier: "ar_SA")) == "٥٠+ ٠–١٠٠")
        #expect("10".digits(of: Locale(identifier: "ar_AE")) == "10")
        #expect("10".digits(of: Locale(identifier: "bn_BD@numbers=beng")) == "১০")
        #expect("10".digits(of: Locale(identifier: "ar_SA@numbers=latn")) == "10")
        #expect("10".digits(of: Locale(identifier: "de_DE")) == "10")
    }
}

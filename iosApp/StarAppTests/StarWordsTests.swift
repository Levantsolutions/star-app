@testable import StarApp
import XCTest

/// D-346 (the liaison's StarWords terms): every key the screens show resolves in each of the catalogue's four
/// languages in the built app (so the String Catalog compiles into a table per language), the app's own language
/// resolves too, and a miss is never the key's name.
final class StarWordsTests: XCTestCase {
    func testEveryKeyResolvesInEveryLanguage() {
        for language in StarLanguage.allCases {
            for key in StarWordKey.allCases {
                let words = StarWords.inLanguage(key, language)
                XCTAssertNotNil(words, "\(key.rawValue) has no \(language.rawValue) words in the built app")
                XCTAssertNotEqual(key.rawValue, words, "\(key.rawValue) in \(language.rawValue)")
                XCTAssertFalse(words?.isEmpty ?? true, "\(key.rawValue) in \(language.rawValue)")
            }
        }
        for key in StarWordKey.allCases {
            XCTAssertNotNil(StarWords.own(key), "\(key.rawValue) in the app's own language")
        }
    }

    func testTheLanguagesAreTheCataloguesOwn() {
        XCTAssertEqual("اختيار مدرسة تجريبية", StarWords.inLanguage(.demoChooseSchool, .arabic))
        XCTAssertEqual("Choose a demo school", StarWords.inLanguage(.demoChooseSchool, .english))
        XCTAssertEqual(.arabic, StarLanguage.school("ar"))
        XCTAssertNil(StarLanguage.school("es"))
        XCTAssertNil(StarLanguage.school("ar-QA"))
        XCTAssertNil(StarLanguage.school(""))
    }

    /// Z3b: the cover's spoken wordmark is the catalogue's brand_wordmark in the app's own language, the one this test
    /// plan's run sets (STAR_EXPECTED_LANGUAGE): ستاريوكيشن in Arabic, never the Latin letters read out.
    func testTheCoverSpeaksTheWordmarkInTheAppsLanguage() {
        let arabic = (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar"
        XCTAssertEqual("ستاريوكيشن", StarWords.inLanguage(.brandWordmark, .arabic))
        XCTAssertEqual("STARUCATION", StarWords.inLanguage(.brandWordmark, .english))
        XCTAssertEqual(arabic ? "ستاريوكيشن" : "STARUCATION", StarWords.phrase(.brandWordmark, shown: nil))
    }

    /// A planted miss: a look-up that answers with the key's own name, as a missing key does, is a miss; the shown
    /// language falls back to the app's, and with both missing nothing shows, never the key.
    func testAMissFallsBackAndNeverShowsTheKey() {
        XCTAssertNil(StarWords.answer("planted_missing_key", "planted_missing_key"))
        XCTAssertNil(StarWords.answer(nil, "planted_missing_key"))
        XCTAssertEqual("words", StarWords.answer("words", "planted_missing_key"))
        XCTAssertEqual("app words", StarWords.settle(StarWords.answer("planted_missing_key", "planted_missing_key"), "app words"))
        XCTAssertEqual("", StarWords.settle(nil, StarWords.answer("planted_missing_key", "planted_missing_key")))
        XCTAssertEqual("shown", StarWords.settle("shown", "app words"))
    }
}

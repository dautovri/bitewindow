// Draws the slide captions with Core Text, so Arabic, Hebrew, Urdu, Indic, Thai and CJK are
// shaped and their fonts found by the system (Pillow here has no text shaping).
// Usage: swiftc -O textlayer.swift -o textlayer; textlayer jobs.json
// Job: {"out","width","height","scale","eyebrow","headline","lang"}; the PNG is transparent.
import AppKit
import CoreText

struct Job: Decodable { let out: String, width: Int, height: Int, scale: Double, eyebrow: String, headline: String, lang: String }

// Google Play slides: San Francisco is licensed for Apple platforms only, so FONTS names a folder
// with Android's own open fonts (adb pull /system/fonts: Roboto and Noto).
let folder = ProcessInfo.processInfo.environment["FONTS"]
func openFont(_ size: CGFloat, _ weight: CGFloat, _ lang: String) -> NSFont {
    func descriptor(_ file: String, _ index: Int = 0) -> CTFontDescriptor {
        let all = CTFontManagerCreateFontDescriptorsFromURL(URL(fileURLWithPath: folder! + "/" + file) as CFURL) as! [CTFontDescriptor]
        return CTFontDescriptorCreateCopyWithVariation(all[index], 0x77676874 as CFNumber, weight)
    }
    let cjk = CTFontManagerCreateFontDescriptorsFromURL(URL(fileURLWithPath: folder! + "/NotoSansCJK-Regular.ttc") as CFURL) as! [CTFontDescriptor]
    let wanted = "NotoSansCJK" + (["ko": "kr", "zh-Hans": "sc", "zh-Hant": "tc"][lang] ?? "jp") + "-Regular"
    let han = cjk.firstIndex { (CTFontDescriptorCopyAttribute($0, kCTFontNameAttribute) as! String).lowercased() == wanted.lowercased() }!
    let rest = try! FileManager.default.contentsOfDirectory(atPath: folder!).filter { $0.hasPrefix("Noto") && !$0.contains("CJK") }.sorted()
    let cascade = [descriptor("NotoSansCJK-Regular.ttc", han)] + rest.map { descriptor($0) }
    let base = CTFontDescriptorCreateCopyWithAttributes(descriptor("Roboto-Regular.ttf"), [kCTFontCascadeListAttribute: cascade] as CFDictionary)
    return CTFontCreateWithFontDescriptor(base, size, nil) as NSFont
}

func line(_ text: String, size: CGFloat, weight: NSFont.Weight, alpha: CGFloat, lang: String) -> CTLine {
    CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: [
        .font: folder == nil ? NSFont.systemFont(ofSize: size, weight: weight) : openFont(size, weight == .heavy ? 800 : 600, lang),
        .foregroundColor: NSColor(white: 1, alpha: alpha),
        NSAttributedString.Key(kCTLanguageAttributeName as String): lang,
    ]))
}
func width(_ l: CTLine) -> CGFloat { CGFloat(CTLineGetTypographicBounds(l, nil, nil, nil)) }

for job in try JSONDecoder().decode([Job].self, from: Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1]))) {
    let s = CGFloat(job.scale), room = CGFloat(job.width) - 2 * 84 * s
    let rows = job.headline.components(separatedBy: "\n")
    let base = job.lang.components(separatedBy: "-")[0]
    // Noto Naskh is drawn small for its size; the southern Indic scripts and Gujarati hang far below the line.
    let naskh = folder != nil && ["ar", "ur"].contains(base)
    var size = (naskh ? 138 : folder != nil && ["kn", "te", "ta", "ml", "gu"].contains(base) ? 118 : 136) * s
    while size > 60 * s, rows.contains(where: { width(line($0, size: size, weight: .heavy, alpha: 1, lang: job.lang)) > room }) { size -= 2 * s }
    var small = 52 * s
    while small > 30 * s, width(line(job.eyebrow, size: small, weight: .semibold, alpha: 1, lang: job.lang)) > room { small -= s }
    let context = CGContext(data: nil, width: job.width, height: job.height, bitsPerComponent: 8, bytesPerRow: 0,
                            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    // Tall scripts (Thai, Urdu, Indic) get the room their marks need.
    let tall = ["ar", "ur", "th", "hi", "mr", "bn", "gu", "pa", "or", "ta", "te", "kn", "ml"].contains(base)
    let lead = size * (base == "ur" && !naskh ? 1.5 : naskh ? 1.15 : tall ? 1.24 : 1.08)
    let block = small + 34 * s + lead * CGFloat(rows.count)
    var y = CGFloat(job.height) - max(40 * s, (CGFloat(job.height) - block) / 2)
    func draw(_ l: CTLine, baseline: CGFloat) {
        context.textPosition = CGPoint(x: (CGFloat(job.width) - width(l)) / 2, y: baseline)
        CTLineDraw(l, context)
    }
    draw(line(job.eyebrow, size: small, weight: .semibold, alpha: 0.86, lang: job.lang), baseline: y - small)
    y -= small + 34 * s
    for row in rows { draw(line(row, size: size, weight: .heavy, alpha: 1, lang: job.lang), baseline: y - size * (naskh ? 0.84 : tall ? 1.02 : 0.93)); y -= lead }
    let rep = NSBitmapImageRep(cgImage: context.makeImage()!)
    try rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: job.out))
    print(job.out.split(separator: "/").suffix(2).joined(separator: "/"), Int(size / s))
}

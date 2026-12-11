// Builds every logo file from LogoGeometry.swift: the launcher icon layers,
// the TV banner at each density, the SVG masters and the PNG exports.
//
//   swiftc -O -parse-as-library branding/LogoGeometry.swift branding/logo.swift -o /tmp/tvr-logo
//   LEXEND_TTF=/path/to/Lexend[wght].ttf /tmp/tvr-logo .   # run from the repository root
//   (add a second argument, a folder, to also write mask previews to check by eye)
//   The TV banners also need cwebp: brew install webp
//
// The wordmark is Lexend SemiBold (SIL Open Font License 1.1), turned into
// outlines so the SVGs need no font. Set LEXEND_TTF to the variable font file,
// Lexend[wght].ttf from github.com/google/fonts (ofl/lexend).
import Foundation
import CoreGraphics
import CoreText
import ImageIO
import UniformTypeIdentifiers

// MARK: raster helpers
func context(_ w: Int, _ h: Int) -> CGContext {
    let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                      space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    c.translateBy(x: 0, y: CGFloat(h)); c.scaleBy(x: 1, y: -1)   // y down, like the canvas
    c.setShouldAntialias(true); c.interpolationQuality = .high
    return c
}
func savePNG(_ c: CGContext, _ path: String) {
    let d = CGImageDestinationCreateWithURL(URL(fileURLWithPath: path) as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(d, c.makeImage()!, nil); CGImageDestinationFinalize(d)
}
// ImageIO can't write WebP, so the PNG goes through cwebp (Homebrew: webp).
// Lossless keeps every pixel; the banners are about a third of the PNG size.
func saveWebP(_ c: CGContext, _ path: String) {
    let png = NSTemporaryDirectory() + UUID().uuidString + ".png"
    savePNG(c, png)
    defer { try? FileManager.default.removeItem(atPath: png) }
    let p = Process()
    p.executableURL = URL(fileURLWithPath: "/usr/bin/env")
    p.arguments = ["cwebp", "-quiet", "-lossless", "-z", "9", "-exact", "-metadata", "none", png, "-o", path]
    try! p.run(); p.waitUntilExit()
    precondition(p.terminationStatus == 0, "cwebp failed for \(path); install it with `brew install webp`")
}
func write(_ s: String, _ path: String) {
    try! FileManager.default.createDirectory(atPath: (path as NSString).deletingLastPathComponent, withIntermediateDirectories: true)
    try! s.write(toFile: path, atomically: true, encoding: .utf8)
}

// MARK: wordmark
func lexend(_ size: CGFloat, weight: CGFloat) -> CTFont {
    guard let file = ProcessInfo.processInfo.environment["LEXEND_TTF"] else {
        fatalError("Set LEXEND_TTF to Lexend[wght].ttf (github.com/google/fonts, ofl/lexend)")
    }
    let descs = CTFontManagerCreateFontDescriptorsFromURL(URL(fileURLWithPath: file) as CFURL) as! [CTFontDescriptor]
    let d = CTFontDescriptorCreateCopyWithAttributes(descs[0], [kCTFontVariationAttribute: [0x77676874: weight]] as CFDictionary)
    return CTFontCreateWithFontDescriptor(d, size, nil)
}
/// "TV Router" as outlines, baseline at y = 0, starting at x = 0 (y down).
func wordmark(size: CGFloat) -> CGPath {
    let font = lexend(size, weight: 600)
    let attr = NSAttributedString(string: "TV Router", attributes: [
        kCTFontAttributeName as NSAttributedString.Key: font,
        kCTKernAttributeName as NSAttributedString.Key: -0.012 * size])
    let line = CTLineCreateWithAttributedString(attr)
    let out = CGMutablePath()
    for run in CTLineGetGlyphRuns(line) as! [CTRun] {
        let n = CTRunGetGlyphCount(run)
        var glyphs = [CGGlyph](repeating: 0, count: n), pos = [CGPoint](repeating: .zero, count: n)
        CTRunGetGlyphs(run, CFRange(location: 0, length: n), &glyphs)
        CTRunGetPositions(run, CFRange(location: 0, length: n), &pos)
        let runFont = (CTRunGetAttributes(run) as NSDictionary)[kCTFontAttributeName] as! CTFont
        for i in 0..<n {
            var t = CGAffineTransform(translationX: pos[i].x, y: pos[i].y).scaledBy(x: 1, y: -1)
            if let g = CTFontCreatePathForGlyph(runFont, glyphs[i], &t) { out.addPath(g) }
        }
    }
    return out
}

// MARK: lockup (mark + wordmark), used by the TV banner
struct Lockup { let markT: CGAffineTransform; let text: CGPath }
/// Lays the lockup out centred in a 320 x 180 box (the TV banner at xhdpi).
func bannerLockup() -> Lockup {
    let ink = Logo.inkBounds
    let s = 66 / ink.height                       // mark is 66 of the 180 units tall
    let text = wordmark(size: 34)
    let tb = text.boundingBoxOfPath
    let gap: CGFloat = 12
    let total = ink.width * s + gap + tb.width
    let x0 = (320 - total) / 2
    if ProcessInfo.processInfo.environment["LOGO_DEBUG"] != nil { print("banner lockup width", total, "side margin", x0) }
    let markT = CGAffineTransform(translationX: x0 - ink.minX * s, y: 90 - ink.midY * s).scaledBy(x: s, y: s)
    let tx = x0 + ink.width * s + gap - tb.minX
    let ty = 90 - tb.midY                          // centre the cap height on the mark
    var t = CGAffineTransform(translationX: tx, y: ty)
    return Lockup(markT: markT, text: text.copy(using: &t)!)
}

func drawBanner(_ k: CGFloat) -> CGContext {
    let c = context(Int(320 * k), Int(180 * k))
    c.scaleBy(x: k, y: k)
    c.setFillColor(Logo.color(Logo.bgHex)); c.fill(CGRect(x: 0, y: 0, width: 320, height: 180))
    let l = bannerLockup()
    Logo.draw(c, l.markT)
    c.addPath(l.text); c.setFillColor(Logo.color(Logo.textHex)); c.fillPath()
    return c
}
/// The full icon as a launcher shows it: background + foreground, optionally masked.
func drawIcon(_ px: Int, mask: CGPath? = nil, viewport: CGRect = CGRect(x: 0, y: 0, width: 108, height: 108)) -> CGContext {
    let c = context(px, px)
    let s = CGFloat(px) / viewport.width
    c.scaleBy(x: s, y: s); c.translateBy(x: -viewport.minX, y: -viewport.minY)
    if let m = mask { c.addPath(m); c.clip() }
    c.setFillColor(Logo.color(Logo.bgHex)); c.fill(CGRect(x: 0, y: 0, width: 108, height: 108))
    Logo.draw(c, .identity)
    return c
}

// MARK: vector files
func vectorDrawable(_ paths: [(String, CGPath, String)], comment: String) -> String {
    var s = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- \(comment)\n     Generated by branding/logo.swift from branding/LogoGeometry.swift: edit those, not this. -->\n"
    s += "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"\n    android:width=\"108dp\" android:height=\"108dp\"\n    android:viewportWidth=\"108\" android:viewportHeight=\"108\">\n"
    for (name, p, hex) in paths {
        s += "    <!-- \(name) -->\n    <path android:fillColor=\"\(hex)\"\n        android:pathData=\"\(Logo.pathData(p))\" />\n"
    }
    return s + "</vector>\n"
}
func svg(width: CGFloat, height: CGFloat, viewBox: String, title: String, background: String?, body: [(CGPath, String)]) -> String {
    var s = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"\(viewBox)\" width=\"\(Logo.num(width))\" height=\"\(Logo.num(height))\" role=\"img\" aria-label=\"\(title)\">\n  <title>\(title)</title>\n"
    if let bg = background { s += "  <rect width=\"100%\" height=\"100%\" fill=\"\(bg)\"/>\n" }
    for (p, hex) in body { s += "  <path fill=\"\(hex)\" d=\"\(Logo.pathData(p))\"/>\n" }
    return s + "</svg>\n"
}

// MARK: checks
/// Farthest point of any layer from the canvas centre, from the flattened outlines.
func maxRadius() -> CGFloat {
    var r: CGFloat = 0
    for l in Logo.layers {
        // stroking with width ~0 flattens curves into many points along the true outline
        let flat = l.path.copy(dashingWithPhase: 0, lengths: [0.05, 0.05])
        flat.applyWithBlock { e in
            let n: Int
            switch e.pointee.type { case .addCurveToPoint: n = 3; case .addQuadCurveToPoint: n = 2; case .closeSubpath: n = 0; default: n = 1 }
            for i in 0..<n { let p = e.pointee.points[i]; r = max(r, hypot(p.x - 54, p.y - 54)) }
        }
    }
    return r
}
/// True when filling each path with the non-zero rule gives the same pixels as even-odd.
func fillRulesAgree() -> Bool {
    for l in Logo.layers + [Logo.Layer(name: "mono", path: Logo.monochrome, hex: "#000000")] {
        var bufs: [[UInt8]] = []
        for rule in [CGPathFillRule.winding, .evenOdd] {
            let c = context(864, 864); c.scaleBy(x: 8, y: 8)
            c.addPath(l.path); c.setFillColor(CGColor(gray: 0, alpha: 1)); c.fillPath(using: rule)
            let img = c.makeImage()!, data = img.dataProvider!.data! as Data
            bufs.append([UInt8](data))
        }
        if bufs[0] != bufs[1] { print("fill rules differ: \(l.name)"); return false }
    }
    return true
}

@main enum Main {
    static func main() {
        let args = CommandLine.arguments
        let root = args.count > 1 ? args[1] : "."
        let res = "\(root)/android/app/src/main/res", brand = "\(root)/branding"

        let r = maxRadius()
        print(String(format: "ink reaches %.2f units from the centre (safe zone: 33, Google TV visible circle: 36)", r))
        precondition(r <= 33, "logo leaves the 66-unit safe zone")
        precondition(fillRulesAgree(), "paths depend on the fill rule")
        print("ink bounds:", Logo.inkBounds)

        // Launcher icon layers.
        write(vectorDrawable(Logo.layers.map { ($0.name, $0.path, $0.hex) },
              comment: "TV Router launcher foreground: a TV showing a world map with two country pins,\n     and a shield badge with a crossed-out eye. 108dp canvas; every shape is\n     inside the 66dp safe zone. The shield's clear space and the eye are real holes,\n     so the background layer shows through them."),
              "\(res)/drawable/ic_launcher_foreground.xml")
        write(vectorDrawable([("TV, pins and shield", Logo.monochrome, "#FFFFFFFF")],
              comment: "TV Router themed-icon layer (one colour; only its alpha is used).\n     The map and screen are left out so the shape stays clear when tinted."),
              "\(res)/drawable/ic_launcher_monochrome.xml")

        // TV banner, every density (xhdpi is 320 x 180).
        for (dir, k) in [("mdpi", 0.5), ("hdpi", 0.75), ("xhdpi", 1.0), ("xxhdpi", 1.5), ("xxxhdpi", 2.0)] as [(String, CGFloat)] {
            saveWebP(drawBanner(k), "\(res)/mipmap-\(dir)/banner.webp")
        }

        // SVG masters.
        let marks = Logo.layers.map { ($0.path, $0.hex) }
        write(svg(width: 1024, height: 1024, viewBox: "0 0 108 108", title: "TV Router", background: Logo.bgHex, body: marks),
              "\(brand)/tv-router-icon.svg")
        let ink = Logo.inkBounds.insetBy(dx: -1, dy: -1)
        write(svg(width: ink.width * 10, height: ink.height * 10,
                  viewBox: "\(Logo.num(ink.minX)) \(Logo.num(ink.minY)) \(Logo.num(ink.width)) \(Logo.num(ink.height))",
                  title: "TV Router", background: nil, body: marks),
              "\(brand)/tv-router-mark.svg")
        let l = bannerLockup()
        var mt = l.markT
        write(svg(width: 1280, height: 720, viewBox: "0 0 320 180", title: "TV Router", background: Logo.bgHex,
                  body: Logo.layers.map { ($0.path.copy(using: &mt)!, $0.hex) } + [(l.text, Logo.textHex)]),
              "\(brand)/tv-router-banner.svg")

        // PNG exports for the README, stores and social posts.
        savePNG(drawIcon(512), "\(brand)/icon-512.png")
        savePNG(drawIcon(1024), "\(brand)/icon-1024.png")
        savePNG(drawBanner(2), "\(brand)/banner-640x360.png")
        savePNG(drawBanner(4), "\(brand)/banner-1280x720.png")

        // Optional previews: what launchers and Google TV show.
        if args.count > 2 {
            let p = args[2]
            try? FileManager.default.createDirectory(atPath: p, withIntermediateDirectories: true)
            let tvView = CGRect(x: 18, y: 18, width: 72, height: 72)
            savePNG(drawIcon(600, mask: Logo.circle(54, 54, 36), viewport: tvView), "\(p)/tv-circle-600.png")
            savePNG(drawIcon(160, mask: Logo.circle(54, 54, 36), viewport: tvView), "\(p)/tv-circle-160.png")
            savePNG(drawIcon(48, mask: Logo.circle(54, 54, 36), viewport: tvView), "\(p)/circle-48.png")
            savePNG(drawIcon(432, mask: Logo.rrect(18, 18, 72, 72, 16), viewport: tvView), "\(p)/rounded-432.png")
            let safe = drawIcon(864)
            safe.addPath(Logo.circle(54, 54, 33)); safe.setStrokeColor(CGColor(srgbRed: 1, green: 0.3, blue: 0.3, alpha: 1))
            safe.setLineWidth(0.25); safe.strokePath(); savePNG(safe, "\(p)/safe-zone-864.png")
            let mono = context(432, 432); mono.scaleBy(x: 4, y: 4)
            mono.setFillColor(Logo.color("#D8E2F2")); mono.fill(CGRect(x: 0, y: 0, width: 108, height: 108))
            mono.addPath(Logo.monochrome); mono.setFillColor(Logo.color("#24385C")); mono.fillPath()
            savePNG(mono, "\(p)/monochrome-432.png")
        }
        print("done")
    }
}

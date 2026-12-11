// Renders the README hero and GitHub social preview (1280x640 units at scale k).
// Same palette and logo as logo.swift (the logo comes from LogoGeometry.swift).
// A TV lists four apps; each app's route leaves the screen to where it goes:
// a country (amber ring), your normal connection (pale ring, two routes merge),
// and a tracker branch that is stopped (red shield). No third-party names or logos.
//
//   swiftc -O -parse-as-library branding/LogoGeometry.swift branding/hero.swift -o /tmp/tvr-hero
//   LEXEND_TTF=/path/to/Lexend[wght].ttf /tmp/tvr-hero branding
//
// Text is Roboto, set with ROBOTO_TTF (default: Android Studio's copy); the
// "TV Router" wordmark is Lexend SemiBold, set with LEXEND_TTF (as in logo.swift).
import Foundation
import CoreGraphics
import CoreText
import ImageIO
import UniformTypeIdentifiers

func hex(_ s: String, _ a: CGFloat = 1) -> CGColor {
    let v = UInt32(s.dropFirst(), radix: 16)!
    return CGColor(srgbRed: CGFloat((v>>16)&255)/255, green: CGFloat((v>>8)&255)/255, blue: CGFloat(v&255)/255, alpha: a)
}
let BG_TOP = hex("#0A2F36")
let BG_BOTTOM = hex("#135561")
let PANEL = hex("#082429")
let SCREEN_TOP = hex("#0D343B")
let SCREEN_BOTTOM = hex("#134650")
let ROW = hex("#1A4F57")
let ROW_FOCUS = hex("#2A6B72")
let ROUTE = hex("#CDE7E1")
let AMBER = hex(Logo.pinHex)
let BLOCK = hex("#F2B8B5")
let TEXT = hex(Logo.textHex)
let MUTED = hex("#CDE7E1", 0.8)
let space = CGColorSpace(name: CGColorSpace.sRGB)!

func font(_ size: CGFloat, _ weight: CGFloat) -> CTFont {
    let url = URL(fileURLWithPath: ProcessInfo.processInfo.environment["ROBOTO_TTF"] ?? "/Applications/Android Studio.app/Contents/plugins/design-tools/resources/layoutlib/data/fonts/Roboto-Regular.ttf")
    let descs = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as! [CTFontDescriptor]
    let d = CTFontDescriptorCreateCopyWithAttributes(descs[0], [kCTFontVariationAttribute: [0x77676874: weight]] as CFDictionary)
    return CTFontCreateWithFontDescriptor(d, size, nil)
}
func wordmarkFont(_ size: CGFloat) -> CTFont {
    guard let file = ProcessInfo.processInfo.environment["LEXEND_TTF"] else {
        fatalError("Set LEXEND_TTF to Lexend[wght].ttf (github.com/google/fonts, ofl/lexend)")
    }
    let descs = CTFontManagerCreateFontDescriptorsFromURL(URL(fileURLWithPath: file) as CFURL) as! [CTFontDescriptor]
    let d = CTFontDescriptorCreateCopyWithAttributes(descs[0], [kCTFontVariationAttribute: [0x77676874: 600]] as CFDictionary)
    return CTFontCreateWithFontDescriptor(d, size, nil)
}
func line(_ s: String, _ f: CTFont, _ color: CGColor, tracking: CGFloat = 0) -> CTLine {
    CTLineCreateWithAttributedString(NSAttributedString(string: s, attributes: [
        kCTFontAttributeName as NSAttributedString.Key: f,
        kCTForegroundColorAttributeName as NSAttributedString.Key: color,
        kCTKernAttributeName as NSAttributedString.Key: tracking]))
}
func width(_ s: String, _ f: CTFont, tracking: CGFloat = 0) -> CGFloat {
    CGFloat(CTLineGetTypographicBounds(line(s, f, TEXT, tracking: tracking), nil, nil, nil))
}
func text(_ c: CGContext, _ s: String, _ f: CTFont, _ color: CGColor, x: CGFloat, baseline: CGFloat, tracking: CGFloat = 0, centered: Bool = false) {
    let x0 = centered ? x - width(s, f, tracking: tracking)/2 : x
    c.saveGState(); c.translateBy(x: x0, y: baseline); c.scaleBy(x: 1, y: -1)
    c.textPosition = .zero; CTLineDraw(line(s, f, color, tracking: tracking), c); c.restoreGState()
}
func rrect(_ r: CGRect, _ rad: CGFloat) -> CGPath { CGPath(roundedRect: r, cornerWidth: rad, cornerHeight: rad, transform: nil) }
func fill(_ c: CGContext, _ p: CGPath, _ color: CGColor) { c.addPath(p); c.setFillColor(color); c.fillPath() }
func gradientFill(_ c: CGContext, _ p: CGPath, _ a: CGColor, _ b: CGColor, from: CGPoint, to: CGPoint) {
    c.saveGState(); c.addPath(p); c.clip()
    let g = CGGradient(colorsSpace: space, colors: [a, b] as CFArray, locations: [0, 1])!
    c.drawLinearGradient(g, start: from, end: to, options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
    c.restoreGState()
}
func glow(_ c: CGContext, at p: CGPoint, radius: CGFloat, _ color: CGColor) {
    let clear = color.copy(alpha: 0)!
    let g = CGGradient(colorsSpace: space, colors: [color, clear] as CFArray, locations: [0, 1])!
    c.drawRadialGradient(g, startCenter: p, startRadius: 0, endCenter: p, endRadius: radius, options: [])
}

// The logo (LogoGeometry.swift), with its visible ink's top-left corner at (x, y), h units tall.
func mark(_ c: CGContext, x: CGFloat, y: CGFloat, h: CGFloat) {
    let ink = Logo.inkBounds, s = h / ink.height
    Logo.draw(c, CGAffineTransform(translationX: x - ink.minX * s, y: y - ink.minY * s).scaledBy(x: s, y: s))
}

// A route: a smooth S-curve from a to b, drawn with a soft glow under a crisp stroke.
func route(_ c: CGContext, _ pts: [CGPoint], color: CGColor = ROUTE, w: CGFloat = 7) {
    let p = CGMutablePath(); p.move(to: pts[0])
    for i in 1..<pts.count {
        let a = pts[i-1], b = pts[i], mx = (a.x + b.x)/2
        p.addCurve(to: b, control1: CGPoint(x: mx, y: a.y), control2: CGPoint(x: mx, y: b.y))
    }
    c.saveGState()
    c.setLineCap(.round); c.setLineJoin(.round)
    c.setShadow(offset: .zero, blur: 18, color: color.copy(alpha: 0.75))
    c.addPath(p); c.setStrokeColor(color); c.setLineWidth(w); c.strokePath()
    c.restoreGState()
}

// A point on route()'s curve from a to b, at parameter t.
func onCurve(_ a: CGPoint, _ b: CGPoint, t: CGFloat) -> CGPoint {
    let mx = (a.x + b.x)/2, u = 1 - t
    let p1 = CGPoint(x: mx, y: a.y), p2 = CGPoint(x: mx, y: b.y)
    func f(_ a: CGFloat, _ b: CGFloat, _ c: CGFloat, _ d: CGFloat) -> CGFloat { u*u*u*a + 3*u*u*t*b + 3*u*t*t*c + t*t*t*d }
    return CGPoint(x: f(a.x, p1.x, p2.x, b.x), y: f(a.y, p1.y, p2.y, b.y))
}

enum Kind { case country(String), home, blocked }

func badge(_ c: CGContext, _ center: CGPoint, _ kind: Kind, label: String) {
    let r: CGFloat = 32
    let ring: CGColor
    switch kind { case .country: ring = AMBER; case .home: ring = ROUTE; case .blocked: ring = BLOCK }
    c.saveGState(); glow(c, at: center, radius: 70, ring.copy(alpha: 0.28)!); c.restoreGState()
    let disc = CGRect(x: center.x - r, y: center.y - r, width: 2*r, height: 2*r)
    c.setFillColor(PANEL); c.fillEllipse(in: disc)
    c.setStrokeColor(ring); c.setLineWidth(4); c.strokeEllipse(in: disc.insetBy(dx: 2, dy: 2))
    switch kind {
    case .country(let code):
        let f = font(22, 700)
        text(c, code, f, TEXT, x: center.x, baseline: center.y + 8, tracking: 0.5, centered: true)
    case .home:
        // a small house: roof and body with a door
        let h = CGMutablePath()
        h.move(to: CGPoint(x: center.x - 15, y: center.y - 1)); h.addLine(to: CGPoint(x: center.x, y: center.y - 14))
        h.addLine(to: CGPoint(x: center.x + 15, y: center.y - 1))
        c.addPath(h); c.setStrokeColor(TEXT); c.setLineWidth(4); c.setLineCap(.round); c.setLineJoin(.round); c.strokePath()
        fill(c, rrect(CGRect(x: center.x - 10, y: center.y - 4, width: 20, height: 18), 3), TEXT)
        fill(c, rrect(CGRect(x: center.x - 3.5, y: center.y + 4, width: 7, height: 10), 2), PANEL)
    case .blocked:
        // a shield with a cross
        let s = CGMutablePath(), x = center.x, y = center.y
        s.move(to: CGPoint(x: x, y: y - 17))
        s.addLine(to: CGPoint(x: x + 14, y: y - 11))
        s.addCurve(to: CGPoint(x: x, y: y + 18), control1: CGPoint(x: x + 14, y: y + 4), control2: CGPoint(x: x + 8, y: y + 13))
        s.addCurve(to: CGPoint(x: x - 14, y: y - 11), control1: CGPoint(x: x - 8, y: y + 13), control2: CGPoint(x: x - 14, y: y + 4))
        s.closeSubpath()
        fill(c, s, BLOCK)
        c.setStrokeColor(PANEL); c.setLineWidth(3.5); c.setLineCap(.round)
        c.move(to: CGPoint(x: x - 5.5, y: y - 4.5)); c.addLine(to: CGPoint(x: x + 5.5, y: y + 6.5))
        c.move(to: CGPoint(x: x + 5.5, y: y - 4.5)); c.addLine(to: CGPoint(x: x - 5.5, y: y + 6.5)); c.strokePath()
    }
    text(c, label, font(17, 500), hex("#F2FAF7", 0.86), x: center.x, baseline: center.y + r + 27, centered: true)
}

func chipWidth(_ s: String) -> CGFloat { width(s, font(17, 500)) + 46 }
func chip(_ c: CGContext, x: CGFloat, y: CGFloat, _ s: String, dot: CGColor, w fixed: CGFloat? = nil) -> CGFloat {
    let f = font(17, 500), w = fixed ?? chipWidth(s)
    let r = CGRect(x: x, y: y, width: w, height: 36)
    fill(c, rrect(r, 18), hex("#FFFFFF", 0.06))
    c.addPath(rrect(r.insetBy(dx: 0.75, dy: 0.75), 17.25)); c.setStrokeColor(hex("#CDE7E1", 0.28)); c.setLineWidth(1.5); c.strokePath()
    c.setFillColor(dot); c.fillEllipse(in: CGRect(x: x + 15, y: y + 13, width: 10, height: 10))
    text(c, s, f, TEXT, x: x + 33, baseline: y + 24)
    return w
}

// One app's icon: a coloured tile with a simple white glyph.
func appIcon(_ c: CGContext, _ r: CGRect, _ color: CGColor, glyph: Int) {
    fill(c, rrect(r, 9), color)
    let g = hex("#082429", 0.78), cx = r.midX, cy = r.midY
    switch glyph {
    case 0: // play
        let p = CGMutablePath(); p.move(to: CGPoint(x: cx - 5, y: cy - 8)); p.addLine(to: CGPoint(x: cx + 8, y: cy)); p.addLine(to: CGPoint(x: cx - 5, y: cy + 8)); p.closeSubpath()
        fill(c, p, g)
    case 1: // ball
        c.setStrokeColor(g); c.setLineWidth(2.6); c.strokeEllipse(in: CGRect(x: cx - 8, y: cy - 8, width: 16, height: 16))
        c.move(to: CGPoint(x: cx - 8, y: cy)); c.addLine(to: CGPoint(x: cx + 8, y: cy)); c.strokePath()
    case 2: // equaliser bars
        for (i, h) in [8.0, 14.0, 10.0].enumerated() {
            fill(c, rrect(CGRect(x: cx - 8 + CGFloat(i)*6, y: cy + 7 - h, width: 4, height: h), 1.5), g)
        }
    default: // headline lines
        for (i, w) in [16.0, 16.0, 10.0].enumerated() {
            fill(c, rrect(CGRect(x: cx - 8, y: cy - 7 + CGFloat(i)*6, width: w, height: 3), 1.5), g)
        }
    }
}

func hero(_ k: CGFloat, _ path: String) {
    let W = 1280*k, H = 640*k
    let c = CGContext(data: nil, width: Int(W), height: Int(H), bitsPerComponent: 8, bytesPerRow: 0,
                      space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    c.translateBy(x: 0, y: H); c.scaleBy(x: 1, y: -1); c.scaleBy(x: k, y: k)   // 1280x640 units, y down
    c.setShouldAntialias(true); c.interpolationQuality = .high
    let all = CGRect(x: 0, y: 0, width: 1280, height: 640)

    // Background: a diagonal blue gradient, a faint dot grid and two soft lights.
    gradientFill(c, CGPath(rect: all, transform: nil), BG_TOP, BG_BOTTOM, from: .zero, to: CGPoint(x: 1280, y: 640))
    c.setFillColor(hex("#CDE7E1", 0.07))
    for gx in stride(from: CGFloat(16), to: 1280, by: 28) { for gy in stride(from: CGFloat(16), to: 640, by: 28) {
        c.fillEllipse(in: CGRect(x: gx - 1.2, y: gy - 1.2, width: 2.4, height: 2.4))
    } }
    glow(c, at: CGPoint(x: 860, y: 290), radius: 430, hex("#CDE7E1", 0.16))
    glow(c, at: CGPoint(x: 120, y: 640), radius: 380, hex("#FFC24B", 0.08))

    // Left: eyebrow, logo and name, tagline, description, feature chips.
    let eb = font(15, 600), ebText = "OPEN SOURCE  ·  ANDROID TV"
    let ebW = width(ebText, eb, tracking: 1.6) + 28
    fill(c, rrect(CGRect(x: 84, y: 112, width: ebW, height: 30), 15), hex("#FFC24B", 0.14))
    text(c, ebText, eb, AMBER, x: 98, baseline: 132, tracking: 1.6)

    mark(c, x: 86, y: 170, h: 79)
    text(c, "TV Router", wordmarkFont(70), TEXT, x: 200, baseline: 236, tracking: -0.8)
    text(c, "One TV, each app on its own route.", font(30, 500), TEXT, x: 86, baseline: 318)
    text(c, "Give each app on your Android TV its own", font(21, 400), MUTED, x: 86, baseline: 366)
    text(c, "WireGuard connection, and block the trackers.", font(21, 400), MUTED, x: 86, baseline: 396)

    // Four chips in a tidy two-by-two grid: equal columns, equal gaps.
    let chips: [(String, CGColor)] = [("A country per app", AMBER), ("No leaks", ROUTE),
                                      ("Tracker blocking", BLOCK), ("Free, no account", hex("#C9B6F2"))]
    let col0 = max(chipWidth(chips[0].0), chipWidth(chips[2].0)), col1 = max(chipWidth(chips[1].0), chipWidth(chips[3].0))
    for (i, ch) in chips.enumerated() {
        let colX: CGFloat = i % 2 == 0 ? 86 : 86 + col0 + 10
        _ = chip(c, x: colX, y: 446 + CGFloat(i / 2) * 46, ch.0, dot: ch.1, w: i % 2 == 0 ? col0 : col1)
    }

    // Right: the TV, with a soft shadow and a stand.
    let tv = CGRect(x: 600, y: 118, width: 420, height: 300)
    c.saveGState()
    c.setShadow(offset: CGSize(width: 0, height: 22), blur: 40, color: hex("#03161A", 0.55))
    fill(c, rrect(tv, 22), PANEL)
    c.restoreGState()
    c.addPath(rrect(tv.insetBy(dx: 0.75, dy: 0.75), 21.25)); c.setStrokeColor(hex("#CDE7E1", 0.18)); c.setLineWidth(1.5); c.strokePath()
    // stand
    let neck = CGMutablePath()
    neck.move(to: CGPoint(x: 790, y: tv.maxY)); neck.addLine(to: CGPoint(x: 830, y: tv.maxY))
    neck.addLine(to: CGPoint(x: 842, y: tv.maxY + 34)); neck.addLine(to: CGPoint(x: 778, y: tv.maxY + 34)); neck.closeSubpath()
    fill(c, neck, hex("#082429"))
    fill(c, rrect(CGRect(x: 724, y: tv.maxY + 32, width: 172, height: 10), 5), hex("#082429"))

    let screen = tv.insetBy(dx: 14, dy: 14)
    gradientFill(c, rrect(screen, 12), SCREEN_TOP, SCREEN_BOTTOM, from: CGPoint(x: 0, y: screen.minY), to: CGPoint(x: 0, y: screen.maxY))
    // screen header: "Your apps" and the routing status pill
    text(c, "Your apps", font(15, 600), MUTED, x: screen.minX + 18, baseline: screen.minY + 28)
    let pill = CGRect(x: screen.maxX - 128, y: screen.minY + 11, width: 112, height: 24)
    fill(c, rrect(pill, 12), hex("#FFC24B", 0.18))
    c.setFillColor(AMBER); c.fillEllipse(in: CGRect(x: pill.minX + 11, y: pill.midY - 4, width: 8, height: 8))
    text(c, "Routing on", font(13, 600), AMBER, x: pill.minX + 26, baseline: pill.midY + 4.5)

    let rows: [(String, String, CGColor, Int)] = [
        ("Video app", "United Kingdom", hex("#C9B6F2"), 0),
        ("Sports app", "Japan", hex("#F6D28B"), 1),
        ("Music app", "Normal connection", hex("#9FD8E8"), 2),
        ("News app", "Normal connection", hex("#F2B8B5"), 3),
    ]
    let rowH: CGFloat = 48, gap: CGFloat = 8, top = screen.minY + 46
    var ports: [CGPoint] = []
    for (i, r) in rows.enumerated() {
        var box = CGRect(x: screen.minX + 14, y: top + CGFloat(i)*(rowH + gap), width: screen.width - 28, height: rowH)
        if i == 0 {   // the focused row, as on Android TV: lighter, slightly larger, outlined
            box = box.insetBy(dx: -4, dy: -2)
            c.saveGState(); c.setShadow(offset: CGSize(width: 0, height: 6), blur: 14, color: hex("#03161A", 0.5))
            fill(c, rrect(box, 12), ROW_FOCUS); c.restoreGState()
            c.addPath(rrect(box.insetBy(dx: 1, dy: 1), 11)); c.setStrokeColor(hex("#F2FAF7", 0.85)); c.setLineWidth(2); c.strokePath()
        } else {
            fill(c, rrect(box, 12), ROW)
        }
        appIcon(c, CGRect(x: box.minX + 10, y: box.midY - 15, width: 30, height: 30), r.2, glyph: r.3)
        text(c, r.0, font(16, 600), TEXT, x: box.minX + 52, baseline: box.midY - 2)
        text(c, r.1, font(12.5, 400), MUTED, x: box.minX + 52, baseline: box.midY + 15)
        ports.append(CGPoint(x: box.maxX - 16, y: box.midY))
    }

    // Destinations, stacked on the right.
    let bx: CGFloat = 1150
    let shield = CGPoint(x: bx, y: 92), uk = CGPoint(x: bx, y: 222), jp = CGPoint(x: bx, y: 352), home = CGPoint(x: bx, y: 500)

    // Routes leave each row, cross the bezel and curve to their destination.
    let ukEnd = CGPoint(x: uk.x - 34, y: uk.y)
    route(c, [ports[0], ukEnd])
    // The tracker branch splits off the UK route and is stopped at the shield.
    let split = onCurve(ports[0], ukEnd, t: 0.42)
    route(c, [split, CGPoint(x: shield.x - 38, y: shield.y)], color: BLOCK, w: 5)
    route(c, [ports[1], CGPoint(x: jp.x - 34, y: jp.y)])
    // News joins the Music route, which goes on to your normal connection.
    let homeEnd = CGPoint(x: home.x - 34, y: home.y)
    route(c, [ports[2], homeEnd])
    let join = onCurve(ports[2], homeEnd, t: 0.8)
    route(c, [ports[3], join])
    for (i, p) in ports.enumerated() {   // where each route leaves its row
        c.setFillColor(i < 2 ? AMBER : ROUTE)
        c.fillEllipse(in: CGRect(x: p.x - 5, y: p.y - 5, width: 10, height: 10))
    }
    for p in [split] {                    // the junction where the tracker is split off
        c.setFillColor(PANEL); c.fillEllipse(in: CGRect(x: p.x - 8, y: p.y - 8, width: 16, height: 16))
        c.setFillColor(BLOCK); c.fillEllipse(in: CGRect(x: p.x - 4.5, y: p.y - 4.5, width: 9, height: 9))
    }

    badge(c, shield, .blocked, label: "Tracker blocked")
    badge(c, uk, .country("UK"), label: "United Kingdom")
    badge(c, jp, .country("JP"), label: "Japan")
    badge(c, home, .home, label: "Normal connection")

    let img = c.makeImage()!
    // JPEG at quality 0.92: the gradients and glows make a PNG about 3 MB at 2x;
    // this is about 400 KB and looks the same.
    let d = CGImageDestinationCreateWithURL(URL(fileURLWithPath: path) as CFURL, UTType.jpeg.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(d, img, [kCGImageDestinationLossyCompressionQuality: 0.92] as CFDictionary); CGImageDestinationFinalize(d)
}

@main enum Main {
    static func main() {
        let out = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "."
        hero(2, "\(out)/readme-hero.jpg")      // README (sharp on high-density screens)
        hero(1, "\(out)/social-preview.jpg")   // GitHub Settings › Social preview (1280x640, under 1 MB)
    }
}

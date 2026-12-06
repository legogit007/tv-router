// Renders the TV banner (each density) and launcher icon previews as PNGs.
//
//   swiftc -O render.swift -o render && ./render <out-dir>
//
// Colours can be overridden with BG, LINE, NODEA, NODEB and TEXT (hex), and
// the Roboto font file with ROBOTO_TTF (default: Android Studio's copy).
import Foundation
import CoreGraphics
import CoreText
import ImageIO
import UniformTypeIdentifiers

func hex(_ s: String) -> CGColor {
    let v = UInt32(s.dropFirst(), radix: 16)!
    return CGColor(srgbRed: CGFloat((v>>16)&255)/255, green: CGFloat((v>>8)&255)/255, blue: CGFloat(v&255)/255, alpha: 1)
}
let env = ProcessInfo.processInfo.environment
let BG = hex(env["BG"] ?? "#163A6B")
let LINE = hex(env["LINE"] ?? "#A8C7FA")
let NODE_A = hex(env["NODEA"] ?? "#A8C7FA")
let NODE_B = hex(env["NODEB"] ?? "#8EE3A6")
let TEXT = hex(env["TEXT"] ?? "#E3ECFF")

// Geometry in the 108-unit adaptive canvas (y down). Mirrors ic_launcher_foreground.xml.
// Solid screen with the route cut out of it; all ink inside a circle of radius 23
// around the centre (Google TV shows a 72-unit circle).
struct G {
    static let screen = CGRect(x: 33, y: 40, width: 42, height: 28)
    static let screenR: CGFloat = 7
    static let cut: CGFloat = 4.5          // width of the cut-out route
    static let stemBottom = CGPoint(x: 54, y: 70)
    static let split = CGPoint(x: 54, y: 58)
    static let a = CGPoint(x: 45, y: 49)
    static let b = CGPoint(x: 63, y: 49)
    static let ringR: CGFloat = 5.5        // outer radius of each node hole
    static let greenR: CGFloat = 3.25      // lit node
}

func drawMark(_ c: CGContext, _ t: CGAffineTransform) {
    c.saveGState(); c.concatenate(t)
    c.setFillColor(LINE)
    c.addPath(CGPath(roundedRect: G.screen, cornerWidth: G.screenR, cornerHeight: G.screenR, transform: nil)); c.fillPath()
    // cut-outs drawn in the background colour (the foreground layer is transparent there in the XML)
    c.setStrokeColor(BG); c.setFillColor(BG)
    c.setLineWidth(G.cut); c.setLineCap(.butt); c.setLineJoin(.round)
    c.move(to: G.stemBottom); c.addLine(to: G.split); c.strokePath()   // stem: square end cuts the bottom edge
    c.setLineCap(.round)
    c.move(to: G.a); c.addLine(to: G.split); c.addLine(to: G.b); c.strokePath()
    for p in [G.b] { c.fillEllipse(in: CGRect(x: p.x-G.ringR, y: p.y-G.ringR, width: 2*G.ringR, height: 2*G.ringR)) }
    c.setFillColor(NODE_B); c.fillEllipse(in: CGRect(x: G.b.x-G.greenR, y: G.b.y-G.greenR, width: 2*G.greenR, height: 2*G.greenR))
    c.restoreGState()
}

func ctx(_ w: Int, _ h: Int) -> CGContext {
    let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    c.translateBy(x: 0, y: CGFloat(h)); c.scaleBy(x: 1, y: -1) // y down
    c.setShouldAntialias(true); c.interpolationQuality = .high
    return c
}
func save(_ c: CGContext, _ path: String) {
    let img = c.makeImage()!
    let d = CGImageDestinationCreateWithURL(URL(fileURLWithPath: path) as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(d, img, nil); CGImageDestinationFinalize(d)
}
func robotoFont(_ size: CGFloat, weight: CGFloat) -> CTFont {
    let url = URL(fileURLWithPath: ProcessInfo.processInfo.environment["ROBOTO_TTF"] ?? "/Applications/Android Studio.app/Contents/plugins/design-tools/resources/layoutlib/data/fonts/Roboto-Regular.ttf")
    let descs = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as! [CTFontDescriptor]
    let wght = 0x77676874 // 'wght'
    let d = CTFontDescriptorCreateCopyWithAttributes(descs[0], [kCTFontVariationAttribute: [wght: weight]] as CFDictionary)
    return CTFontCreateWithFontDescriptor(d, size, nil)
}
func drawText(_ c: CGContext, _ s: String, font: CTFont, x: CGFloat, baseline: CGFloat, tracking: CGFloat = 0) {
    let attr = NSAttributedString(string: s, attributes: [kCTFontAttributeName as NSAttributedString.Key: font, kCTForegroundColorAttributeName as NSAttributedString.Key: TEXT, kCTKernAttributeName as NSAttributedString.Key: tracking])
    let line = CTLineCreateWithAttributedString(attr)
    c.saveGState(); c.translateBy(x: x, y: baseline); c.scaleBy(x: 1, y: -1)
    c.textPosition = .zero; CTLineDraw(line, c); c.restoreGState()
}
func textWidth(_ s: String, _ f: CTFont, tracking: CGFloat = 0) -> CGFloat {
    let attr = NSAttributedString(string: s, attributes: [kCTFontAttributeName as NSAttributedString.Key: f, kCTKernAttributeName as NSAttributedString.Key: tracking])
    return CGFloat(CTLineGetTypographicBounds(CTLineCreateWithAttributedString(attr), nil, nil, nil))
}

// Banner at 320x180 units (xhdpi px), drawn at scale k.
func banner(_ k: CGFloat, _ path: String) {
    let w = Int(320*k), h = Int(180*k); let c = ctx(w, h)
    c.setFillColor(BG); c.fill(CGRect(x: 0, y: 0, width: w, height: h))
    let markSize: CGFloat = 112*k // mark drawn from 108 canvas; visible mark spans ~62 of 108
    let font = robotoFont(40*k, weight: 500)
    let tw = textWidth("TV Router", font)
    let markVisible = markSize * (42.0/108.0)
    let gap = 14*k
    let total = markVisible + gap + tw
    let x0 = (CGFloat(w) - total)/2
    // mark visible box x 23..85 within canvas -> offset
    let s = markSize/108
    let mx = x0 - 33*s
    let my = CGFloat(h)/2 - 54*s // visual centre of mark (29..86) ~ 57.5
    drawMark(c, CGAffineTransform(a: s, b: 0, c: 0, d: s, tx: mx, ty: my))
    let capH = CTFontGetCapHeight(font)
    drawText(c, "TV Router", font: font, x: x0 + markVisible + gap, baseline: CGFloat(h)/2 + capH/2)
    save(c, path)
}

// Full-bleed icon (background + foreground), with optional circle/squircle mask preview.
func icon(_ px: Int, _ path: String, mask: String = "none") {
    let c = ctx(px, px); let s = CGFloat(px)/108
    if mask == "circle" { c.addEllipse(in: CGRect(x: 0, y: 0, width: px, height: px)); c.clip() }
    if mask == "rounded" { c.addPath(CGPath(roundedRect: CGRect(x: 0, y: 0, width: px, height: px), cornerWidth: CGFloat(px)*0.18, cornerHeight: CGFloat(px)*0.18, transform: nil)); c.clip() }
    c.setFillColor(BG); c.fill(CGRect(x: 0, y: 0, width: px, height: px))
    drawMark(c, CGAffineTransform(scaleX: s, y: s))
    save(c, path)
}

let out = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "."
for (name, k) in [("mdpi",0.5),("hdpi",0.75),("xhdpi",1.0),("xxhdpi",1.5),("xxxhdpi",2.0)] { banner(CGFloat(k), "\(out)/banner-\(name).png") }
icon(432, "\(out)/icon-432.png"); icon(432, "\(out)/icon-circle.png", mask: "circle"); icon(432, "\(out)/icon-rounded.png", mask: "rounded")
icon(48, "\(out)/icon-48.png")
func tvCircle(_ px: Int, _ path: String) { // what Google TV shows: centre 72 of 108 units, circle
    let c = ctx(px, px); let s = CGFloat(px)/72
    c.addEllipse(in: CGRect(x: 0, y: 0, width: px, height: px)); c.clip()
    c.setFillColor(BG); c.fill(CGRect(x: 0, y: 0, width: px, height: px))
    drawMark(c, CGAffineTransform(a: s, b: 0, c: 0, d: s, tx: -18*s, ty: -18*s)); save(c, path)
}
tvCircle(150, "\(out)/tv-150.png"); tvCircle(600, "\(out)/tv-600.png"); icon(24, "\(out)/icon-24.png"); icon(512, "\(out)/icon-512.png")

// TV Router logo: geometry and colours, shared by logo.swift and hero.swift.
//
// A TV showing a world map, with two amber pins (pick a country) and a shield
// badge on its corner holding a crossed-out eye (trackers blocked).
// Original artwork: every shape below is drawn here, nothing is traced.
//
// Units are the 108 x 108 adaptive-icon canvas, y down. All ink sits inside a
// circle of radius 31 around the centre: inside the 66-unit safe zone (radius
// 33) that no launcher mask clips, and inside Google TV's 72-unit visible circle.
import Foundation
import CoreGraphics

enum Logo {
    // Palette (sRGB).
    static let bgHex = "#0E3B43"      // background layer, and the ink inside the shield
    static let screenHex = "#17535C"  // the TV screen
    static let landHex = "#5E9A98"    // the map
    static let markHex = "#E6F2EE"    // TV frame, stand and shield
    static let pinHex = "#FFC24B"     // country pins
    static let textHex = "#F2FAF7"    // wordmark

    static func color(_ s: String, _ a: CGFloat = 1) -> CGColor {
        let v = UInt32(s.dropFirst(), radix: 16)!
        return CGColor(srgbRed: CGFloat((v >> 16) & 255) / 255, green: CGFloat((v >> 8) & 255) / 255,
                       blue: CGFloat(v & 255) / 255, alpha: a)
    }

    // MARK: primitives
    static func rrect(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) -> CGPath {
        CGPath(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerWidth: r, cornerHeight: r, transform: nil)
    }
    static func circle(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat) -> CGPath {
        CGPath(ellipseIn: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r), transform: nil)
    }
    static func polygon(_ pts: [(CGFloat, CGFloat)]) -> CGPath {
        let p = CGMutablePath()
        p.addLines(between: pts.map { CGPoint(x: $0.0, y: $0.1) }); p.closeSubpath()
        return p
    }
    static func line(_ a: CGPoint, _ b: CGPoint, width: CGFloat, cap: CGLineCap = .round) -> CGPath {
        let p = CGMutablePath(); p.move(to: a); p.addLine(to: b)
        return p.copy(strokingWithWidth: width, lineCap: cap, lineJoin: .round, miterLimit: 10)
    }
    static func moved(_ p: CGPath, to c: CGPoint, scale s: CGFloat, from o: CGPoint) -> CGPath {
        var t = CGAffineTransform(translationX: c.x, y: c.y).scaledBy(x: s, y: s).translatedBy(x: -o.x, y: -o.y)
        return p.copy(using: &t)!
    }

    // MARK: TV
    static let outer = rrect(27, 33, 54, 38, 9)          // frame, outside edge (5 units thick)
    static let inner = rrect(32, 38, 44, 28, 4)          // the screen
    static let stand = rrect(45, 74, 18, 4, 2)

    // MARK: map (drawn from scratch: six simplified land masses and an island)
    static let landPolys: [[(CGFloat, CGFloat)]] = [
        [(2,4),(8,2),(15,2),(18,4),(16,7),(13,9),(12,12),(10,14),(9,12),(6,10),(3,8)],
        [(17,1),(21,0.8),(20.5,3),(18,3.2)],
        [(12,15),(16,15),(18,17),(17,21),(15,25),(14,27),(13,23),(12,19)],
        [(21,4),(25,3),(27,4),(26,7),(23,8),(21,7)],
        [(21,10),(26,9),(29,11),(29,14),(27,18),(25,22),(24,19),(22,15),(21,12)],
        [(28,3),(34,2),(41,3),(43,6),(40,9),(37,11),(34,13),(31,11),(29,9),(27.5,6.5)],
        [(36,18),(40,17),(42,19),(41,22),(37,22),(36,20)],
    ]
    static var land: CGPath {
        var all = CGMutablePath() as CGPath
        for poly in landPolys {
            let p = polygon(poly.map { ($0.0 + 32, $0.1 + 38) })
            // a 1.2-unit round-joined outline softens every corner
            let soft = p.union(p.copy(strokingWithWidth: 1.2, lineCap: .round, lineJoin: .round, miterLimit: 10))
            all = all.union(soft)
        }
        return all.intersection(inner)
    }

    // MARK: pins
    static let pinTips: [CGPoint] = [CGPoint(x: 41, y: 49), CGPoint(x: 56.5, y: 47)]
    static let pinK: CGFloat = 0.85
    static func pinShape(_ t: CGPoint) -> CGPath {
        let k = pinK, x = t.x, y = t.y
        let p = CGMutablePath()
        p.move(to: t)
        p.addCurve(to: CGPoint(x: x - 4*k, y: y - 7.6*k), control1: CGPoint(x: x - 1.6*k, y: y - 2.8*k), control2: CGPoint(x: x - 4*k, y: y - 4.8*k))
        p.addArc(center: CGPoint(x: x, y: y - 7.6*k), radius: 4*k, startAngle: .pi, endAngle: 0, clockwise: false)
        p.addCurve(to: t, control1: CGPoint(x: x + 4*k, y: y - 4.8*k), control2: CGPoint(x: x + 1.6*k, y: y - 2.8*k))
        p.closeSubpath()
        return p
    }
    static func pinHole(_ t: CGPoint) -> CGPath { circle(t.x, t.y - 7.6*pinK, 1.5*pinK) }
    static var pins: CGPath {
        var all = CGMutablePath() as CGPath
        for t in pinTips { all = all.union(pinShape(t).subtracting(pinHole(t))) }
        return all
    }
    static var pinGaps: CGPath {   // a 1.2-unit ring of screen colour around each pin
        var all = CGMutablePath() as CGPath
        for t in pinTips {
            let s = pinShape(t)
            all = all.union(s.union(s.copy(strokingWithWidth: 2.4, lineCap: .round, lineJoin: .round, miterLimit: 10)))
        }
        return all
    }

    // MARK: shield (drawn about (54, 53), then placed on the TV's corner)
    static var shieldBase: CGPath {
        let p = CGMutablePath()
        p.move(to: CGPoint(x: 54, y: 39.5))
        p.addCurve(to: CGPoint(x: 66, y: 43.8), control1: CGPoint(x: 58.5, y: 42.5), control2: CGPoint(x: 63.5, y: 43.8))
        p.addLine(to: CGPoint(x: 66, y: 52.5))
        p.addCurve(to: CGPoint(x: 54, y: 66.5), control1: CGPoint(x: 66, y: 59.5), control2: CGPoint(x: 61.2, y: 63.8))
        p.addCurve(to: CGPoint(x: 42, y: 52.5), control1: CGPoint(x: 46.8, y: 63.8), control2: CGPoint(x: 42, y: 59.5))
        p.addLine(to: CGPoint(x: 42, y: 43.8))
        p.addCurve(to: CGPoint(x: 54, y: 39.5), control1: CGPoint(x: 44.5, y: 43.8), control2: CGPoint(x: 49.5, y: 42.5))
        p.closeSubpath()
        return p
    }
    static let shieldCentre = CGPoint(x: 73, y: 64)
    static let shieldOrigin = CGPoint(x: 54, y: 53)
    static var shield: CGPath { moved(shieldBase, to: shieldCentre, scale: 0.9, from: shieldOrigin) }
    static var shieldCut: CGPath { moved(shieldBase, to: shieldCentre, scale: 1.12, from: shieldOrigin) }  // clear space round the badge
    // Crossed-out eye, cut out of the shield so the background shows through.
    static var eyeInk: CGPath {
        let eye = CGMutablePath()
        eye.move(to: CGPoint(x: 44.5, y: 53))
        eye.addCurve(to: CGPoint(x: 63.5, y: 53), control1: CGPoint(x: 48, y: 47.8), control2: CGPoint(x: 60, y: 47.8))
        eye.addCurve(to: CGPoint(x: 44.5, y: 53), control1: CGPoint(x: 60, y: 58.2), control2: CGPoint(x: 48, y: 58.2))
        eye.closeSubpath()
        let outline = eye.copy(strokingWithWidth: 2.1, lineCap: .round, lineJoin: .round, miterLimit: 10)
        let a = CGPoint(x: 46.5, y: 45), b = CGPoint(x: 61.5, y: 61)
        let ink = outline.union(circle(54, 53, 2.6))
            .subtracting(line(a, b, width: 4.6))
            .union(line(a, b, width: 2.1))
        return moved(ink, to: shieldCentre, scale: 0.9, from: shieldOrigin)
    }

    // MARK: finished layers, back to front
    struct Layer { let name: String; let path: CGPath; let hex: String }
    static var layers: [Layer] {
        let cut = shieldCut
        return [
            Layer(name: "screen", path: inner.subtracting(cut), hex: screenHex),
            Layer(name: "map", path: land.subtracting(cut).subtracting(pinGaps), hex: landHex),
            Layer(name: "frame", path: outer.subtracting(inner).subtracting(cut), hex: markHex),
            Layer(name: "stand", path: stand.subtracting(cut), hex: markHex),
            Layer(name: "pins", path: pins, hex: pinHex),
            Layer(name: "shield", path: shield.subtracting(eyeInk), hex: markHex),
        ]
    }
    // Themed-icon (monochrome) layer: one colour, so no screen or map; same outline.
    static var monochrome: CGPath {
        let cut = shieldCut
        return outer.subtracting(inner).subtracting(cut)
            .union(stand.subtracting(cut))
            .union(pins)
            .union(shield.subtracting(eyeInk))
    }

    // Draws the full-colour mark (no background) with transform t.
    static func draw(_ c: CGContext, _ t: CGAffineTransform) {
        c.saveGState(); c.concatenate(t)
        for l in layers { c.addPath(l.path); c.setFillColor(color(l.hex)); c.fillPath() }
        c.restoreGState()
    }
    // The visible box of the mark on the 108 canvas.
    static var inkBounds: CGRect { layers.reduce(CGRect.null) { $0.union($1.path.boundingBoxOfPath) } }

    // MARK: path data (SVG and VectorDrawable use the same syntax)
    static func num(_ v: CGFloat) -> String {
        var s = String(format: "%.3f", Double(v))
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s.removeLast() }
        return s == "-0" ? "0" : s
    }
    static func pathData(_ p: CGPath) -> String {
        var out = ""
        p.applyWithBlock { e in
            let pts = e.pointee.points
            func pt(_ i: Int) -> String { "\(num(pts[i].x)),\(num(pts[i].y))" }
            switch e.pointee.type {
            case .moveToPoint: out += "M" + pt(0)
            case .addLineToPoint: out += "L" + pt(0)
            case .addQuadCurveToPoint: out += "Q" + pt(0) + " " + pt(1)
            case .addCurveToPoint: out += "C" + pt(0) + " " + pt(1) + " " + pt(2)
            case .closeSubpath: out += "Z"
            @unknown default: break
            }
        }
        return out
    }
}

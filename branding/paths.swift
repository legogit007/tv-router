// Prints the logo's SVG path data, for tv-router-mark.svg and
// ic_launcher_foreground.xml.
//
//   swiftc -O paths.swift -o paths && ./paths
import Foundation
import CoreGraphics
// Same geometry as render.swift.
let screen = CGPath(roundedRect: CGRect(x: 33, y: 40, width: 42, height: 28), cornerWidth: 7, cornerHeight: 7, transform: nil)
let cut: CGFloat = 4.5
let stem = CGMutablePath(); stem.move(to: CGPoint(x: 54, y: 70)); stem.addLine(to: CGPoint(x: 54, y: 58))
let br = CGMutablePath(); br.move(to: CGPoint(x: 45, y: 49)); br.addLine(to: CGPoint(x: 54, y: 58)); br.addLine(to: CGPoint(x: 63, y: 49))
var cuts = stem.copy(strokingWithWidth: cut, lineCap: .butt, lineJoin: .round, miterLimit: 10)
cuts = cuts.union(br.copy(strokingWithWidth: cut, lineCap: .round, lineJoin: .round, miterLimit: 10))
cuts = cuts.union(CGPath(ellipseIn: CGRect(x: 63-5.5, y: 49-5.5, width: 11, height: 11), transform: nil))
let body = screen.subtracting(cuts)
func f(_ v: CGFloat) -> String { var s = String(format: "%.3f", v); while s.hasSuffix("0") { s.removeLast() }; if s.hasSuffix(".") { s.removeLast() }; return s }
func svg(_ p: CGPath) -> String {
    var out = ""
    p.applyWithBlock { e in
        let pts = e.pointee.points
        switch e.pointee.type {
        case .moveToPoint: out += "M\(f(pts[0].x)),\(f(pts[0].y))"
        case .addLineToPoint: out += "L\(f(pts[0].x)),\(f(pts[0].y))"
        case .addQuadCurveToPoint: out += "Q\(f(pts[0].x)),\(f(pts[0].y)) \(f(pts[1].x)),\(f(pts[1].y))"
        case .addCurveToPoint: out += "C\(f(pts[0].x)),\(f(pts[0].y)) \(f(pts[1].x)),\(f(pts[1].y)) \(f(pts[2].x)),\(f(pts[2].y))"
        case .closeSubpath: out += "Z"
        @unknown default: break
        }
    }
    return out
}
print(svg(body))
print(svg(CGPath(ellipseIn: CGRect(x: 63-3.25, y: 49-3.25, width: 6.5, height: 6.5), transform: nil)))

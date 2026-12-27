// Draws the CastPro icon: a C-shaped glass tube around a play wedge, lit pixel by pixel.
// swift ferramentas/gerar_icone.swift <out folder>   -> icone.png, camada.png, logo.png, faixa.png
import AppKit
import simd

typealias V3 = SIMD3<Double>
func hex(_ h: Int) -> V3 { V3(Double(h >> 16 & 255), Double(h >> 8 & 255), Double(h & 255)) / 255 }
func mix(_ a: V3, _ b: V3, _ t: Double) -> V3 { a + (b - a) * min(max(t, 0), 1) }
func ramp(_ s: [(Double, V3)], _ t: Double) -> V3 {
    for i in 1..<s.count where t <= s[i].0 { return mix(s[i-1].1, s[i].1, (t - s[i-1].0) / (s[i].0 - s[i-1].0)) }
    return s.last!.1
}
func smooth(_ a: Double, _ b: Double, _ x: Double) -> Double { let t = min(max((x - a) / (b - a), 0), 1); return t * t * (3 - 2 * t) }

let c = SIMD2(250.0, 256.0), R = 148.0, W = 44.0, open = 43.0 * .pi / 180
let hues: [(Double, V3)] = [(0, hex(0x6BFFCF)), (0.30, hex(0x14EDB4)), (0.55, hex(0x12C4F0)), (0.78, hex(0x3F7BFF)), (1, hex(0x9A5BFF))]
let light = simd_normalize(V3(-0.45, -0.72, 0.80)), half = simd_normalize(light + V3(0, 0, 1))

// distance to the middle of the tube, and how far along the C (0 upper end, 1 lower end)
func tube(_ p: SIMD2<Double>) -> (d: Double, t: Double, dir: SIMD2<Double>) {
    let q = p - c
    var a = atan2(-q.y, q.x); if a < 0 { a += 2 * .pi }      // counter-clockwise from the right
    let lo = open, hi = 2 * .pi - open
    let ca = a < lo || a > hi ? (a < .pi ? lo : hi) : a
    let near = SIMD2(cos(ca), -sin(ca)) * R
    let v = q - near
    return (simd_length(v), (ca - lo) / (hi - lo), v)
}
let tri = [SIMD2(214.0, 196.0), SIMD2(214.0, 316.0), SIMD2(320.0, 256.0)]
func wedge(_ p: SIMD2<Double>) -> Double {   // signed distance, rounded corners
    var d = Double.infinity, s = -1.0
    for i in 0..<3 {
        let a = tri[i], b = tri[(i + 1) % 3], e = b - a, w = p - a
        let h = min(max(simd_dot(w, e) / simd_dot(e, e), 0), 1)
        d = min(d, simd_length(w - e * h))
        if e.x * w.y - e.y * w.x > 0 { s = 1 }
    }
    return s * d - 15
}
func back(_ p: SIMD2<Double>) -> V3 {
    let r = simd_length(p - SIMD2(140, 70)) / 560
    var k = ramp([(0, hex(0x12705F)), (0.38, hex(0x083A3C)), (0.72, hex(0x07172B)), (1, hex(0x050A18))], r)
    k += hex(0x5B3BFF) * 0.30 * exp(-pow(simd_length(p - SIMD2(430, 470)) / 170, 2))
    return k
}
struct Px { var rgb = V3(0, 0, 0), a = 0.0
    mutating func over(_ col: V3, _ al: Double) { let n = al + a * (1 - al); if n > 0 { rgb = (col * al + rgb * a * (1 - al)) / n }; a = n } }

func mark(_ p: SIMD2<Double>, _ px: inout Px, glow: Double) {
    let k = tube(p)
    if glow > 0 { px.over(ramp(hues, k.t), glow * exp(-pow(max(k.d - W, 0) / 38, 2))) }
    let sh = tube(p - SIMD2(9, 17))
    px.over(hex(0x01060C), 0.62 * (1 - smooth(W - 16, W + 20, sh.d)))
    let cov = 1 - smooth(W - 0.7, W + 0.7, k.d)
    if cov > 0 {
        let u = min(k.d / W, 1), z = sqrt(max(1 - u * u, 0))
        let dir = k.d > 0 ? k.dir / k.d : SIMD2(0, 0)
        let n = simd_normalize(V3(dir.x * u, dir.y * u, z * 0.92 + 0.08))
        let base = ramp(hues, k.t)
        let dif = max(simd_dot(n, light), 0)
        var col = base * (0.34 + 0.80 * dif)
        col += base * 0.34 * pow(max(simd_dot(n, simd_normalize(V3(0.6, 0.75, 0.25))), 0), 2.2)  // light bouncing back up
        col += V3(1, 1, 1) * 0.80 * pow(max(simd_dot(n, half), 0), 46)
        col += V3(1, 1, 1) * 0.13 * smooth(0.80, 1, u) * max(simd_dot(n, light), 0)
        px.over(simd_clamp(col, V3(0, 0, 0), V3(1, 1, 1)), cov)
    }
    px.over(hex(0x01060C), 0.55 * (1 - smooth(-10, 22, wedge(p - SIMD2(7, 14)))))
    let d = wedge(p), wc = 1 - smooth(-0.7, 0.7, d)
    if wc > 0 {
        let e = 0.5, g = simd_normalize(SIMD2(wedge(p + SIMD2(e, 0)) - wedge(p - SIMD2(e, 0)), wedge(p + SIMD2(0, e)) - wedge(p - SIMD2(0, e))) + SIMD2(1e-9, 0))
        let s = 1 - smooth(0, 17, -d)               // 1 at the rim, 0 on the flat face
        let n = simd_normalize(V3(g.x * s, g.y * s, 1.05 - s * 0.6))
        let base = mix(hex(0xFFFFFF), hex(0xC9F4FF), (p.y - 180) / 150)
        let col = base * (0.66 + 0.46 * max(simd_dot(n, light), 0)) + V3(1, 1, 1) * 0.25 * pow(max(simd_dot(n, half), 0), 30)
        px.over(simd_clamp(col, V3(0, 0, 0), V3(1, 1, 1)), wc)
    }
}
func render(_ w: Int, _ h: Int, _ f: @escaping (SIMD2<Double>) -> Px) -> CGImage {
    var out = [UInt8](repeating: 0, count: w * h * 4); let ss = 3
    out.withUnsafeMutableBufferPointer { b in
        let buf = UnsafeMutableBufferPointer(rebasing: b[...])
        DispatchQueue.concurrentPerform(iterations: h) { y in
            for x in 0..<w {
                var s = V3(0, 0, 0), a = 0.0
                for j in 0..<ss { for i in 0..<ss {
                    let q = f(SIMD2(Double(x) + (Double(i) + 0.5) / Double(ss), Double(y) + (Double(j) + 0.5) / Double(ss)))
                    s += q.rgb * q.a; a += q.a } }
                let n = Double(ss * ss), o = (y * w + x) * 4
                for k in 0..<3 { buf[o + k] = UInt8(min(max(s[k] / n, 0), 1) * 255 + 0.5) }
                buf[o + 3] = UInt8(min(a / n, 1) * 255 + 0.5)
            }
        }
    }
    let ctx = CGContext(data: &out, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                        space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    return ctx.makeImage()!
}
let dir = CommandLine.arguments[1]
func save(_ i: CGImage, _ n: String) { try! NSBitmapImageRep(cgImage: i).representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: "\(dir)/\(n).png")) }

func corner(_ p: SIMD2<Double>, _ r: Double) -> Double {
    let q = simd_abs(p - SIMD2(256, 256)) - SIMD2(repeating: 256 - r)
    return simd_length(simd_max(q, SIMD2(0, 0))) + min(max(q.x, q.y), 0) - r
}
save(render(512, 512) { p in
    let d = corner(p, 112); var px = Px()
    if d > 1 { return px }
    var col = back(p)
    col += V3(1, 1, 1) * 0.30 * smooth(-7, -1, d) * max(0, 1 - (p.x + p.y) / 620)   // lit edge
    px.over(col, 1)
    mark(p, &px, glow: 0.42)
    px.a = 1 - smooth(-0.7, 0.7, d)
    return px
}, "icone")
// adaptive layer: the 512 grid is the visible 72 of 108
save(render(648, 648) { q in var px = Px(); mark(q * (768.0 / 648) - SIMD2(128, 128), &px, glow: 0.34); return px }, "camada")
save(render(480, 480) { q in var px = Px(); mark(q * (440.0 / 480) + SIMD2(36, 36), &px, glow: 0.0); return px }, "logo")

let art = render(1280, 720) { p in
    var px = Px(); let u = SIMD2(p.x * 0.42, p.y * 0.72); px.over(back(u), 1)
    for i in 0..<3 {   // ribbons of light
        let f = Double(i), y = 560 + f * 34 - 210 * smooth(420, 1280, p.x) + sin(p.x / 170 + f * 0.8) * 44
        px.over(ramp(hues, 0.25 + f * 0.3), 0.50 * exp(-abs(p.y - y) / 3) + 0.13 * exp(-abs(p.y - y) / 46))
    }
    mark((p - SIMD2(196, 200)) * (512.0 / 330), &px, glow: 0.42)
    return px
}
let ctx = CGContext(data: nil, width: 1280, height: 720, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
ctx.draw(art, in: CGRect(x: 0, y: 0, width: 1280, height: 720))
NSGraphicsContext.current = NSGraphicsContext(cgContext: ctx, flipped: false)
let font = NSFont.systemFont(ofSize: 128, weight: .bold)
let name = NSMutableAttributedString(string: "Cast", attributes: [.font: font, .foregroundColor: NSColor.white, .kern: -3])
name.append(NSAttributedString(string: "Pro", attributes: [.font: font, .foregroundColor: NSColor(srgbRed: 0.17, green: 0.95, blue: 0.74, alpha: 1), .kern: -3]))
name.draw(at: NSPoint(x: 545, y: 284))
save(ctx.makeImage()!, "faixa")

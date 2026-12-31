import CoreGraphics
import Foundation

/// The turns between the phone's sensors, the picture on its screen and the upright Joy-Con. Plain Foundation, as
/// Profiles.swift; the Android app's MotionFrame.kt is held to the same results.
enum MotionFrame {
    /// The phone's hardware frame (portrait: x right, y up, z out of the screen) turned into the picture's, as
    /// dm/host/motion_fusion.h's motion_phone_to_switch does. `rotation` is the interface's, in quarter turns, as Android counts
    /// them: 0 is portrait, 1 has the phone's top edge to the left (landscape right), 3 to the right.
    static func phoneToPicture(_ v: SIMD3<Float>, rotation: Int) -> SIMD3<Float> {
        switch rotation {
        case 1: return SIMD3(-v.y, v.x, v.z)
        case 2: return SIMD3(-v.x, -v.y, v.z)
        case 3: return SIMD3(v.y, -v.x, v.z)
        default: return v
        }
    }

    /// The picture's frame turned into the upright Joy-Con's. A pair is held upright, faces to the player, and so is one Joy-Con
    /// on a phone that stands up: the picture's frame as it is. One held sideways is the left one turned a quarter
    /// counterclockwise or the right one a quarter clockwise: dm/host/pad_jc1.h's jc1_sideways_vec, undone.
    static func pictureToJoyCon(_ v: SIMD3<Float>, _ mode: PadMode) -> SIMD3<Float> {
        switch mode {
        case .pair, .leftUp, .rightUp: return v
        case .left: return SIMD3(v.y, -v.x, v.z)
        case .right: return SIMD3(-v.y, v.x, v.z)
        }
    }
}

/// The phone's motion as a stick (GyroStick), in the picture's frame: x right, y up, z out of the screen.
enum GyroMath {
    /// How far the phone is turned like a steering wheel, in degrees, clockwise positive; 0 is level.
    static func wheelAngle(gravity g: SIMD3<Float>) -> Double {
        atan2(Double(g.x), -Double(g.y)) * 180 / .pi
    }

    /// `gravity` is its direction in G, `rate` in rad/s; `center` is the wheel angle that counts as straight.
    static func tilt(_ rule: GyroStick, gravity g: SIMD3<Float>, rate w: SIMD3<Float>, center: Double) -> CGVector {
        let k = min(max(rule.sensitivity, 0.5), 3)
        func axis(_ v: Double, dead: Double, full: Double) -> Double {
            let m = min(1, max(0, (abs(v) - dead) / (full - dead)))
            return v < 0 ? -m : m
        }
        let gx = Double(g.x), gy = Double(g.y), gz = Double(g.z)
        var x = 0.0, y = 0.0
        switch rule.style {
        case .wheel:
            guard hypot(gx, gy) > 0.3 else { return .zero }   // laid flat, a phone has no wheel angle to read
            var a = wheelAngle(gravity: g) - center
            if a > 180 { a -= 360 } else if a < -180 { a += 360 }
            x = axis(a, dead: 2.5, full: 45 / k)
        case .aim:
            // Turned to the right about the world's upright, however far back the phone leans, is right; its top edge coming up
            // from a flat phone is up, as with a real controller's gyro
            let size = (gx * gx + gy * gy + gz * gz).squareRoot()
            let turn = size > 0.3 ? (Double(w.x) * gx + Double(w.y) * gy + Double(w.z) * gz) / size : -Double(w.y)
            x = axis(turn, dead: 0.06, full: 3.5 / k)
            y = axis(Double(w.x), dead: 0.06, full: 3.5 / k)
        }
        return CGVector(dx: rule.flipX ? -x : x, dy: rule.flipY ? -y : y)
    }

    /// The thumb's tilt and the phone's, never beyond full.
    static func add(_ a: CGVector, _ b: CGVector) -> CGVector {
        let x = a.dx + b.dx, y = a.dy + b.dy
        let size = (x * x + y * y).squareRoot()
        return size > 1 ? CGVector(dx: x / size, dy: y / size) : CGVector(dx: x, dy: y)
    }
}

/// A shake made by a key: side to side in the picture's frame, six times a second, in whole cycles so the controller comes
/// back to rest, and never shorter than two (dm/host/hle_hid.c shakes the same way for Space on the Mac).
struct Shaker {
    static let hz = 6.0
    static let acceleration = 3.0   // G
    static let rotation = 1.5       // rad/s
    private static let shortest = 2.0

    private var from: Double?
    private var until: Double?

    /// The key went down or up, at `time` in seconds.
    mutating func set(_ on: Bool, time: Double) {
        if on {
            if !active(time) { from = time }
            until = nil
        } else if let from, until == nil {
            until = from + max(Self.shortest, ((time - from) * Self.hz).rounded(.up)) / Self.hz
        }
    }

    func active(_ time: Double) -> Bool {
        guard let from, time >= from else { return false }
        return until.map { time < $0 } ?? true
    }

    /// What to add: acceleration along the picture's x in G, rotation about its z in rad/s.
    func offset(time: Double) -> (acc: Float, rot: Float) {
        guard let from, active(time) else { return (0, 0) }
        let phase = sin(2 * .pi * Self.hz * (time - from))
        return (Float(Self.acceleration * phase), Float(Self.rotation * phase))
    }
}

/// The phone as both Joy-Cons at once, one in each hand with the arms out as wings, for a game that is flown so (Super Mario Party
/// Jamboree's Paratroopa Flight School). The game takes them pointing ahead, face up: gravity along x is a turn, along y a climb or a
/// dive, and a hand that goes up and down turns its Joy-Con about y and x, so that a left wing's rate is -x-y and a right one's y-x,
/// up negative. Both Joy-Cons get the one sample a phone sends, and these two sums still tell them apart.
struct Wings {
    /// One flap, up and then down.
    static let period = 0.4        // s
    /// The fastest of it: an arm's, not a thumb's.
    static let stroke = 12.0       // rad/s
    /// A key waits this long for the other wing's, so two thumbs that are not quite together flap both.
    static let together = 0.06     // s
    /// A phone moved up and down by both hands, 10 cm or so, flaps as arms do.
    static let lift = 15.0         // rad/s for each m/s
    static let still = 0.12        // m/s: hands that only hold it
    /// How much further than the phone the wings lean: the screen must stay in sight.
    static let lean = 1.4
    private static let leanMost = 75.0 * Double.pi / 180
    private static let memory = 0.35   // s: how long the lift's speed lasts without more push
    private static let settling = 30.0 // s: hands that go on holding it otherwise hold it level in the end

    private struct Flap {
        var from: Double
        var until: Double?

        func active(_ time: Double) -> Bool { until.map { time < $0 } ?? true }

        func rate(_ time: Double) -> Double {
            guard time >= from, active(time) else { return 0 }
            return -Wings.stroke * sin(2 * .pi * (time - from) / Wings.period)
        }
    }

    private var left: Flap?
    private var right: Flap?
    /// How far back the phone leans when the wings are level, in radians from lying flat: as it was held first, and as it is held on
    /// the whole from then on.
    private var level: Double?
    private var speed = 0.0
    /// The last sample: its time and where gravity was for the wings.
    private var last: (time: Double, down: SIMD3<Double>)?

    mutating func set(left l: Bool, right r: Bool, time: Double) {
        Self.key(&left, l, other: right, time)
        Self.key(&right, r, other: left, time)
    }

    private static func key(_ flap: inout Flap?, _ on: Bool, other: Flap?, _ time: Double) {
        if on {
            if let f = flap, f.active(time) {
                flap?.until = nil
            } else if let other, other.active(time) {   // in step with the other wing
                flap = Flap(from: other.from + max(0, ((time - other.from) / period).rounded(.up)) * period)
            } else {
                flap = Flap(from: time + together)
            }
        } else if let f = flap, f.until == nil {   // whole flaps, one at least
            flap?.until = f.from + max(1, ((time - f.from) / period).rounded(.up)) * period
        }
    }

    /// The rates of the left and the right wing as the Joy-Cons' own.
    private static func rotation(_ l: Double, _ r: Double) -> SIMD3<Float> {
        SIMD3(Float(-(l + r) / 2), Float((r - l) / 2), 0)
    }

    /// What the keys do alone, for a phone whose sensors say nothing.
    func rotation(time: Double) -> SIMD3<Float> {
        Self.rotation(left?.rate(time) ?? 0, right?.rate(time) ?? 0)
    }

    /// The Joy-Cons' motion for the phone's, in the picture's frame: turned like a steering wheel it turns, leaned back from how it
    /// was held first it climbs, and moved up and down, or flicked at the top edge, it flaps both wings. The rates have the lean in
    /// them too, as a real one's do: the host makes the direction the Joy-Cons point in from them, and gravity alone would take
    /// seconds to bring it there (dm/host/motion_fusion.h).
    mutating func next(acc: SIMD3<Float>, gravity: SIMD3<Float>, time: Double) -> (acc: SIMD3<Float>, rot: SIMD3<Float>) {
        let gx = Double(gravity.x), gy = Double(gravity.y), gz = Double(gravity.z)
        let back = atan2((gx * gx + gy * gy).squareRoot(), -gz)
        let passed = max(time - (last?.time ?? time), 0), dt = min(passed, 0.1)
        let held = min(max(back, 10 * .pi / 180), 90 * .pi / 180)
        let level = self.level.map { $0 + (held - $0) * dt / Self.settling } ?? held
        self.level = level
        func leaned(_ angle: Double) -> Double { min(max(angle * Self.lean, -Self.leanMost), Self.leanMost) }
        let climb = leaned(back - level), turn = leaned(asin(min(max(gx, -1), 1)))
        // Both are the direction things fall in: what the phone reads besides gravity, along it, is how hard it is pushed up
        let push = (Double(acc.x) - gx) * gx + (Double(acc.y) - gy) * gy + (Double(acc.z) - gz) * gz
        speed = (speed + push * 9.81 * dt) * exp(-dt / Self.memory)
        let moved = max(0, abs(speed) - Self.still) * Self.lift
        let up = min(moved, Self.stroke) * (speed < 0 ? -1 : 1)
        let down = SIMD3(sin(turn) * cos(climb), -sin(climb), -cos(turn) * cos(climb))
        // What stands still in the world turns the other way in the Joy-Con's frame: d(down)/dt = down x rate
        var lean = SIMD3<Double>()
        if let last, passed > 0 {
            let d = (down - last.down) / passed
            lean = SIMD3(d.y * down.z - d.z * down.y, d.z * down.x - d.x * down.z, d.x * down.y - d.y * down.x)
        }
        last = (time, down)
        return (SIMD3<Float>(down), Self.rotation((left?.rate(time) ?? 0) - up, (right?.rate(time) ?? 0) - up) + SIMD3<Float>(lean))
    }
}

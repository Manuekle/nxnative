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

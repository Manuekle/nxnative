import CoreGraphics
import Foundation

/// Which Joy-Con a control or a button belongs to.
enum Side: Int, CaseIterable, Sendable {
    case left = 0
    case right = 1

    /// Its name in a profile (Profiles.swift, `sticks`).
    var id: String { self == .left ? "left" : "right" }
}

/// How the phone is held: both Joy-Cons at once, or one of them on its own, sideways across the phone or upright, the phone
/// standing up in one hand.
enum PadMode: String, CaseIterable, Codable, Identifiable, Sendable {
    case pair
    case left
    case right
    case leftUp
    case rightUp

    /// The ones to choose from; a single Joy-Con is upright or not by a switch of its own.
    static let choices: [PadMode] = [.pair, .left, .right]

    var id: String { rawValue }

    /// The Joy-Con that is on its own; nil for a pair.
    var side: Side? {
        switch self {
        case .pair: return nil
        case .left, .leftUp: return .left
        case .right, .rightUp: return .right
        }
    }

    /// One Joy-Con held upright: the screen stands up too, and the picture's frame is the Joy-Con's own.
    var upright: Bool { self == .leftUp || self == .rightUp }

    /// The same Joy-Con held upright or sideways; a pair stays one.
    func held(upright: Bool) -> PadMode {
        switch side {
        case .left?: return upright ? .leftUp : .left
        case .right?: return upright ? .rightUp : .right
        case nil: return self
        }
    }

    /// The Joy-Cons this mode stands for, as the host's dm_joy_attach counts them: bit 0 the left one, bit 1 the right one.
    var sides: UInt8 {
        switch side {
        case nil: return 0b11
        case .left?: return 0b01
        case .right?: return 0b10
        }
    }

    /// Whether the Joy-Con(s) of this mode have the button.
    func has(_ button: PadButton) -> Bool {
        side == nil || button.side == side
    }
}

/// A Joy-Con (Switch 1) button. Each one belongs to one Joy-Con, the way the hardware reports it.
enum PadButton: String, CaseIterable, Hashable, Sendable {
    case a, b, x, y
    case ls, rs
    case l, r, zl, zr
    case plus, minus
    case left, up, right, down
    case leftSL, leftSR, rightSL, rightSR
    case home, capture

    var side: Side {
        switch self {
        case .a, .b, .x, .y, .rs, .r, .zr, .plus, .rightSL, .rightSR, .home:
            return .right
        case .ls, .l, .zl, .minus, .left, .up, .right, .down, .leftSL, .leftSR, .capture:
            return .left
        }
    }

    /// The nn::hid::NpadButton bit (dm/host/dm_input.h, DM_BTN_*). Home and Capture are not NpadButtons.
    var npadBit: UInt32? {
        switch self {
        case .a: return 1 << 0
        case .b: return 1 << 1
        case .x: return 1 << 2
        case .y: return 1 << 3
        case .ls: return 1 << 4
        case .rs: return 1 << 5
        case .l: return 1 << 6
        case .r: return 1 << 7
        case .zl: return 1 << 8
        case .zr: return 1 << 9
        case .plus: return 1 << 10
        case .minus: return 1 << 11
        case .left: return 1 << 12
        case .up: return 1 << 13
        case .right: return 1 << 14
        case .down: return 1 << 15
        case .leftSL: return 1 << 24
        case .leftSR: return 1 << 25
        case .rightSL: return 1 << 26
        case .rightSR: return 1 << 27
        case .home, .capture: return nil
        }
    }

    /// The button's name, as the Joy-Con prints it.
    var name: String {
        switch self {
        case .a, .b, .x, .y, .l, .r, .zl, .zr: return rawValue.uppercased()
        case .ls: return String(localized: "Left stick")
        case .rs: return String(localized: "Right stick")
        case .plus: return "+"
        case .minus: return "−"
        case .left: return String(localized: "Left")
        case .up: return String(localized: "Up")
        case .right: return String(localized: "Right")
        case .down: return String(localized: "Down")
        case .leftSL: return String(localized: "SL (left)")
        case .leftSR: return String(localized: "SR (left)")
        case .rightSL: return String(localized: "SL (right)")
        case .rightSR: return String(localized: "SR (right)")
        case .home: return "Home"
        case .capture: return String(localized: "Capture")
        }
    }

    /// The input packet's extra-button bit for the buttons that are not NpadButtons.
    var extraBit: UInt8? {
        switch self {
        case .home: return 1 << 0
        case .capture: return 1 << 1
        default: return nil
        }
    }
}

/// A key on the screen: one of the Joy-Con's, or one added to it (Profiles.swift, ExtraKey).
enum PadKey: Hashable, Sendable {
    case button(PadButton)
    case extra(String)

    /// The keys that flap one wing (Wings), on the controller while the phone flies.
    static func wing(_ side: Side) -> PadKey { .extra("wing." + side.id) }
}

/// What the fingers on the screen hold right now, in the frame of the picture the phone draws:
/// sticks run from -1 to 1 with y up. For one Joy-Con that frame is the one it is held in, sideways or upright.
struct InputFrame: Equatable, Sendable {
    var keys: Set<PadKey> = []
    var leftStick: CGVector = .zero
    var rightStick: CGVector = .zero
    /// The fingers on the touch screen area, by slot.
    var touches: [TouchPoint] = []
    /// A shift key is held: the keys that have a second function do that now.
    var shifted = false
    /// The keys that stay held with no finger on them.
    var locked: Set<PadKey> = []
    /// The lock key was tapped: the next key pressed is locked.
    var arming = false

    subscript(side: Side) -> CGVector {
        get { side == .left ? leftStick : rightStick }
        set { if side == .left { leftStick = newValue } else { rightStick = newValue } }
    }
}

/// A finger on the touch screen area: its slot, and where it is on the Switch's screen, 65536 to the whole width or height from
/// the top left.
struct TouchPoint: Equatable, Sendable {
    var id: UInt8
    var x: UInt16
    var y: UInt16

    /// `x` and `y` run from 0 to 1 over the area; a finger that slides off its edge stays on the screen's.
    init(id: UInt8, x: Double, y: Double) {
        func whole(_ v: Double) -> UInt16 { UInt16(min(max(v * 65536, 0), 65535)) }
        self.id = id
        self.x = whole(x)
        self.y = whole(y)
    }
}

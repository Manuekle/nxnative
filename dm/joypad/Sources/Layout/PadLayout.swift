import SwiftUI

enum PadAction: Hashable {
    case menu
    /// Keeps a key held without the finger (KeyMapper.lock).
    case lock
    /// To the next open game (shown while the phone is linked to more than one).
    case switchGame
    /// Makes the phone a pair of wings, or a controller again (Wings).
    case fly
}

enum KeyLabel: Hashable {
    case text(String)
    case symbol(String)
}

/// What a key shows: its label, what it does in this game, whether a tap leaves it held, whether it beats while held, and what it
/// does while a shift key is held, if that is something else.
struct KeyCap: Hashable {
    var label: KeyLabel
    var caption: String?
    var latch = false
    var turbo = false
    var second: String?
}

enum KeyShape {
    case circle(CGFloat)      // radius
    case capsule(CGSize)
    case square(CGFloat)      // side

    var size: CGSize {
        switch self {
        case .circle(let r): return CGSize(width: 2 * r, height: 2 * r)
        case .capsule(let s): return s
        case .square(let s): return CGSize(width: s, height: s)
        }
    }

    func scaled(_ k: CGFloat) -> KeyShape {
        switch self {
        case .circle(let r): return .circle(r * k)
        case .capsule(let s): return .capsule(CGSize(width: s.width * k, height: s.height * k))
        case .square(let s): return .square(s * k)
        }
    }
}

/// Four keys around a centre, north, east, south, west: the left Joy-Con's direction buttons or the right one's ABXY.
/// A finger between two neighbours presses both, within `comboHalfAngle` degrees of the diagonal.
struct Cluster {
    var keys: [PadButton]
    var caps: [KeyCap]
    var gap: CGFloat
    var keyRadius: CGFloat
    var comboHalfAngle: Double

    var reach: CGFloat { gap + keyRadius }

    init(keys: [PadButton], labels: [KeyLabel], gap: CGFloat, keyRadius: CGFloat, comboHalfAngle: Double) {
        self.keys = keys
        self.caps = labels.map { KeyCap(label: $0) }
        self.gap = gap
        self.keyRadius = keyRadius
        self.comboHalfAngle = comboHalfAngle
    }

    static let offsets = [CGVector(dx: 0, dy: -1), CGVector(dx: 1, dy: 0), CGVector(dx: 0, dy: 1), CGVector(dx: -1, dy: 0)]

    func keys(at p: CGPoint, center: CGPoint) -> Set<PadKey> {
        let dx = Double(p.x - center.x), dy = Double(center.y - p.y)
        guard hypot(dx, dy) >= Double(gap) * 0.3 else { return [] }   // the middle presses nothing
        var angle = atan2(dy, dx) * 180 / .pi
        if angle < 0 { angle += 360 }
        let directions: [Double] = [90, 0, 270, 180]
        var out = Set<PadKey>()
        for (i, key) in keys.enumerated() {
            var diff = abs(angle - directions[i])
            if diff > 180 { diff = 360 - diff }
            if diff < 45 + comboHalfAngle { out.insert(.button(key)) }
        }
        return out
    }
}

struct Control: Identifiable {
    enum Kind {
        case key(PadKey, KeyShape, KeyCap)
        case cluster(Cluster)
        case stick(Side, ring: CGFloat, knob: CGFloat)
        case action(PadAction, radius: CGFloat)
        /// The Switch's touch screen: under every other control, which take their touches first.
        case screen(CGSize)
        /// Steers a stick from wherever a finger lands on it; under the others too.
        case camera(Side, CGSize)
    }

    let id: String
    var kind: Kind
    var center: CGPoint
    let side: Side
    /// Taken off the controller by the player: only the layout editor still draws it.
    var hidden = false
    /// The lock key's own button, if it has one, and its name in this game.
    var holds: PadButton?
    var caption: String?

    /// Half the control's width and height.
    var halfSize: CGSize {
        switch kind {
        case .key(_, let shape, _): return CGSize(width: shape.size.width / 2, height: shape.size.height / 2)
        case .cluster(let cluster): return CGSize(width: cluster.reach, height: cluster.reach)
        case .stick(_, let ring, _): return CGSize(width: ring, height: ring)
        case .action(_, let radius): return CGSize(width: radius, height: radius)
        case .screen(let size), .camera(_, let size): return CGSize(width: size.width / 2, height: size.height / 2)
        }
    }

    /// The Joy-Con buttons on it.
    var buttons: [PadButton] {
        switch kind {
        case .key(.button(let button), _, _): return [button]
        case .cluster(let cluster): return cluster.keys
        case .key, .stick, .action, .screen, .camera: return []
        }
    }

    /// An area that lies under the other controls.
    var isArea: Bool {
        switch kind {
        case .screen, .camera: return true
        default: return false
        }
    }

    /// How far a point is from the control, in units of its size: 0 at the centre, 1 on its edge.
    func score(_ p: CGPoint) -> CGFloat {
        let dx = p.x - center.x, dy = p.y - center.y
        switch kind {
        case .key(_, let shape, _):
            switch shape {
            case .circle(let r):
                return hypot(dx, dy) / r
            case .square(let s):
                return hypot(dx, dy) / (s * 0.62)
            case .capsule(let size):
                let r = size.height / 2
                let ex = max(0, abs(dx) - (size.width / 2 - r))
                return hypot(ex, dy) / r
            }
        case .cluster(let cluster):
            return hypot(dx, dy) / cluster.reach
        case .stick(_, let ring, _):
            return hypot(dx, dy) / ring
        case .action(_, let radius):
            return hypot(dx, dy) / radius
        case .screen(let size), .camera(_, let size):
            return max(abs(dx) / (size.width / 2), abs(dy) / (size.height / 2))
        }
    }

    /// How far beyond its edge a control still takes a touch (a thumb is wide and lands a little off).
    var slop: CGFloat {
        switch kind {
        case .key: return 1.35
        case .cluster: return 1.25
        case .stick: return 1.3
        case .action: return 1.6
        case .screen, .camera: return 1
        }
    }

    static func makeKey(_ button: PadButton, _ shape: KeyShape, _ label: KeyLabel, at p: CGPoint) -> Control {
        Control(id: "key.\(button.rawValue)", kind: .key(.button(button), shape, KeyCap(label: label)), center: p, side: button.side)
    }

    static func makeStick(_ side: Side, ring: CGFloat, knob: CGFloat, at p: CGPoint) -> Control {
        Control(id: side == .left ? "stick.left" : "stick.right", kind: .stick(side, ring: ring, knob: knob), center: p, side: side)
    }

    static func makeCluster(_ name: String, _ cluster: Cluster, side: Side, at p: CGPoint) -> Control {
        Control(id: "cluster.\(name)", kind: .cluster(cluster), center: p, side: side)
    }

    static func makeAction(_ action: PadAction, radius: CGFloat, side: Side, at p: CGPoint) -> Control {
        Control(id: "action.\(action)", kind: .action(action, radius: radius), center: p, side: side)
    }
}

/// One Joy-Con's shell: its rect, its corners and its coloured rail strip, in screen points.
struct BodyPiece: Identifiable {
    let id: String
    let side: Side
    let rect: CGRect
    let radii: RectangleCornerRadii
    let rail: CGRect

    /// Whether a box of that half size around the point is on the shell whole, off the rail and inside the round corners.
    func holds(_ p: CGPoint, half: CGSize) -> Bool {
        guard abs(p.x - rail.midX) >= half.width + rail.width / 2 || abs(p.y - rail.midY) >= half.height + rail.height / 2 else { return false }
        func inside(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat) -> Bool {   // x and y in from the corner
            x >= 0 && y >= 0 && (x >= r || y >= r || (r - x) * (r - x) + (r - y) * (r - y) <= r * r)
        }
        let l = p.x - half.width - rect.minX, r = rect.maxX - p.x - half.width, t = p.y - half.height - rect.minY, b = rect.maxY - p.y - half.height
        return inside(l, t, radii.topLeading) && inside(l, b, radii.bottomLeading) && inside(r, b, radii.bottomTrailing) && inside(r, t, radii.topTrailing)
    }
}

/// Where everything goes for a mode and a screen. The drawing and the touch surface both read it, so what you see
/// is what you press.
struct PadLayout {
    /// What tells one layout from another: a change of it lets go of whatever the fingers held.
    struct Key: Equatable {
        var base: String
        var switcher = false
        var flying = false
        var custom = PadCustom()
    }

    var key: Key
    let mode: PadMode
    let bodies: [BodyPiece]
    var controls: [Control]
    let statusCenter: CGPoint
    let statusWidth: CGFloat
    let lightsCenter: CGPoint
    /// The screen, points per design unit, and where the design units count from: x in from either side, y up.
    let size: CGSize
    let unit: CGFloat
    let origin: CGPoint

    static let empty = PadLayout(key: Key(base: "empty"), mode: .pair, bodies: [], controls: [], statusCenter: .zero, statusWidth: 0,
                                 lightsCenter: .zero, size: .zero, unit: 1, origin: .zero)

    /// `scale` is the player's Size setting (1 = as designed for a 414-point-tall phone). `switcher` adds the button that
    /// goes to the next open game, beside the menu's. `custom` is what the game's profile changes; `editing` keeps the controls
    /// it hides, marked. `flying` puts a key for each wing where the inner thumb controls are.
    static func make(mode: PadMode, size: CGSize, insets: EdgeInsets, scale: CGFloat = 1, switcher: Bool = false,
                     flying: Bool = false, custom: PadCustom = PadCustom(), editing: Bool = false) -> PadLayout {
        guard size.width > 200, size.height > 150 else { return .empty }
        var layout: PadLayout
        switch mode {
        case .pair: layout = pair(size: size, insets: insets, scale: scale)
        case .left: layout = single(.left, size: size, insets: insets, scale: scale)
        case .right: layout = single(.right, size: size, insets: insets, scale: scale)
        case .leftUp: layout = standing(.left, size: size, insets: insets, scale: scale)
        case .rightUp: layout = standing(.right, size: size, insets: insets, scale: scale)
        }
        layout.customize(custom, editing: editing)
        if flying, custom.wings { layout.spreadWings() }
        if switcher, let menu = layout.control(for: .menu), case .action(_, let radius) = menu.kind {
            layout.controls.append(.makeAction(.switchGame, radius: radius, side: menu.side,
                                               at: CGPoint(x: menu.center.x + 2.8 * radius, y: menu.center.y)))
        }
        layout.key.switcher = switcher
        return layout
    }

    /// The width and height of an added key, in design units.
    static let extraSize = CGSize(width: 62, height: 38)
    /// The touch screen area's, the shape of the Switch's.
    static let screenSize = CGSize(width: 240, height: 135)
    static let cameraSize = CGSize(width: 220, height: 150)

    private mutating func customize(_ custom: PadCustom, editing: Bool) {
        key.custom = custom
        if let camera = custom.camera {
            let side = camera.side(mode)
            controls.insert(Control(id: "camera", kind: .camera(side, CGSize(width: Self.cameraSize.width * unit, height: Self.cameraSize.height * unit)),
                                    center: mode.upright ? statusCenter : CGPoint(x: size.width / 2, y: size.height * 0.7), side: side), at: 0)
        }
        if custom.touchScreen {   // first: drawn under the others
            controls.insert(Control(id: "touchscreen", kind: .screen(CGSize(width: Self.screenSize.width * unit, height: Self.screenSize.height * unit)),
                                    center: mode.upright ? statusCenter : CGPoint(x: size.width / 2, y: size.height * 0.46), side: mode.side ?? .left), at: 0)
        }
        if custom.wings {
            controls.append(.makeAction(.fly, radius: 21 * unit, side: .right, at: CGPoint(x: size.width - origin.x - 148 * unit, y: origin.y - 238 * unit)))
        }
        /// "A+B": what a key of more than one button presses.
        func names(_ first: String?, _ also: [String]?) -> String {
            ([first].compactMap { $0 } + (also ?? []).compactMap { PadButton(rawValue: $0)?.name }.filter { $0 != first }).joined(separator: "+")
        }
        func second(_ name: String?) -> String? {
            name == SecondFunction.nothing ? "–" : name.flatMap(PadButton.init(rawValue:))?.name
        }
        for extra in custom.extras {
            let x = CGFloat(extra.x) * unit
            var text = extra.label ?? names(extra.shift == true ? String(localized: "Shift") : extra.shake == true ? String(localized: "Shake") : extra.sends.flatMap(PadButton.init(rawValue:))?.name, extra.also)
            if text.isEmpty { text = "?" }
            let shape = KeyShape.capsule(CGSize(width: Self.extraSize.width * unit, height: Self.extraSize.height * unit))
            controls.append(Control(id: "extra.\(extra.id)", kind: .key(.extra(extra.id), shape, KeyCap(label: .text(text), latch: extra.latch ?? false, turbo: extra.turbo ?? false, second: second(extra.second))),
                                    center: CGPoint(x: extra.side == "left" ? origin.x + x : size.width - origin.x - x, y: origin.y - CGFloat(extra.up) * unit),
                                    side: mode.side ?? (extra.side == "left" ? .left : .right)))
        }
        func cap(_ button: PadButton, _ old: KeyCap) -> KeyCap {
            guard let tweak = custom.buttons[button.rawValue] else { return old }
            var new = old
            let sends = tweak.sends.flatMap(PadButton.init(rawValue:)) ?? button
            if tweak.shift == true {
                new.caption = tweak.label ?? names(String(localized: "Shift"), tweak.also)
            } else {
                new.caption = tweak.label ?? (sends == button && tweak.also == nil ? nil : names(sends.name, tweak.also))
            }
            if new.caption?.isEmpty == true { new.caption = nil }
            new.latch = tweak.latch ?? false
            new.turbo = tweak.turbo ?? false
            new.second = second(tweak.second)
            return new
        }
        controls = controls.compactMap { old in
            var c = old
            let tweak = custom.layout[c.id] ?? ControlTweak()
            if tweak.hidden, c.id != "action.menu" {   // without the menu there is no way out
                guard editing else { return nil }
                c.hidden = true
            }
            let k = CGFloat(min(max(tweak.scale, 0.5), 2))
            switch c.kind {
            case let .key(name, shape, face):
                if case .button(let button) = name { c.kind = .key(name, shape.scaled(k), cap(button, face)) } else { c.kind = .key(name, shape.scaled(k), face) }
            case .cluster(var cluster):
                cluster.gap *= k
                cluster.keyRadius *= k
                for (i, button) in cluster.keys.enumerated() { cluster.caps[i] = cap(button, cluster.caps[i]) }
                c.kind = .cluster(cluster)
            case let .stick(side, ring, knob): c.kind = .stick(side, ring: ring * k, knob: knob * k)
            case let .action(action, radius):
                c.kind = .action(action, radius: radius * k)
                if action == .lock, let button = custom.lock {
                    c.holds = button
                    c.caption = custom.buttons[button.rawValue]?.label ?? button.name
                }
            case .screen(let size): c.kind = .screen(CGSize(width: size.width * k, height: size.height * k))
            case let .camera(side, size): c.kind = .camera(side, CGSize(width: size.width * k, height: size.height * k))
            }
            if tweak.dx != 0 || tweak.dy != 0 {   // moved: never off the screen
                let half = c.halfSize
                c.center.x = min(max(c.center.x + CGFloat(tweak.dx) * unit, half.width), size.width - half.width)
                c.center.y = min(max(c.center.y + CGFloat(tweak.dy) * unit, half.height), size.height - half.height)
            }
            return c
        }
    }

    /// A big key for each wing where the direction buttons and the right stick are, which nothing in the air needs.
    private mutating func spreadWings() {
        key.flying = true
        for (side, id, x) in [(Side.left, "cluster.dpad", CGFloat(190)), (.right, "stick.right", 194)] {
            var center = CGPoint(x: side == .left ? origin.x + x * unit : size.width - origin.x - x * unit, y: origin.y - 58 * unit)
            if let i = controls.firstIndex(where: { $0.id == id }) { center = controls.remove(at: i).center }
            controls.append(Control(id: "extra.wing.\(side.id)", kind: .key(.wing(side), .circle(48 * unit), KeyCap(label: .symbol("arrow.up.arrow.down"), caption: String(localized: "Wing"))),
                                    center: center, side: side))
        }
    }

    /// Where one more key goes: the place nearest the right thumb's buttons that is on the shell and on nothing else, as an
    /// ExtraKey has it. The middle, or an upright Joy-Con's top, is left to what is shown there. nil when the controls leave no room.
    func freePlace() -> (side: String, x: Double, up: Double)? {
        guard let thumb = controls.last(where: { if case .cluster = $0.kind { return true } else { return false } })?.center else { return nil }
        let half = CGSize(width: Self.extraSize.width * unit / 2, height: Self.extraSize.height * unit / 2)
        let gap = 5 * unit
        var best: (side: String, x: Double, up: Double)?
        var nearest = CGFloat.infinity
        for side in ["left", "right"] {
            for x in stride(from: 0, through: 400, by: 4) {
                for up in stride(from: 0, through: 400, by: 4) {
                    let p = CGPoint(x: side == "left" ? origin.x + CGFloat(x) * unit : size.width - origin.x - CGFloat(x) * unit, y: origin.y - CGFloat(up) * unit)
                    let d = (p.x - thumb.x) * (p.x - thumb.x) + (p.y - thumb.y) * (p.y - thumb.y)
                    guard d < nearest - 0.001, mode.upright ? p.y >= statusCenter.y + 80 + half.height : abs(p.x - size.width / 2) >= 108 + half.width, bodies.contains(where: { $0.holds(p, half: half) }),
                          !controls.contains(where: { !$0.isArea && abs($0.center.x - p.x) < $0.halfSize.width + half.width + gap && abs($0.center.y - p.y) < $0.halfSize.height + half.height + gap })
                    else { continue }
                    nearest = d
                    best = (side, Double(x), Double(up))
                }
            }
        }
        return best
    }

    /// The control a new touch lands on, of any kind: the nearest one in units of size, within its slop; an area only where there
    /// is no other, the smaller one where two lie on each other.
    func control(at p: CGPoint) -> Control? {
        var best: Control?
        var bestScore = CGFloat.infinity
        for c in controls where !c.isArea {
            let s = c.score(p)
            if s <= c.slop, s < bestScore {
                best = c
                bestScore = s
            }
        }
        return best ?? controls.filter { $0.isArea && $0.score(p) <= $0.slop }.min { $0.halfSize.width * $0.halfSize.height < $1.halfSize.width * $1.halfSize.height }
    }

    /// The keys under a finger that may slide from key to key (sticks and actions do not take a sliding finger).
    /// A key already held keeps the finger a little further out, so it does not flicker on its edge.
    func keys(at p: CGPoint, holding: Set<PadKey>) -> Set<PadKey> {
        var best: Control?
        var bestScore = CGFloat.infinity
        for c in controls {
            let held: Bool
            switch c.kind {
            case .key(let b, _, _): held = holding.contains(b)
            case .cluster(let cluster): held = cluster.keys.contains { holding.contains(.button($0)) }
            case .stick, .action, .screen, .camera: continue
            }
            let s = c.score(p)
            if s <= c.slop + (held ? 0.2 : 0), s < bestScore {
                best = c
                bestScore = s
            }
        }
        guard let c = best else { return [] }
        switch c.kind {
        case .key(let b, _, _): return [b]
        case .cluster(let cluster): return cluster.keys(at: p, center: c.center)
        case .stick, .action, .screen, .camera: return []
        }
    }

    func control(for action: PadAction) -> Control? {
        controls.first { c in
            if case .action(let a, _) = c.kind { return a == action }
            return false
        }
    }

    // MARK: Layouts

    private static let arrows: [KeyLabel] = [
        .symbol("arrowtriangle.up.fill"), .symbol("arrowtriangle.right.fill"),
        .symbol("arrowtriangle.down.fill"), .symbol("arrowtriangle.left.fill"),
    ]

    private static func layoutKey(_ mode: PadMode, _ size: CGSize, _ insets: EdgeInsets, _ scale: CGFloat) -> Key {
        Key(base: "\(mode.rawValue) \(Int(size.width))x\(Int(size.height)) \(Int(insets.leading)) \(Int(insets.trailing)) \(Int(insets.bottom)) \(Int(scale * 100))")
    }

    // Where the thumbs are. Held sideways in both hands, a phone's thumbs pivot near its lower outer corners and reach about
    // 250 points in from the side: every control sits within that, sized in points (times the player's Size setting), not
    // stretched across the screen; a wide phone gets a wider gap in the middle instead. The controls used most are lowest
    // and outermost (the left stick, the right one's A B X Y), the next ones inward and a little lower (the direction
    // buttons, the right stick, as on a Pro Controller), the shoulders just above them in the outer column, the small
    // system buttons above the inner ones. No control comes near the top or bottom edge, where the system holds a quick
    // touch for its own gestures, and the shells stay clear of the camera notch or the Dynamic Island, which sit inside the
    // side inset (its last 10 points are only margin).

    private static let shellMargin: CGFloat = 8

    /// The y range controls may use: clear of the top and bottom edges.
    private static func controlBand(_ h: CGFloat, _ insets: EdgeInsets, top extra: CGFloat = 0) -> (top: CGFloat, bottom: CGFloat) {
        (shellMargin + 10 + extra, h - max(insets.bottom, 20) - 16)
    }

    /// Where a shell's outer edge goes: just clear of the notch or the Dynamic Island.
    private static func shellEdge(_ insets: EdgeInsets) -> CGFloat {
        max(max(insets.leading, insets.trailing) - 10, shellMargin)
    }

    /// Points per design unit: the phone's height against the 414 points the layout was drawn for, times the Size setting.
    private static func unit(_ h: CGFloat, _ scale: CGFloat) -> CGFloat {
        min(max(h / 414, 0.85), 1.1) * min(max(scale, 0.7), 1.4)
    }

    /// The phone held sideways in both hands as a Joy-Con pair: the left Joy-Con's shell on the left, the right one's on
    /// the right, the player lights, the status and the menu button in the gap between them. x is measured in from the
    /// outer edge of the controls, y up from the bottom of the control band.
    private static func pair(size: CGSize, insets: EdgeInsets, scale: CGFloat) -> PadLayout {
        let w = size.width, h = size.height
        let edge = shellEdge(insets)
        let band = controlBand(h, insets)
        let rail: CGFloat = 7, pad: CGFloat = 6
        let reach: CGFloat = 256   // design units from the controls' outer edge to the innermost control's inner edge
        // The halves' controls never meet in the middle: on a narrow phone the layout shrinks to keep a 110-point gap
        var u = unit(h, scale)
        u = min(u, ((w - 110) / 2 - edge - pad - rail - 8) / reach, (band.bottom - band.top) / 272)
        let shellW = pad + reach * u + 8 + rail
        let shellH = h - 2 * shellMargin
        let outer = min(shellW * 0.42, shellH * 0.3), inner: CGFloat = 16
        let bodies = [
            BodyPiece(id: "body.left", side: .left, rect: CGRect(x: edge, y: shellMargin, width: shellW, height: shellH),
                      radii: RectangleCornerRadii(topLeading: outer, bottomLeading: outer, bottomTrailing: inner, topTrailing: inner),
                      rail: CGRect(x: edge + shellW - rail, y: shellMargin, width: rail, height: shellH)),
            BodyPiece(id: "body.right", side: .right, rect: CGRect(x: w - edge - shellW, y: shellMargin, width: shellW, height: shellH),
                      radii: RectangleCornerRadii(topLeading: inner, bottomLeading: inner, bottomTrailing: outer, topTrailing: outer),
                      rail: CGRect(x: w - edge - shellW, y: shellMargin, width: rail, height: shellH)),
        ]
        let ox = edge + pad
        func L(_ x: CGFloat, _ up: CGFloat) -> CGPoint { CGPoint(x: ox + x * u, y: band.bottom - up * u) }
        func R(_ x: CGFloat, _ up: CGFloat) -> CGPoint { CGPoint(x: w - ox - x * u, y: band.bottom - up * u) }
        let shoulder = KeyShape.capsule(CGSize(width: 88 * u, height: 40 * u))
        let small = KeyShape.circle(17 * u)
        let controls: [Control] = [
            .makeStick(.left, ring: 56 * u, knob: 30 * u, at: L(74, 96)),
            .makeCluster("dpad", Cluster(keys: StickRule.buttons(.left, .pair), labels: arrows,
                                         gap: 36 * u, keyRadius: 21 * u, comboHalfAngle: 22.5), side: .left, at: L(190, 58)),
            .makeKey(.l, shoulder, .text("L"), at: L(58, 186)),
            .makeKey(.zl, shoulder, .text("ZL"), at: L(58, 236)),
            .makeKey(.minus, small, .symbol("minus"), at: L(190, 148)),
            .makeKey(.capture, .square(30 * u), .symbol("circle.fill"), at: L(190, 196)),
            .makeAction(.lock, radius: 21 * u, side: .left, at: L(148, 238)),

            .makeCluster("face", Cluster(keys: StickRule.buttons(.right, .pair), labels: [.text("X"), .text("A"), .text("B"), .text("Y")],
                                         gap: 42 * u, keyRadius: 25 * u, comboHalfAngle: 10), side: .right, at: R(78, 100)),
            .makeStick(.right, ring: 50 * u, knob: 27 * u, at: R(194, 58)),
            .makeKey(.r, shoulder, .text("R"), at: R(58, 196)),
            .makeKey(.zr, shoulder, .text("ZR"), at: R(58, 246)),
            .makeKey(.plus, small, .symbol("plus"), at: R(194, 148)),
            .makeKey(.home, small, .symbol("house.fill"), at: R(194, 196)),

            .makeAction(.menu, radius: 20, side: .left, at: CGPoint(x: w / 2, y: band.bottom - 30)),
        ]
        let gapW = w - 2 * (edge + shellW)
        return PadLayout(key: layoutKey(.pair, size, insets, scale), mode: .pair, bodies: bodies, controls: controls,
                         statusCenter: CGPoint(x: w / 2, y: h * 0.46), statusWidth: min(gapW - 24, 220),
                         lightsCenter: CGPoint(x: w / 2, y: band.top + 12), size: size, unit: u, origin: CGPoint(x: ox, y: band.bottom))
    }

    /// One Joy-Con held sideways, rail away from the player and stick on the left, as one shell across the screen. The stick
    /// sits at the left thumb, the face buttons at the right one, SL and SR (a sideways Joy-Con's shoulders) above each, the
    /// rest inward. The face buttons keep the upright Joy-Con's names, turned with it (dm/host/pad_jc1.h,
    /// jc1_sideways_buttons): on the left one Right is on top, Down on the right, Left below and Up on the left; on the right
    /// one Y, X, A and B.
    private static func single(_ side: Side, size: CGSize, insets: EdgeInsets, scale: CGFloat) -> PadLayout {
        let w = size.width, h = size.height
        let edge = shellEdge(insets)
        let rail: CGFloat = 8
        let band = controlBand(h, insets, top: rail)
        let shellH = h - 2 * shellMargin
        let outer = min(shellH * 0.4, 160)
        let body = BodyPiece(id: "body", side: side, rect: CGRect(x: edge, y: shellMargin, width: w - 2 * edge, height: shellH),
                             radii: RectangleCornerRadii(topLeading: 18, bottomLeading: outer, bottomTrailing: outer, topTrailing: 18),
                             rail: CGRect(x: edge, y: shellMargin, width: w - 2 * edge, height: rail))
        var u = unit(h, scale)
        u = min(u, (w / 2 - edge - 30) / 276, (band.bottom - band.top) / 250)
        let ox = edge + 8
        func L(_ x: CGFloat, _ up: CGFloat) -> CGPoint { CGPoint(x: ox + x * u, y: band.bottom - up * u) }
        func R(_ x: CGFloat, _ up: CGFloat) -> CGPoint { CGPoint(x: w - ox - x * u, y: band.bottom - up * u) }
        let railKey = KeyShape.capsule(CGSize(width: 124 * u, height: 44 * u))
        let shoulder = KeyShape.capsule(CGSize(width: 76 * u, height: 40 * u))
        let small = KeyShape.circle(17 * u)
        var controls: [Control]
        if side == .left {
            controls = [
                .makeStick(.left, ring: 64 * u, knob: 33 * u, at: L(96, 100)),
                .makeCluster("face", Cluster(keys: StickRule.buttons(.left, .left), labels: arrows,
                                             gap: 50 * u, keyRadius: 29 * u, comboHalfAngle: 10), side: .left, at: R(110, 100)),
                .makeKey(.leftSL, railKey, .text("SL"), at: L(96, 220)),
                .makeKey(.leftSR, railKey, .text("SR"), at: R(110, 220)),
                .makeKey(.l, shoulder, .text("L"), at: L(226, 60)),
                .makeKey(.zl, shoulder, .text("ZL"), at: L(226, 116)),
                .makeKey(.minus, small, .symbol("minus"), at: L(226, 176)),
                .makeKey(.capture, .square(30 * u), .symbol("circle.fill"), at: R(236, 176)),
                .makeAction(.lock, radius: 24 * u, side: .left, at: R(236, 110)),
            ]
        } else {
            controls = [
                .makeStick(.right, ring: 64 * u, knob: 33 * u, at: L(96, 100)),
                .makeCluster("face", Cluster(keys: StickRule.buttons(.right, .right), labels: [.text("Y"), .text("X"), .text("A"), .text("B")],
                                             gap: 50 * u, keyRadius: 29 * u, comboHalfAngle: 10), side: .right, at: R(110, 100)),
                .makeKey(.rightSL, railKey, .text("SL"), at: L(96, 220)),
                .makeKey(.rightSR, railKey, .text("SR"), at: R(110, 220)),
                .makeKey(.r, shoulder, .text("R"), at: R(236, 60)),
                .makeKey(.zr, shoulder, .text("ZR"), at: R(236, 116)),
                .makeKey(.plus, small, .symbol("plus"), at: R(236, 176)),
                .makeKey(.home, small, .symbol("house.fill"), at: L(226, 176)),
                .makeAction(.lock, radius: 24 * u, side: .right, at: L(226, 110)),
            ]
        }
        controls.append(.makeAction(.menu, radius: 20, side: side, at: CGPoint(x: w / 2, y: band.bottom - 30)))
        let mode: PadMode = side == .left ? .left : .right
        return PadLayout(key: layoutKey(mode, size, insets, scale), mode: mode, bodies: [body], controls: controls,
                         statusCenter: CGPoint(x: w / 2, y: h * 0.42), statusWidth: max(min(w - 2 * (ox + 300 * u), 220), 110),
                         lightsCenter: CGPoint(x: w / 2, y: band.top + 12), size: size, unit: u, origin: CGPoint(x: ox, y: band.bottom))
    }

    /// One Joy-Con held upright, the phone standing in one hand: the rail on the side the Joy-Con has it, the stick and the face
    /// buttons one above the other as on the real one (the right one's stick below, the left one's above), within a thumb's reach
    /// from the bottom; the shoulders and SL and SR over them, and the status at the top. `x` counts from the middle, away from
    /// the rail.
    private static func standing(_ side: Side, size: CGSize, insets: EdgeInsets, scale: CGFloat) -> PadLayout {
        let w = size.width, h = size.height
        let edge = shellMargin, rail: CGFloat = 8
        let shellTop = max(insets.top - 10, shellMargin)   // clear of the notch or the Dynamic Island
        let shell = CGRect(x: edge, y: shellTop, width: w - 2 * edge, height: h - shellTop - shellMargin)
        let outer = min(shell.width * 0.3, 130), inner: CGFloat = 40
        let right = side == .right
        let body = BodyPiece(id: "body", side: side, rect: shell,
                             radii: right ? RectangleCornerRadii(topLeading: 18, bottomLeading: inner, bottomTrailing: outer, topTrailing: outer)
                                          : RectangleCornerRadii(topLeading: outer, bottomLeading: outer, bottomTrailing: inner, topTrailing: 18),
                             rail: CGRect(x: right ? shell.minX : shell.maxX - rail, y: shell.minY, width: rail, height: shell.height))
        let top = shellTop + 10, bottom = h - max(insets.bottom, 20) - 16
        let u = min(unit(w, scale), (shell.width - rail - 16) / 352, (bottom - top) / 748)
        let away: CGFloat = right ? 1 : -1
        let middle = w / 2 + away * rail / 2
        func P(_ x: CGFloat, _ up: CGFloat) -> CGPoint { CGPoint(x: middle + away * x * u, y: bottom - up * u) }
        let shoulder = KeyShape.capsule(CGSize(width: 150 * u, height: 46 * u))
        let railKey = KeyShape.capsule(CGSize(width: 96 * u, height: 38 * u))
        let small = KeyShape.circle(17 * u)
        let mode: PadMode = right ? .rightUp : .leftUp
        func face(_ labels: [KeyLabel]) -> Cluster { Cluster(keys: StickRule.buttons(side, mode), labels: labels, gap: 50 * u, keyRadius: 29 * u, comboHalfAngle: 10) }
        var controls: [Control]
        if right {
            controls = [
                .makeStick(.right, ring: 64 * u, knob: 33 * u, at: P(0, 138)),
                .makeCluster("face", face([.text("X"), .text("A"), .text("B"), .text("Y")]), side: .right, at: P(0, 302)),
                .makeKey(.r, shoulder, .text("R"), at: P(-84, 418)),
                .makeKey(.zr, shoulder, .text("ZR"), at: P(84, 418)),
                .makeKey(.rightSL, railKey, .text("SL"), at: P(-110, 474)),
                .makeKey(.rightSR, railKey, .text("SR"), at: P(110, 474)),
                .makeKey(.plus, small, .symbol("plus"), at: P(0, 474)),
                .makeKey(.home, small, .symbol("house.fill"), at: P(130, 26)),
            ]
        } else {
            controls = [
                .makeStick(.left, ring: 64 * u, knob: 33 * u, at: P(0, 317)),
                .makeCluster("face", face(arrows), side: .left, at: P(0, 153)),
                .makeKey(.l, shoulder, .text("L"), at: P(-84, 418)),
                .makeKey(.zl, shoulder, .text("ZL"), at: P(84, 418)),
                .makeKey(.leftSL, railKey, .text("SL"), at: P(-110, 474)),
                .makeKey(.leftSR, railKey, .text("SR"), at: P(110, 474)),
                .makeKey(.minus, small, .symbol("minus"), at: P(0, 474)),
                .makeKey(.capture, .square(30 * u), .symbol("circle.fill"), at: P(130, 26)),
            ]
        }
        controls.append(.makeAction(.lock, radius: 24 * u, side: side, at: P(-130, 26)))
        controls.append(.makeAction(.menu, radius: 20, side: side, at: P(0, 26)))
        return PadLayout(key: layoutKey(mode, size, insets, scale), mode: mode, bodies: [body], controls: controls,
                         statusCenter: CGPoint(x: middle, y: (top + 24 + bottom - 505 * u) / 2), statusWidth: min(w - 80, 260),
                         lightsCenter: CGPoint(x: middle, y: top + 12), size: size, unit: u, origin: CGPoint(x: edge + 8, y: bottom))
    }
}

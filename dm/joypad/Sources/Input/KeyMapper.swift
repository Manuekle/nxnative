import CoreGraphics
import Foundation

/// From the keys the fingers hold to what the game gets: a key may send another button or several, stay held after a tap, beat
/// (turbo), shake, or give the others a second function while it is held (shift).
/// Plain Foundation, as Profiles.swift; the Android app's KeyMapper.kt is held to the same results.
struct KeyMapper {
    struct Output: Equatable {
        /// The keys to draw pressed: the held ones and the ones a tap left held.
        var shown: Set<PadKey> = []
        var buttons: Set<PadButton> = []
        /// The buttons as held, whatever the turbo's beat lets go of now.
        var held: Set<PadButton> = []
        var shake = false
        /// A turbo key is down: what it presses changes with the time, so map again soon.
        var beats = false
        /// A shift key is down.
        var shifted = false
    }

    /// A turbo key is down this long, then up as long: ten presses a second, each longer than a frame of a 30 fps game.
    static let halfBeat = 0.05

    private var rules: [PadKey: Rule] = [:]
    private var held: Set<PadKey> = []
    private var latched: Set<PadKey> = []
    /// When the turbo keys down now started to beat, all together: a press is a press at once.
    private var beatFrom: Double?

    private struct Rule: Equatable {
        var sends: Set<PadButton> = []
        var shake = false
        var latch = false
        var turbo = false
        var shift = false
        /// What it sends while a shift key is held; nil for the same.
        var second: Set<PadButton>?
    }

    /// The rules of a mode; keys that were left held let go when they change.
    mutating func configure(_ custom: PadCustom, mode: PadMode) {
        var new: [PadKey: Rule] = [:]
        for (name, tweak) in custom.buttons {
            guard let button = PadButton(rawValue: name) else { continue }
            let sends = tweak.sends.flatMap(PadButton.init(rawValue:)).flatMap { mode.has($0) ? $0 : nil } ?? button
            let shift = tweak.shift ?? false
            let rule = Rule(sends: Self.with(tweak.also, shift ? nil : sends, mode), latch: tweak.latch ?? false, turbo: tweak.turbo ?? false,
                            shift: shift, second: Self.second(tweak.second, mode))
            if rule != Rule(sends: [button]) { new[.button(button)] = rule }
        }
        for extra in custom.extras {
            let shift = extra.shift ?? false
            let sends = shift ? nil : extra.sends.flatMap(PadButton.init(rawValue:)).flatMap { mode.has($0) ? $0 : nil }
            new[.extra(extra.id)] = Rule(sends: Self.with(extra.also, sends, mode), shake: !shift && extra.shake == true, latch: extra.latch ?? false,
                                         turbo: extra.turbo ?? false, shift: shift, second: Self.second(extra.second, mode))
        }
        guard new != rules else { return }
        rules = new
        release()
    }

    private static func with(_ also: [String]?, _ first: PadButton?, _ mode: PadMode) -> Set<PadButton> {
        Set((also ?? []).compactMap(PadButton.init(rawValue:)).filter(mode.has) + (first.map { [$0] } ?? []))
    }

    private static func second(_ name: String?, _ mode: PadMode) -> Set<PadButton>? {
        guard let name else { return nil }
        if name == SecondFunction.nothing { return [] }
        return PadButton(rawValue: name).flatMap { mode.has($0) ? [$0] : nil }
    }

    mutating func release() {
        held = []
        latched = []
        beatFrom = nil
    }

    /// `time` in seconds, on any clock that only goes forward.
    mutating func map(_ keys: Set<PadKey>, time: Double) -> Output {
        for key in keys.subtracting(held) where rules[key]?.latch == true {
            if latched.contains(key) { latched.remove(key) } else { latched.insert(key) }
        }
        held = keys
        var out = Output()
        var beating: Set<PadButton> = []
        out.shown = keys.union(latched).filter { rules[$0]?.latch != true || latched.contains($0) }   // not the tap that lets one go
        out.shifted = out.shown.contains { rules[$0]?.shift == true }
        for key in out.shown {
            guard let rule = rules[key] else {
                if case .button(let button) = key { out.buttons.insert(button) }
                continue
            }
            let second = out.shifted && !rule.shift ? rule.second : nil
            if rule.shake, second == nil { out.shake = true }
            if rule.turbo { beating.formUnion(second ?? rule.sends) } else { out.buttons.formUnion(second ?? rule.sends) }
        }
        out.held = out.buttons.union(beating)
        out.beats = !beating.isEmpty
        guard out.beats else {
            beatFrom = nil
            return out
        }
        let from = beatFrom ?? time
        beatFrom = from
        if Int(((time - from) / Self.halfBeat).rounded(.down)) % 2 == 0 { out.buttons = out.held }
        return out
    }
}

extension StickRule {
    /// A stick this far out is tilted all the way.
    static let fullTilt = 0.95

    /// What the game gets for a tilt (y up): the stick, and the buttons it holds.
    func apply(_ v: CGVector, mode: PadMode) -> (stick: CGVector, buttons: Set<PadButton>) {
        var stick = v
        var buttons: Set<PadButton> = []
        func press(_ name: String?) {
            if let button = name.flatMap(PadButton.init(rawValue:)), mode.has(button) { buttons.insert(button) }
        }
        let upright = abs(v.dy) > abs(v.dx)
        if four { if upright { stick.dx = 0 } else { stick.dy = 0 } }
        let reach = CGFloat(min(max(self.reach, 0.2), 0.9))
        let way = stick
        if way.dy > reach { press(up) }
        if way.dy < -reach { press(down) }
        if way.dx < -reach { press(left) }
        if way.dx > reach { press(right) }
        if hypot(v.dx, v.dy) > CGFloat(Self.fullTilt) { press(full) }
        if up != nil { stick.dy = min(stick.dy, 0) }
        if down != nil { stick.dy = max(stick.dy, 0) }
        if left != nil { stick.dx = max(stick.dx, 0) }
        if right != nil { stick.dx = min(stick.dx, 0) }
        if axis == .x { stick.dy = 0 }
        if axis == .y { stick.dx = 0 }
        return (stick, buttons)
    }
}

// Writes dm/joypad/profiles/vectors.json: what the iPhone app's layout, profiles, key mapping, rumble mixing, stick turning
// and wire format give for fixed inputs. The Android app's unit tests (dm/joypad-android, ParityTest.kt) hold the Kotlin
// code to the same numbers, so the two apps stay one controller. Run dm/joypad/tools/vectors.sh after a change to any of them.
import CoreGraphics
import Foundation
import SwiftUI

typealias Json = [String: Any]

func r(_ v: CGFloat) -> Double { (Double(v) * 1000).rounded() / 1000 }
func r(_ v: Double) -> Double { (v * 1_000_000).rounded() / 1_000_000 }

func name(_ key: PadKey) -> String {
    switch key {
    case .button(let b): return b.rawValue
    case .extra(let id): return "extra." + id
    }
}

func describe(_ c: Control) -> Json {
    var out: Json = ["id": c.id, "x": r(c.center.x), "y": r(c.center.y), "w": r(c.halfSize.width), "h": r(c.halfSize.height), "hidden": c.hidden, "caption": c.caption ?? ""]
    func cap(_ k: KeyCap) -> Json { ["caption": k.caption ?? "", "latch": k.latch, "turbo": k.turbo, "second": k.second ?? ""] }
    switch c.kind {
    case .key(let key, _, let face):
        out["keys"] = [name(key)]
        out["caps"] = [cap(face)]
    case .cluster(let cluster):
        out["keys"] = cluster.keys.map(\.rawValue)
        out["caps"] = cluster.caps.map(cap)
    default: break
    }
    return out
}

let builtIn = BuiltInProfile.load(try! Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1])))
var out: Json = ["about": "Written by dm/joypad/tools/vectors.sh from the iPhone app's code; checked by the Android app's ParityTest.kt."]

// Layouts: an iPhone SE, 17 and Pro Max, and a wide Android phone; every mode; plain, with each game's profile, and changed by a player
let screens: [(CGFloat, CGFloat, EdgeInsets)] = [(667, 375, EdgeInsets()), (874, 402, EdgeInsets(top: 0, leading: 62, bottom: 20, trailing: 62)),
                                                 (956, 440, EdgeInsets(top: 0, leading: 62, bottom: 20, trailing: 62)), (915, 412, EdgeInsets(top: 0, leading: 32, bottom: 24, trailing: 0))]
// The same phones standing up, for one Joy-Con held upright
let standing: [(CGFloat, CGFloat, EdgeInsets)] = [(375, 667, EdgeInsets()), (402, 874, EdgeInsets(top: 62, leading: 0, bottom: 34, trailing: 0)),
                                                  (440, 956, EdgeInsets(top: 62, leading: 0, bottom: 34, trailing: 0)), (412, 915, EdgeInsets(top: 32, leading: 0, bottom: 24, trailing: 0))]
var player = GameProfile()
player.layout["pair"] = ["cluster.face": ControlTweak(dx: -20, dy: 10, scale: 1.2), "key.capture": ControlTweak(hidden: true),
                         "stick.left": ControlTweak(dx: -900, dy: 900, scale: 0.8), "action.menu": ControlTweak(hidden: true)]
player.buttons["pair"] = ["a": ButtonTweak(sends: "b"), "l": ButtonTweak(label: "Map"), "zr": ButtonTweak(latch: true)]
player.layout["right"] = ["key.rightSR": ControlTweak(dx: 0, dy: 12, scale: 1.1), "extra.auto": ControlTweak(dx: 30, dy: 0, scale: 1.3)]
player.buttons["pair"]!["x"] = ButtonTweak(turbo: true, also: ["y", "leftSL"])
player.extras["right"] = [ExtraKey(id: "auto", sends: "a", latch: true, turbo: true, side: "right", x: 236, up: 220),
                          ExtraKey(id: "both", sends: "rightSL", also: ["rightSR", "l"], side: "left", x: 200, up: 100)]
player.touchScreen = ["pair": true, "left": true]
player.layout["pair"]!["touchscreen"] = ControlTweak(dx: 12, dy: -30, scale: 0.9)
player.gyro = ["pair": GyroStick(style: .aim, right: true, sensitivity: 1.5, flipY: true, hold: "zl"), "right": GyroStick()]
player.buttons["pair"]!["minus"] = ButtonTweak(also: ["zl"], shift: true)
player.buttons["pair"]!["b"] = ButtonTweak(second: "plus")
player.buttons["pair"]!["y"] = ButtonTweak(label: "Hop", turbo: true, second: "none")
player.buttons["left"] = ["zl": ButtonTweak(latch: true, shift: true), "l": ButtonTweak(second: "zr")]
player.extras["right"]!.append(ExtraKey(id: "fn", shift: true, side: "left", x: 150, up: 60))
player.extras["right"]![0].second = "b"
player.sticks = ["pair": ["left": StickRule(up: "a", full: "b", reach: 0.6, keep: true), "right": StickRule(axis: .x)], "right": ["right": StickRule(left: "zr", four: true)]]
player.camera = ["pair": CameraArea(sensitivity: 1.6, flipY: true), "right": CameraArea()]
player.layout["pair"]!["camera"] = ControlTweak(dx: 70, dy: 6, scale: 0.8)
player.lock = ["right": "a", "left": "", "rightUp": "zr"]
player.layout["rightUp"] = ["cluster.face": ControlTweak(dx: 10, dy: -8, scale: 1.1), "key.home": ControlTweak(hidden: true)]
player.buttons["rightUp"] = ["a": ButtonTweak(sends: "b")]
player.extras["leftUp"] = [ExtraKey(id: "up", sends: "l", side: "right", x: 40, up: 230)]
player.touchScreen["leftUp"] = true
player.camera["rightUp"] = CameraArea()
player.use = .custom
player.scale = 1.15
player.deadzone = 0.2
player.steady = 0.3
var layouts: [Json] = [], flights: [Json] = []
for i in screens.indices {
    for mode in PadMode.allCases {
        let (w, h, insets) = (mode.upright ? standing : screens)[i]
        for (label, game, mine) in [("plain", nil, nil), ("mk8", "0100152000022000", nil), ("mk8 mine", "0100152000022000", player)] as [(String, String?, GameProfile?)] {
            let s = PadSettings.resolve(general: PadSettings(), builtIn: game.flatMap { BuiltInProfile.named($0, in: builtIn) }, player: mine)
            for editing in [false, true] where !editing || label == "mk8 mine" {
                let layout = PadLayout.make(mode: mode, size: CGSize(width: w, height: h), insets: insets,
                                            scale: CGFloat(s.scale), switcher: label == "plain", custom: s.custom(mode), editing: editing)
                var hits: [Json] = []
                for px in stride(from: CGFloat(20), to: w, by: 47) {
                    for py in stride(from: CGFloat(15), to: h, by: 41) {
                        let p = CGPoint(x: px, y: py)
                        let keys = layout.keys(at: p, holding: []).map(name).sorted()
                        let c = layout.control(at: p)?.id ?? ""
                        if !keys.isEmpty || !c.isEmpty { hits.append(["x": r(px), "y": r(py), "keys": keys, "control": c]) }
                    }
                }
                layouts.append(["profile": label, "mode": mode.rawValue, "editing": editing, "width": r(w), "height": r(h), "top": r(insets.top), "leading": r(insets.leading),
                                "trailing": r(insets.trailing), "bottom": r(insets.bottom), "unit": r(layout.unit), "status": [r(layout.statusCenter.x), r(layout.statusCenter.y), r(layout.statusWidth)],
                                "lights": [r(layout.lightsCenter.x), r(layout.lightsCenter.y)],
                                "bodies": layout.bodies.map { [r($0.rect.minX), r($0.rect.minY), r($0.rect.width), r($0.rect.height), r($0.rail.minX), r($0.rail.width),
                                                               r($0.radii.topLeading), r($0.radii.bottomLeading), r($0.radii.bottomTrailing), r($0.radii.topTrailing)] },
                                "free": layout.freePlace().map { [$0.side == "left" ? 0 : 1, $0.x, $0.up] } ?? [],
                                "controls": layout.controls.map(describe), "hits": hits])
            }
        }
    }
}
// With the wings' key on it, on the ground and in the air
for i in screens.indices {
    let s = PadSettings.resolve(general: PadSettings(), builtIn: BuiltInProfile.named("0100965017338000", in: builtIn), player: nil)
    for flying in [false, true] {
        let (w, h, insets) = screens[i]
        let layout = PadLayout.make(mode: .pair, size: CGSize(width: w, height: h), insets: insets, flying: flying, custom: s.custom(.pair))
        flights.append(["width": r(w), "height": r(h), "top": r(insets.top), "leading": r(insets.leading), "trailing": r(insets.trailing), "bottom": r(insets.bottom),
                        "flying": flying, "controls": layout.controls.map(describe)])
    }
}
out["layouts"] = layouts
out["flights"] = flights
out["player"] = try! JSONSerialization.jsonObject(with: JSONEncoder().encode(player))

// Profiles
out["resolved"] = builtIn.map { g -> Json in
    let s = PadSettings.resolve(general: PadSettings(), builtIn: g, player: nil)
    return ["id": g.id, "wings": PadMode.allCases.filter { s.custom($0).wings }.map(\.rawValue), "mode": s.mode.rawValue, "steady": s.tuning.steady, "hits": s.tuning.hits, "players": g.players ?? 0, "oneHand": s.oneHand]
}
// Their tips and labels in the phone's language
out["spanish"] = BuiltInProfile.load(try! Data(contentsOf: URL(fileURLWithPath: CommandLine.arguments[1])), language: "es").map { g -> Json in
    ["id": g.id, "tip": g.tip ?? "", "labels": g.labels ?? [:], "extras": (g.extras ?? [:]).mapValues { $0.map { $0.label ?? "" } }]
}
// Which controller a game is played with
var picks: [Json] = []
for use in [nil, .standard, .game, .custom] as [ProfileUse?] {
    for plain in [false, true] {
        for known in [true, false] {
            for changed in [false, true] {
                var p = GameProfile()
                p.use = use
                p.plain = plain ? true : nil
                p.mode = .left
                if changed {
                    p.scale = 1.1
                    p.buttons["pair"] = ["a": ButtonTweak(label: "Mine")]
                    p.lock["pair"] = "b"
                }
                let g = known ? BuiltInProfile.named("0100152000022000", in: builtIn) : nil
                let s = PadSettings.resolve(general: PadSettings(), builtIn: g, player: p), c = s.custom(.pair)
                picks.append(["use": use?.rawValue ?? "", "plain": plain, "known": known, "changed": changed, "own": p.hasOwn, "is": ProfileUse.of(p, g).rawValue,
                              "mode": s.mode.rawValue, "scale": s.scale, "a": c.buttons["a"]?.label ?? "", "b": c.buttons["b"]?.label ?? "", "lock": c.lock?.rawValue ?? ""])
            }
        }
    }
}
out["picks"] = picks
// A controller changed when Mario Kart's profile still had its Auto key
var old = GameProfile()
let auto = ExtraKey(id: "auto", sends: "x", label: "Auto", latch: true, side: "left", x: 226, up: 110)
old.extras = ["right": [auto, ExtraKey(id: "key1", sends: "zr", side: "left", x: 100, up: 60)], "left": [auto], "pair": []]
old.layout = ["right": ["extra.auto": ControlTweak(scale: 1.2), "key.r": ControlTweak(scale: 1.1)], "left": ["extra.auto": ControlTweak(scale: 1.2)]]
out["upToDate"] = ["extras": old.upToDate.extras.mapValues { $0.map(\.id) }, "layout": old.upToDate.layout.mapValues { $0.keys.sorted() }] as Json
out["following"] = [UInt32(0), 0x1f, 0x7, 0x3, 0x6, 0x1a, 0x3f, 0x8, 0x10, 0x20, 0x2].flatMap { styles in
    PadMode.allCases.flatMap { mode in
        [GameInfo.Hold.unknown, .upright, .sideways].map { hold -> Json in
            ["styles": Int(styles), "hold": Int(hold.rawValue), "preferred": mode.rawValue, "mode": PadMode.following(mode, styles: styles, hold: hold).rawValue,
             "oneHand": PadMode.following(mode, styles: styles, hold: hold, oneHand: true).rawValue, "played": mode.played(styles).rawValue]
        }
    }
}

out["pairOnly"] = (0..<64).filter { PadMode.pairOnly(UInt32($0)) }

// Key mapping: a script of pressed sets on Mario Kart's sideways Joy-Con and on the player's pair
// (`gap` seconds from one step to the next: the turbo keys beat meanwhile). "lock" among the keys: the lock key was tapped just before
func script(_ mode: PadMode, _ mine: GameProfile?, gap: Double = 0.03, _ steps: [[String]]) -> Json {
    let s = PadSettings.resolve(general: PadSettings(), builtIn: BuiltInProfile.named("0100152000022000", in: builtIn), player: mine)
    var custom = s.custom(mode)
    custom.extras.append(ExtraKey(id: "s", shake: true, side: "left", x: 0, up: 0))
    var m = KeyMapper()
    m.configure(custom, mode: mode)
    return ["mode": mode.rawValue, "mine": mine != nil, "steps": steps.enumerated().map { i, keys -> Json in
        let time = 100 + gap * Double(i)
        if keys.contains("lock") { m.lock(custom.lock.map { .button($0) }) }
        let o = m.map(Set(keys.filter { $0 != "lock" }.map { $0.hasPrefix("extra.") ? PadKey.extra(String($0.dropFirst(6))) : .button(PadButton(rawValue: $0)!) }), time: time)
        return ["keys": keys, "time": time, "shown": o.shown.map(name).sorted(), "buttons": o.buttons.map(\.rawValue).sorted(),
                "held": o.held.map(\.rawValue).sorted(), "beats": o.beats, "shake": o.shake, "shifted": o.shifted,
                "locked": o.locked.map(name).sorted(), "arming": m.arming]
    }]
}
out["mapping"] = [script(.right, nil, [["x"], [], ["lock"], ["rightSR"], ["rightSR", "a"], [], ["x"], ["x"], ["x"], [], ["extra.s"], ["lock"], ["lock"], []]),
                  script(.left, nil, [["down"], ["down", "lock"], [], ["lock", "leftSR"], []]),
                  script(.pair, player, [["lock"], ["y"], [], ["lock"], ["a", "l"], ["a", "l", "lock"], [], ["a"], [], [], ["lock"], ["lock"], ["lock"], ["a"]]),
                  script(.right, player, [["lock"], [], ["a"], [], ["a"], []]),
                  script(.pair, player, gap: 0.21, [["zr"], [], ["zr"], [], ["zr"], ["lock"], [], ["zr"], [], ["lock"], ["zr"], [], ["zr"], [], ["zr"], []]),
                  script(.pair, player, [["zr"], [], ["zr"], [], [], [], [], ["zr"], []]),
                  script(.pair, player, [["a"], ["a", "b"], ["zr"], [], ["l", "zr"], ["l"], []]),
                  script(.pair, player, [["x"], ["x"], ["x", "b"], ["x"], ["x", "y"], ["x"], [], ["x"], ["x"]]),
                  script(.right, player, [["extra.auto"], [], [], [], ["extra.both"], [], ["extra.auto"], [], ["extra.both"]]),
                  script(.pair, player, [["b"], ["b", "minus"], ["minus"], ["minus", "y"], ["minus", "y", "a"], ["y"], []]),
                  script(.left, player, gap: 0.21, [["zl"], [], ["l"], ["l", "zl"], ["l"], []]),
                  script(.right, player, [["extra.fn"], ["extra.fn", "extra.auto"], ["extra.auto"], [], ["extra.s", "extra.fn"], []])]

// What a stick does besides tilting: every way and how far, y up
var tilts: [CGVector] = [.zero]
for degrees in stride(from: 0.0, to: 360, by: 20) {
    let a = degrees * Double.pi / 180
    for far in [0.15, 0.5, 0.97] { tilts.append(CGVector(dx: far * cos(a), dy: far * sin(a))) }
}
let rules: [(StickRule, PadMode)] = [(StickRule(), .pair), (StickRule(axis: .x), .pair), (StickRule(axis: .y, full: "ls"), .left), (StickRule(up: "zr"), .right),
                                     (StickRule(up: "up", down: "down", left: "left", right: "right"), .pair),
                                     (StickRule(up: "x", down: "b", left: "y", right: "a", full: "zr", four: true, reach: 0.7), .right),
                                     (StickRule(left: "a", four: true, reach: 0.05), .left), (StickRule(up: "a", full: "zl"), .leftUp)]
out["stickRules"] = rules.map { rule, mode -> Json in
    ["rule": try! JSONSerialization.jsonObject(with: JSONEncoder().encode(rule)), "mode": mode.rawValue, "out": tilts.map { v -> Json in
        let (stick, buttons) = rule.apply(v, mode: mode)
        return ["x": r(Double(stick.dx)), "y": r(Double(stick.dy)), "buttons": buttons.map(\.rawValue).sorted()]
    }]
}
out["tilts"] = tilts.map { [Double($0.dx), Double($0.dy)] }

// Rumble: a rise, an engine, bumps on it, frames that come apart, silence
var frames: [(Double, Vibration, Vibration)] = []
var t = 0.0
func buzz(_ seconds: Double, step: Double = 0.015, _ f: (Double) -> (Float, Float, Float, Float)) {
    let start = t
    while t < start + seconds {
        let (al, fl, ah, fh) = f(t - start)
        frames.append((t, Vibration(ampLow: al, freqLow: fl, ampHigh: ah, freqHigh: fh), Vibration(ampLow: al * 0.5, freqLow: 90, ampHigh: ah * 1.5, freqHigh: 640)))
        t += step
    }
}
buzz(0.6) { _ in (0.3, 60, 0, 320) }
buzz(0.09) { _ in (0.8, 160, 0.6, 500) }
buzz(0.6) { _ in (0.3, 60, 0.05, 320) }
buzz(0.5, step: 0.1) { _ in (0.4, 120, 0.1, 320) }
buzz(0.06) { _ in (0, 160, 0, 320) }
buzz(0.1) { x in (Float(x) * 4, 200, .nan, 0) }
out["rumble"] = [(PadMode.pair, 1.0, 1.0, 1.0), (.left, 0.45, 1.0, 0.8), (.right, 0.0, 0.5, 1.0)].map { mode, steady, hits, strength -> Json in
    var m = RumbleMixer()
    m.tuning = RumbleTuning(steady: steady, hits: hits)
    m.strength = strength
    return ["mode": mode.rawValue, "steady": steady, "hits": hits, "strength": strength, "out": frames.map { f -> [Double] in
        let o = m.mix([f.1, f.2], mode: mode, time: f.0)
        return [r(o.low), r(o.high), r(o.lowSharpness), r(o.highSharpness), r(o.hit), r(o.hitSharpness)]
    }]
}
func finite(_ v: Float) -> Double { v.isFinite ? Double(v) : -1 }   // -1: not a number
out["rumbleFrames"] = frames.map { [r($0.0)] + [$0.1, $0.2].flatMap { [finite($0.ampLow), finite($0.freqLow), finite($0.ampHigh), finite($0.freqHigh)] } }

// Shake and motion frames
out["shake"] = stride(from: 0.0, to: 0.6, by: 0.01).map { x -> [Double] in
    var s = Shaker()
    s.set(true, time: 0)
    if x >= 0.2 { s.set(false, time: 0.2) }
    let o = s.offset(time: x)
    return [r(x), r(Double(o.acc)), r(Double(o.rot))]
}
out["motion"] = PadMode.allCases.flatMap { mode in
    (0..<4).map { rotation -> Json in
        let v = MotionFrame.pictureToJoyCon(MotionFrame.phoneToPicture(SIMD3(1, 2, 3), rotation: rotation), mode)
        return ["mode": mode.rawValue, "rotation": rotation, "out": [Double(v.x), Double(v.y), Double(v.z)]]
    }
}

// The phone as wings: held leaning back, then turned, leaned, lifted and dropped, with the keys pressed together, alone and one after the other
var wings = Wings()
var air: [[Double]] = []
for step in 0..<400 {
    let time = 50 + Double(step) / 100
    let turn = step < 100 ? 0 : 0.5 * sin(Double(step - 100) / 60), back = 1.0 + (step < 200 ? 0 : 0.4 * sin(Double(step - 200) / 40))
    let gravity = SIMD3<Float>(Float(sin(back) * sin(turn)), Float(-sin(back) * cos(turn)), Float(-cos(back)))
    let push = Float(step < 60 ? 0.8 * sin(Double(step) / 60 * 4 * .pi) : 0)
    let keys = (step >= 120 && step < 125 || step >= 220 && step < 300, step >= 123 && step < 126 || step >= 243 && step < 260)
    wings.set(left: keys.0, right: keys.1, time: time)
    let o = wings.next(acc: gravity + gravity * push, gravity: gravity, time: time)
    air.append(([gravity.x, gravity.y, gravity.z, push].map(Double.init) + [keys.0 ? 1 : 0, keys.1 ? 1 : 0] + [o.acc.x, o.acc.y, o.acc.z, o.rot.x, o.rot.y, o.rot.z].map(Double.init)).map { r($0) })
}
out["wings"] = air

// The phone as a stick: held level, turned both ways, leaning back, flat and past upside down; still and sweeping
let gravities: [SIMD3<Float>] = [SIMD3(0, -1, 0), SIMD3(0.5, -0.8, -0.2), SIMD3(-0.2, -0.6, -0.7), SIMD3(0.04, -0.9, -0.4), SIMD3(0.1, -0.1, -0.99), SIMD3(-0.3, 0.9, 0.1)]
let rates: [SIMD3<Float>] = [SIMD3(0, 0, 0), SIMD3(0.5, -1.2, 0.3), SIMD3(-4, 6, 1), SIMD3(0.02, 0.05, -2)]
let gyros: [(GyroStick, Double)] = [(GyroStick(), 0), (GyroStick(sensitivity: 2.5, flipX: true), 20), (GyroStick(sensitivity: 0.5), -170),
                                   (GyroStick(style: .aim), 0), (GyroStick(style: .aim, sensitivity: 3, flipY: true), 0)]
out["gyro"] = gyros.map { rule, center -> Json in
    ["rule": try! JSONSerialization.jsonObject(with: JSONEncoder().encode(rule)), "center": center, "out": gravities.flatMap { g in
        rates.map { w -> [Double] in
            let v = GyroMath.tilt(rule, gravity: g, rate: w, center: center)
            let sum = GyroMath.add(v, CGVector(dx: 0.6, dy: -0.7))
            return [r(Double(v.dx)), r(Double(v.dy)), r(Double(sum.dx)), r(Double(sum.dy))]
        }
    }]
}
out["gyroIn"] = ["gravity": gravities.map { [Double($0.x), Double($0.y), Double($0.z)] }, "rate": rates.map { [Double($0.x), Double($0.y), Double($0.z)] }]
let points = [TouchPoint(id: 0, x: 0.5, y: 0.25), TouchPoint(id: 3, x: -0.1, y: 1.2), TouchPoint(id: 9, x: 0.123, y: 0.999)]

// Wire and pairing
func hex(_ d: Data) -> String { d.map { String(format: "%02x", $0) }.joined() }
let nonce = Data(0..<16), hostNonce = Data(16..<32), challenge = Data(32..<48)
let host: UInt64 = 0x0102_0304_0506_0708, client: UInt64 = 0x1122_3344_5566_7788
let secret = Data("123456".utf8)
let key = PairCrypto.key(secret: secret, host: host, client: client, phoneNonce: nonce, hostNonce: hostNonce)
let auth = PairCrypto.helloAuth(key: key, host: host, client: client, challenge: challenge, sides: 3)
var snap = PadSnapshot()
snap.leftButtons = 0x1234
snap.rightButtons = 0x0800_0001
snap.leftStick = StickValue(CGVector(dx: 0.5, dy: -1))
snap.rightStick = StickValue(CGVector(dx: -0.25, dy: 2))
snap.extras = 2
let samples = [MotionSample(timeNs: 900_000, acc: SIMD3(0, 0.5, -1), rot: SIMD3(1, -2, 3))]
out["wire"] = [
    "key": hex(key), "proof": hex(PairCrypto.proof(secret: secret, host: host, client: client, nonce: nonce)),
    "confirm": hex(PairCrypto.confirm(key: key, host: host, client: client)), "auth": hex(auth),
    "hello": hex(Wire.hello(seq: 7, clientID: client, sides: 3, features: [.motion, .rumble], name: "Phone é", auth: auth)),
    "pair": hex(Wire.pair(seq: 8, clientID: client, method: .code, nonce: nonce, proof: PairCrypto.proof(secret: secret, host: host, client: client, nonce: nonce), name: "Phone")),
    "input": hex(Wire.input(seq: 9, nowNs: 1_000_000, sides: 3, snapshot: snap, motion: samples)),
    "touch": hex(Wire.touch(seq: 12, points)), "lifted": hex(Wire.touch(seq: 13, [])),
    "ping": hex(Wire.ping(seq: 10, nowNs: 123_456_789)), "bye": hex(Wire.bye(seq: 11)),
] as Json
out["sticks"] = PadMode.allCases.map { mode -> Json in
    let s = PadSnapshot(buttons: [.a, .leftSL, .home, .zl], leftStick: CGVector(dx: 0.5, dy: 0.25), rightStick: CGVector(dx: -0.75, dy: 1), mode: mode)
    return ["mode": mode.rawValue, "left": [Int(s.leftStick.x), Int(s.leftStick.y)], "right": [Int(s.rightStick.x), Int(s.rightStick.y)],
            "leftButtons": Int(s.leftButtons), "rightButtons": Int(s.rightButtons), "extras": Int(s.extras)]
}

// One Joy-Con that stands for a pair: each of its keys, and its stick
out["asPair"] = PadMode.allCases.filter { $0.side != nil }.flatMap { mode in
    PadButton.allCases.filter(mode.has).map { button -> Json in
        let s = PadSnapshot(asPair: [button], stick: CGVector(dx: 0.5, dy: -0.25), mode: mode)
        return ["mode": mode.rawValue, "button": button.rawValue, "left": [Int(s.leftStick.x), Int(s.leftStick.y)], "right": [Int(s.rightStick.x), Int(s.rightStick.y)],
                "leftButtons": Int(s.leftButtons), "rightButtons": Int(s.rightButtons), "extras": Int(s.extras)]
    }
}

let data = try! JSONSerialization.data(withJSONObject: out, options: [.sortedKeys])
try! (String(decoding: data, as: UTF8.self) + "\n").write(toFile: CommandLine.arguments[2], atomically: true, encoding: .utf8)
print("\(CommandLine.arguments[2]): \(layouts.count) layouts, \(data.count / 1024) KB")

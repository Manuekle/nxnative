import Foundation

/// Turns the game's HD Rumble into what a phone can play: a low and a high buzz, and taps for sudden hits. A Joy-Con's
/// actuators play a whole waveform; a phone has one, weaker at low levels, and a buzz that never stops (an engine) numbs the
/// hand and hides everything else. So a buzz that goes on sinks to `steady` of itself within a moment, what changes stands
/// out above it, and a sudden rise also taps. Plain Foundation, as Profiles.swift; the Android app's RumbleMixer.kt is held to
/// the same results.
struct RumbleMixer {
    struct Output: Equatable {
        /// 0 to 1, the player's strength applied.
        var low = 0.0
        var high = 0.0
        /// 0 (dull) to 1 (crisp), from each band's pitch.
        var lowSharpness = 0.4
        var highSharpness = 0.6
        /// A tap now, 0 to 1; 0 for none.
        var hit = 0.0
        var hitSharpness = 0.5

        var isSilent: Bool { low <= RumbleMixer.floor && high <= RumbleMixer.floor && hit <= 0 }
    }

    static let floor = 0.02
    /// How fast a buzz turns from new to steady, in seconds.
    static let settle = 0.25
    /// A rise this big within `hitWindow` taps, at most one tap in `hitGap`.
    static let hitRise = 0.18
    static let hitWindow = 0.04
    static let hitGap = 0.06

    var tuning = RumbleTuning()
    var strength = 1.0

    private var envLow = 0.0
    private var envHigh = 0.0
    private var lastTime: Double?
    private var recent: [(time: Double, level: Double)] = []
    private var lastHit = -1.0

    /// `time` in seconds, never going back.
    mutating func mix(_ motors: [Vibration], mode: PadMode, time: Double) -> Output {
        var al = 0.0, ah = 0.0, fl = 160.0, fh = 320.0
        for (i, m) in motors.enumerated() {
            if mode == .left && i != 0 || mode == .right && i != 1 { continue }
            let l = Self.amplitude(m.ampLow), h = Self.amplitude(m.ampHigh)
            if l > al { al = l; fl = Self.frequency(m.freqLow, 160) }
            if h > ah { ah = h; fh = Self.frequency(m.freqHigh, 320) }
        }
        let dt = min(max(time - (lastTime ?? time), 0), 1)
        lastTime = time
        let k = 1 - exp(-dt / Self.settle)
        envLow += (al - envLow) * k
        envHigh += (ah - envHigh) * k
        var out = Output()
        out.low = shape(al, envLow)
        out.high = shape(ah, envHigh)
        out.lowSharpness = Self.sharpness(fl)
        out.highSharpness = Self.sharpness(fh)

        let level = max(al, ah)
        while recent.count > 1, time - recent[0].time > Self.hitWindow { recent.removeFirst() }   // the newest stays: frames may come apart
        let rise = level - (recent.map(\.level).min() ?? 0)
        recent.append((time, level))
        if rise > Self.hitRise, time - lastHit >= Self.hitGap, tuning.hits > 0, strength > 0 {
            lastHit = time
            out.hit = min(1, 0.35 + rise * 0.9) * tuning.hits * strength
            out.hitSharpness = Self.sharpness(al >= ah ? fl : fh)
        }
        return out
    }

    /// Everything still: as before the first frame.
    mutating func reset() {
        envLow = 0
        envHigh = 0
        lastTime = nil
        recent = []
        lastHit = -1
    }

    private func shape(_ a: Double, _ env: Double) -> Double {
        let kept = min(a, env) * min(max(tuning.steady, 0), 1) + max(0, a - env)
        guard kept > 0.001 else { return 0 }
        let v = pow(kept, 0.6) * min(max(strength, 0), 1)
        return v > Self.floor ? min(1, v) : 0
    }

    private static func amplitude(_ x: Float) -> Double { x.isFinite ? Double(min(max(x, 0), 1)) : 0 }
    private static func frequency(_ x: Float, _ usual: Double) -> Double { x.isFinite && x > 0 ? Double(x) : usual }

    /// HD Rumble runs from about 40 to 1250 Hz, heard and felt by octaves.
    static func sharpness(_ hz: Double) -> Double {
        min(max(log2(max(hz, 40) / 40) / log2(1250.0 / 40), 0), 1)
    }
}

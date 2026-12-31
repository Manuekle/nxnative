import CoreHaptics
import Foundation

/// Plays the game's HD Rumble on the phone's Taptic Engine as RumbleMixer shapes it: a low and a high continuous haptic whose
/// intensity and sharpness follow the game, and a transient tap for every sudden hit. Everything runs on its own queue.
final class RumblePlayer: @unchecked Sendable {
    /// Something to feel without a game (the vibration test).
    enum Sample: String, CaseIterable, Identifiable, Sendable {
        case engine, bump, blast, coin

        var id: String { rawValue }

        /// The actuators' state at `time` seconds, nil once it is over.
        func motors(_ time: Double) -> Vibration? {
            switch self {
            case .engine:   // a motor running, revving up halfway
                guard time < 1.6 else { return nil }
                return Vibration(ampLow: 0.3 + Float(0.12 * sin(time * 40)), freqLow: Float(70 + 60 * time), ampHigh: 0, freqHigh: 320)
            case .bump:     // three knocks
                guard time < 0.75 else { return nil }
                let x = time.truncatingRemainder(dividingBy: 0.25)
                return x < 0.05 ? Vibration(ampLow: 0.75, freqLow: 140, ampHigh: 0.4, freqHigh: 400) : Vibration()
            case .blast:    // a hard start that dies away
                guard time < 0.9 else { return nil }
                let a = Float(exp(-time * 4))
                return Vibration(ampLow: a, freqLow: 90, ampHigh: 0.7 * a, freqHigh: 260)
            case .coin:     // two light ticks
                guard time < 0.25 else { return nil }
                return time < 0.03 || (time > 0.09 && time < 0.14) ? Vibration(ampLow: 0, freqLow: 160, ampHigh: 0.45, freqHigh: 900) : Vibration()
            }
        }
    }

    let supported = CHHapticEngine.capabilitiesForHardware().supportsHaptics

    private let queue = DispatchQueue(label: "nxpad.rumble", qos: .userInteractive)
    private var engine: CHHapticEngine?
    private var low: CHHapticAdvancedPatternPlayer?
    private var high: CHHapticAdvancedPatternPlayer?
    private var playing = false
    private var enabled = true
    private var mode: PadMode = .pair
    private var mixer = RumbleMixer()
    /// The vibration test's sample while it plays: the game's own rumble waits, or the two would chop each other up.
    private var sample: DispatchSourceTimer?

    func configure(enabled: Bool, strength: Double, tuning: RumbleTuning) {
        queue.async { [self] in
            self.enabled = enabled
            mixer.strength = max(0, min(strength, 1))
            mixer.tuning = tuning
            if !enabled { silence() }
        }
    }

    func setMode(_ newMode: PadMode) {
        queue.async { [self] in mode = newMode }
    }

    func play(_ frame: RumbleFrame) {
        queue.async { [self] in
            if sample == nil { render(frame) }
        }
    }

    func play(_ s: Sample) {
        queue.async { [self] in
            sample?.cancel()
            let start = Self.now()
            let t = DispatchSource.makeTimerSource(queue: queue)
            t.schedule(deadline: .now(), repeating: .milliseconds(15))   // as often as a host sends
            t.setEventHandler { [weak self] in
                guard let self else { return }
                if let motors = s.motors(Self.now() - start) {
                    self.render(RumbleFrame(motors: [motors, motors]))
                } else {
                    self.sample?.cancel()
                    self.sample = nil
                    self.render(.silent)
                }
            }
            t.resume()
            sample = t
        }
    }

    func stop() {
        queue.async { [self] in
            sample?.cancel()
            sample = nil
            silence()
            mixer.reset()
            engine?.stop(completionHandler: nil)
            engine = nil
            low = nil
            high = nil
        }
    }

    // MARK: Private

    private static func now() -> Double { Double(DispatchTime.now().uptimeNanoseconds) / 1e9 }

    private func render(_ frame: RumbleFrame) {
        guard supported, enabled else { return }
        let out = mixer.mix(frame.motors, mode: mode, time: Self.now())
        if out.isSilent { return silence() }
        do {
            if engine == nil { try startEngine() }
            if low == nil { low = try makePlayer() }
            if high == nil { high = try makePlayer() }
            try low?.sendParameters(Self.parameters(out.low, out.lowSharpness), atTime: CHHapticTimeImmediate)
            try high?.sendParameters(Self.parameters(out.high, out.highSharpness), atTime: CHHapticTimeImmediate)
            if !playing {
                try low?.start(atTime: CHHapticTimeImmediate)
                try high?.start(atTime: CHHapticTimeImmediate)
                playing = true
            }
            if out.hit > 0 { try tap(out.hit, out.hitSharpness) }
        } catch {
            engine = nil
            low = nil
            high = nil
            playing = false
        }
    }

    private static func parameters(_ intensity: Double, _ sharpness: Double) -> [CHHapticDynamicParameter] {
        [CHHapticDynamicParameter(parameterID: .hapticIntensityControl, value: Float(intensity), relativeTime: 0),
         // Added to the event's sharpness of 0.5
         CHHapticDynamicParameter(parameterID: .hapticSharpnessControl, value: Float(sharpness - 0.5), relativeTime: 0)]
    }

    private func tap(_ intensity: Double, _ sharpness: Double) throws {
        let event = CHHapticEvent(eventType: .hapticTransient, parameters: [
            CHHapticEventParameter(parameterID: .hapticIntensity, value: Float(intensity)),
            CHHapticEventParameter(parameterID: .hapticSharpness, value: Float(sharpness)),
        ], relativeTime: 0)
        try engine?.makePlayer(with: CHHapticPattern(events: [event], parameters: [])).start(atTime: CHHapticTimeImmediate)
    }

    private func silence() {
        guard playing else { return }
        try? low?.stop(atTime: CHHapticTimeImmediate)
        try? high?.stop(atTime: CHHapticTimeImmediate)
        playing = false
    }

    private func startEngine() throws {
        let e = try CHHapticEngine()
        e.playsHapticsOnly = true
        e.isAutoShutdownEnabled = false
        e.resetHandler = { [weak self] in
            guard let self else { return }
            self.queue.async {
                self.low = nil
                self.high = nil
                self.playing = false
                try? self.engine?.start()
            }
        }
        e.stoppedHandler = { [weak self, weak e] _ in
            guard let self else { return }
            self.queue.async {
                guard let e, self.engine === e else { return }   // an old one's word is not about the one that plays now
                self.engine = nil
                self.low = nil
                self.high = nil
                self.playing = false
            }
        }
        try e.start()
        engine = e
    }

    private func makePlayer() throws -> CHHapticAdvancedPatternPlayer {
        guard let engine else { throw CocoaError(.featureUnsupported) }
        let event = CHHapticEvent(eventType: .hapticContinuous, parameters: [
            CHHapticEventParameter(parameterID: .hapticIntensity, value: 1),
            CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.5),
        ], relativeTime: 0, duration: 30)
        let p = try engine.makeAdvancedPlayer(with: CHHapticPattern(events: [event], parameters: []))
        p.loopEnabled = true
        return p
    }
}

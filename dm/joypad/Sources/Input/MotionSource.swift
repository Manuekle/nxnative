import CoreMotion
import UIKit

/// The phone's gyro and accelerometer at 100 Hz, turned into the upright frame of the Joy-Con(s) the screen stands for,
/// buffered until the link takes them. No permission prompt: device motion needs none.
final class MotionSource: @unchecked Sendable {
    /// The newest sample in the picture's frame, for the motion test and a stick the phone moves, and how many came in.
    struct Reading: Sendable {
        var acc = SIMD3<Float>(0, 0, -1)
        /// The part of it that is gravity: a jolt does not turn a steering wheel.
        var gravity = SIMD3<Float>(0, 0, -1)
        var rot = SIMD3<Float>()
        var count = 0
    }

    private let manager = CMMotionManager()
    private let queue: OperationQueue = {
        let q = OperationQueue()
        q.name = "nxpad.motion"
        q.maxConcurrentOperationCount = 1
        q.qualityOfService = .userInteractive
        return q
    }()

    private let lock = NSLock()
    // Guarded by `lock`.
    private var pending: [MotionSample] = []
    private var rotation = 1
    private var mode: PadMode = .pair
    private var shaker = Shaker()
    private var wings: Wings?
    private var latest = Reading()
    private var lastNs: UInt64 = 0
    private var sending = true
    // Main actor only.
    private var running = false
#if targetEnvironment(simulator)
    private var pretend: DispatchSourceTimer?
#endif

    /// The Simulator has no sensors: it swings slowly instead, so the motion test and a stand-in game have something to show.
    static let isPretend: Bool = {
#if targetEnvironment(simulator)
        true
#else
        false
#endif
    }()

    var isAvailable: Bool { manager.isDeviceMotionAvailable || Self.isPretend }

    func start() {
        guard !running, isAvailable else { return }
        running = true
#if targetEnvironment(simulator)
        let t = DispatchSource.makeTimerSource(queue: .global(qos: .userInteractive))
        t.schedule(deadline: .now(), repeating: .milliseconds(10))
        t.setEventHandler { [weak self] in
            let now = DispatchTime.now().uptimeNanoseconds
            let s = Double(now) / 1e9
            let angle = 0.6 * sin(s * 1.3), speed = 0.6 * 1.3 * cos(s * 1.3)
            let acc = SIMD3(Float(sin(angle)), Float(-0.5 * cos(angle)), Float(-0.8 * cos(angle)))
            self?.add(picture: acc, gravity: acc, SIMD3(0, 0, Float(speed)), now)
        }
        t.resume()
        pretend = t
#else
        manager.deviceMotionUpdateInterval = 1.0 / 100
        manager.startDeviceMotionUpdates(to: queue) { [weak self] motion, _ in
            guard let self, let motion else { return }
            self.add(motion)
        }
#endif
    }

    func stop() {
        guard running else { return }
        running = false
#if targetEnvironment(simulator)
        pretend?.cancel()
        pretend = nil
#else
        manager.stopDeviceMotionUpdates()
#endif
        lock.withLock {
            pending.removeAll()
            lastNs = 0
        }
    }

    func setOrientation(_ o: UIInterfaceOrientation) {
        let quarters = switch o {
        case .portrait: 0
        case .portraitUpsideDown: 2
        case .landscapeLeft: 3
        default: 1
        }
        lock.withLock { rotation = quarters }
    }

    func setMode(_ m: PadMode) {
        lock.withLock { mode = m }
    }

    /// The Shake key went down or up.
    func setShake(_ on: Bool) {
        let now = Double(DispatchTime.now().uptimeNanoseconds) / 1e9
        lock.withLock { shaker.set(on, time: now) }
    }

    /// The phone is a pair of wings, level as it is held now, or a controller.
    func setFlying(_ on: Bool) {
        lock.withLock { if on != (wings != nil) { wings = on ? Wings() : nil } }
    }

    /// The keys that flap a wing went down or up.
    func setWings(left: Bool, right: Bool) {
        let now = Double(DispatchTime.now().uptimeNanoseconds) / 1e9
        lock.withLock { wings?.set(left: left, right: right, time: now) }
    }

    /// Whether the game gets the phone's motion; without it only a shake goes out (the motion test runs the sensors either way).
    func setSending(_ on: Bool) {
        lock.withLock { sending = on }
    }

    func reading() -> Reading { lock.withLock { latest } }

    /// The samples since the last call, the newest `max` of them. A shake or a wing's flap goes on without a sensor too (motion
    /// off, or none).
    func drain(max count: Int) -> [MotionSample] {
        let now = DispatchTime.now().uptimeNanoseconds
        lock.lock()
        defer { lock.unlock() }
        if shaker.active(Double(now) / 1e9), !sending || now > lastNs + 50_000_000 {
            return [sample(SIMD3(0, 0, -1), SIMD3(), now)]
        }
        if let wings, !sending || now > lastNs + 50_000_000 {
            return [MotionSample(timeNs: now, acc: SIMD3(0, 0, -1), rot: wings.rotation(time: Double(now) / 1e9))]
        }
        guard sending, !pending.isEmpty else {
            pending.removeAll(keepingCapacity: true)
            return []
        }
        let out = Array(pending.suffix(count))
        pending.removeAll(keepingCapacity: true)
        return out
    }

    private func add(_ m: CMDeviceMotion) {
        // Gravity plus the user's acceleration is what an accelerometer reads, in Core Motion's sign: (0, 0, -1) face up,
        // which is also the gravity direction the host wants.
        let acc = SIMD3<Float>(Float(m.gravity.x + m.userAcceleration.x),
                               Float(m.gravity.y + m.userAcceleration.y),
                               Float(m.gravity.z + m.userAcceleration.z))
        let gravity = SIMD3<Float>(Float(m.gravity.x), Float(m.gravity.y), Float(m.gravity.z))
        let rot = SIMD3<Float>(Float(m.rotationRate.x), Float(m.rotationRate.y), Float(m.rotationRate.z))
        let turned = lock.withLock { rotation }
        add(picture: MotionFrame.phoneToPicture(acc, rotation: turned), gravity: MotionFrame.phoneToPicture(gravity, rotation: turned),
            MotionFrame.phoneToPicture(rot, rotation: turned),
            UInt64(max(0, m.timestamp) * 1_000_000_000))
    }

    private func add(picture acc: SIMD3<Float>, gravity: SIMD3<Float>, _ rot: SIMD3<Float>, _ time: UInt64) {
        lock.lock()
        defer { lock.unlock() }
        latest = Reading(acc: acc, gravity: gravity, rot: rot, count: latest.count + 1)
        lastNs = time
        if wings != nil {
            let (acc, rot) = wings!.next(acc: acc, gravity: gravity, time: Double(time) / 1e9)
            pending.append(MotionSample(timeNs: time, acc: acc, rot: rot))
        } else {
            pending.append(sample(acc, rot, time))
        }
        if pending.count > 16 { pending.removeFirst(pending.count - 16) }
    }

    /// In the picture's frame in, the shake added, in the Joy-Con's out. Called with `lock` held.
    private func sample(_ acc: SIMD3<Float>, _ rot: SIMD3<Float>, _ time: UInt64) -> MotionSample {
        let shake = shaker.offset(time: Double(time) / 1e9)
        return MotionSample(timeNs: time, acc: MotionFrame.pictureToJoyCon(acc + SIMD3(shake.acc, 0, 0), mode),
                            rot: MotionFrame.pictureToJoyCon(rot + SIMD3(0, 0, shake.rot), mode))
    }
}

import SwiftUI

/// The motion test: what the phone's sensors read, as the game gets it, four movements to try, and the vibration. It needs
/// no game.
struct MotionTestView: View {
    @Environment(AppModel.self) private var model
    let scope: ProfileScope
    @State private var probe = MotionProbe()

    var body: some View {
        Group {
            if model.motion.isAvailable {
                TimelineView(.animation(minimumInterval: 1.0 / 60)) { context in
                    let reading = model.motion.reading()
                    content(reading)
                        .onChange(of: context.date) { _, date in probe.add(reading, date.timeIntervalSinceReferenceDate) }
                }
            } else {
                Text("This phone has no motion sensors.")
                    .font(AppFont.wii(15))
                    .foregroundStyle(Wii.muted)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(WiiStripes().ignoresSafeArea())
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text("Motion and vibration").font(AppFont.wii(17)).foregroundStyle(Wii.textStrong)
            }
        }
        .onAppear { model.setTestingMotion(true) }
        .onDisappear { model.setTestingMotion(false) }
    }

    private func content(_ reading: MotionSource.Reading) -> some View {
        ScrollView {
            VStack(spacing: 12) {
                HStack(alignment: .top, spacing: 12) {
                    VStack(spacing: 8) {
                        TiltView(steer: MotionProbe.steer(reading.acc), pitch: MotionProbe.pitch(reading.acc))
                            .frame(height: 150)
                        Text(verbatim: String(format: "%+.0f°", MotionProbe.steer(reading.acc)))
                            .font(AppFont.wii(20).monospacedDigit())
                            .foregroundStyle(Wii.textStrong)
                        Text("Steering")
                            .font(.system(size: 12))
                            .foregroundStyle(Wii.muted)
                    }
                    .padding(12)
                    .frame(width: 210)
                    .wiiChannel()
                    VStack(alignment: .leading, spacing: 7) {
                        AxisBar(name: "Gyro X", value: Double(reading.rot.x) * 180 / .pi, full: 360, unit: "°/s")
                        AxisBar(name: "Gyro Y", value: Double(reading.rot.y) * 180 / .pi, full: 360, unit: "°/s")
                        AxisBar(name: "Gyro Z", value: Double(reading.rot.z) * 180 / .pi, full: 360, unit: "°/s")
                        AxisBar(name: "Accel X", value: Double(reading.acc.x), full: 3, unit: "G")
                        AxisBar(name: "Accel Y", value: Double(reading.acc.y), full: 3, unit: "G")
                        AxisBar(name: "Accel Z", value: Double(reading.acc.z), full: 3, unit: "G")
                        Text(MotionSource.isPretend ? "Simulator: pretend motion" : "\(probe.rate) samples a second")
                            .font(.system(size: 12).monospacedDigit())
                            .foregroundStyle(Wii.muted)
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity)
                    .wiiChannel()
                }
                VStack(alignment: .leading, spacing: 8) {
                    WiiHeading("Try each movement", size: 15)
                    HStack(spacing: 8) {
                        MoveCheck(name: "Tilt left", done: probe.left)
                        MoveCheck(name: "Tilt right", done: probe.right)
                        MoveCheck(name: "Twist", done: probe.twist)
                        MoveCheck(name: "Shake", done: probe.shake)
                        Spacer(minLength: 0)
                        Button("Again") { probe = MotionProbe() }
                            .buttonStyle(WiiButtonStyle(compact: true))
                    }
                    if !model.profiles.settings(scope).motion {
                        Text("\"Send the phone's gyro\" is off: the game does not get any of this.")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(Wii.red)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .wiiChannel()
                VStack(alignment: .leading, spacing: 8) {
                    WiiHeading("Feel the vibration", size: 15)
                    if model.canRumble {
                        RumbleSamples(scope: scope)
                    } else {
                        Text("This phone cannot vibrate for games.")
                            .font(.system(size: 12))
                            .foregroundStyle(Wii.muted)
                    }
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .wiiChannel()
            }
            .padding(16)
        }
    }
}

/// Which movements the phone has made, and how many samples a second come.
struct MotionProbe {
    private(set) var left = false
    private(set) var right = false
    private(set) var twist = false
    private(set) var shake = false
    private(set) var rate = 0
    private var from: (time: Double, count: Int)?

    /// The wheel's angle in degrees, right positive: gravity in the picture's plane.
    static func steer(_ acc: SIMD3<Float>) -> Double { atan2(Double(acc.x), hypot(Double(acc.y), Double(acc.z))) * 180 / .pi }
    /// How far the top edge leans back, 0 upright and 90 flat.
    static func pitch(_ acc: SIMD3<Float>) -> Double { atan2(Double(-acc.z), Double(-acc.y)) * 180 / .pi }

    mutating func add(_ r: MotionSource.Reading, _ time: Double) {
        let size = (Double(r.acc.x * r.acc.x + r.acc.y * r.acc.y + r.acc.z * r.acc.z)).squareRoot()
        let turn = (Double(r.rot.x * r.rot.x + r.rot.y * r.rot.y + r.rot.z * r.rot.z)).squareRoot()
        if size < 1.4 {   // held, not swung
            if Self.steer(r.acc) < -25 { left = true }
            if Self.steer(r.acc) > 25 { right = true }
        }
        if turn > 3 { twist = true }
        if size > 2.2 { shake = true }
        guard let from else {
            self.from = (time, r.count)
            return
        }
        if time - from.time >= 1 {
            rate = Int((Double(r.count - from.count) / (time - from.time)).rounded())
            self.from = (time, r.count)
        }
    }
}

/// The phone as it is held: turned like a wheel, with a line for the horizon.
private struct TiltView: View {
    let steer: Double
    let pitch: Double

    var body: some View {
        ZStack {
            Circle().fill(LinearGradient(colors: [Color(hex: 0xD3D9DF), Color(hex: 0xE8ECEF)], startPoint: .top, endPoint: .bottom))
            Circle().strokeBorder(Wii.line, lineWidth: 2)
            Rectangle().fill(Wii.line).frame(width: 120, height: 1.5)
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(Wii.buttonFill)
                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(Wii.blue, lineWidth: 3))
                .overlay(alignment: .top) { Capsule().fill(Wii.blue).frame(width: 26, height: 4).padding(.top, 6) }
                .frame(width: 104, height: 52)
                .rotation3DEffect(.degrees(min(max(pitch, -80), 80) * 0.6), axis: (x: 1, y: 0, z: 0))
                .rotationEffect(.degrees(steer))
                .shadow(color: Wii.shadow.opacity(0.25), radius: 5, y: 3)
        }
        .aspectRatio(1, contentMode: .fit)
    }
}

private struct AxisBar: View {
    let name: String
    let value: Double
    let full: Double
    let unit: String

    var body: some View {
        HStack(spacing: 8) {
            Text(verbatim: name)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(Wii.text)
                .frame(width: 52, alignment: .leading)
            GeometryReader { geo in
                let half = geo.size.width / 2
                let w = min(abs(value) / full, 1) * half
                ZStack(alignment: .leading) {
                    Capsule().fill(Wii.lineSoft)
                    Capsule().fill(Wii.blue).frame(width: max(w, 2)).offset(x: value < 0 ? half - w : half)
                }
            }
            .frame(height: 10)
            Text(verbatim: String(format: full > 10 ? "%+.0f %@" : "%+.2f %@", value, unit))
                .font(.system(size: 12).monospacedDigit())
                .foregroundStyle(Wii.muted)
                .frame(width: 66, alignment: .trailing)
        }
        .frame(height: 16)
    }
}

private struct MoveCheck: View {
    let name: LocalizedStringKey
    let done: Bool

    var body: some View {
        Label { Text(name).font(AppFont.wii(13)).foregroundStyle(done ? Wii.blueText : Wii.text) } icon: {
            Image(systemName: done ? "checkmark.circle.fill" : "circle").foregroundStyle(done ? Wii.green : Wii.muted)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(Capsule().fill(done ? Wii.blueSoft : Wii.panel2))
    }
}

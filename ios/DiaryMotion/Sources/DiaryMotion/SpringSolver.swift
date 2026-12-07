import Foundation
import CoreGraphics

/// 欠阻尼弹簧的解析解。写成纯函数有三个用处：
/// 1. 不用.UIKit 也不用真机就能单测「无硬跳变 / 收敛时间 / 过冲量」；
/// 2. 给 `UISpringTimingParameters` 提供精确的阻尼系数 c；
/// 3. 跟手结束后把速度作为初速度传进去，起始值与起始速度都连续 —— 这正是不会「硬跳变」的数学保证。
public enum SpringSolver {
    /// 阻尼系数 c = 2ζ√(km)。damping 参数在 UIKit 里是「系数」不是「比值」，别混用。
    public static func dampingCoefficient(
        dampingRatio: CGFloat = MotionSpec.damping,
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass
    ) -> CGFloat {
        2 * dampingRatio * sqrt(stiffness * mass)
    }

    /// 固有角频率 ω₀ = √(k/m)。
    public static func naturalFrequency(
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass
    ) -> CGFloat {
        sqrt(stiffness / mass)
    }

    /// 阻尼振荡角频率 ω_d = ω₀√(1−ζ²)。ζ≥1 时为 0（不再振荡）。
    public static func dampedFrequency(
        dampingRatio: CGFloat = MotionSpec.damping,
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass
    ) -> CGFloat {
        let w0 = naturalFrequency(stiffness: stiffness, mass: mass)
        guard dampingRatio < 1 else { return 0 }
        return w0 * sqrt(1 - dampingRatio * dampingRatio)
    }

    /// 解析解：给定相对目标的位置 `offset = value - target` 与当前速度 `velocity`，
    /// 返回 t 秒后的 (位置偏移, 速度)。目标点固定、起点连续。
    ///
    /// 欠阻尼（ζ<1）:
    ///   x(t) = e^(−ζω₀t) · [ x₀·cos(ω_d t) + ((v₀ + ζω₀x₀)/ω_d)·sin(ω_d t) ]
    /// 临界/过阻尼按实根处理，避免除零。
    public static func evaluate(
        offset: CGFloat,
        velocity: CGFloat,
        time t: CGFloat,
        dampingRatio: CGFloat = MotionSpec.damping,
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass
    ) -> (offset: CGFloat, velocity: CGFloat) {
        let w0 = naturalFrequency(stiffness: stiffness, mass: mass)
        guard t >= 0, w0 > 0 else { return (offset, velocity) }

        if dampingRatio < 1 {
            let wd = dampedFrequency(dampingRatio: dampingRatio, stiffness: stiffness, mass: mass)
            let decay = exp(-dampingRatio * w0 * t)
            let c = cos(wd * t)
            let s = sin(wd * t)
            let a = offset
            let b = (velocity + dampingRatio * w0 * offset) / wd
            let x = decay * (a * c + b * s)
            let dx = decay * (
                (-dampingRatio * w0) * (a * c + b * s)
                + (-a * wd * s + b * wd * c)
            )
            return (x, dx)
        }

        // 临界阻尼 ζ == 1: x = (x0 + (v0 + w0 x0) t) e^(−w0 t)
        if dampingRatio == 1 {
            let decay = exp(-w0 * t)
            let c0 = offset
            let c1 = velocity + w0 * offset
            let x = (c0 + c1 * t) * decay
            let dx = (c1 - w0 * (c0 + c1 * t)) * decay
            return (x, dx)
        }

        // 过阻尼 ζ > 1: 两个不等实根 r1, r2
        let root = w0 * sqrt(dampingRatio * dampingRatio - 1)
        let r1 = -dampingRatio * w0 + root
        let r2 = -dampingRatio * w0 - root
        let c1 = (velocity - r2 * offset) / (r1 - r2)
        let c2 = offset - c1
        let x = c1 * exp(r1 * t) + c2 * exp(r2 * t)
        let dx = c1 * r1 * exp(r1 * t) + c2 * r2 * exp(r2 * t)
        return (x, dx)
    }

    /// 从 offset=1、velocity=0 出发，求衰减到 |x| ≤ 0.01 所需时间（解析扫描，20ms 步长）。
    /// 用来在测试里断言「默认弹簧约 0.4s 收敛」，防止有人误改成超长 tween。
    public static func settleDuration(
        dampingRatio: CGFloat = MotionSpec.damping,
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass,
        threshold: CGFloat = 0.01
    ) -> TimeInterval {
        var t: CGFloat = 0
        let dt: CGFloat = 0.02
        for _ in 0..<500 {
            let x = evaluate(offset: 1, velocity: 0, time: t,
                             dampingRatio: dampingRatio, stiffness: stiffness, mass: mass).offset
            if abs(x) <= threshold { return TimeInterval(t) }
            t += dt
        }
        return TimeInterval(t)
    }

    /// 过冲峰值比例（从 offset=1, velocity=0 出发，x 变号后的最大 |x|）。
    public static func overshoot(
        dampingRatio: CGFloat = MotionSpec.damping,
        stiffness: CGFloat = MotionSpec.stiffness,
        mass: CGFloat = MotionSpec.mass
    ) -> CGFloat {
        var peak: CGFloat = 0
        var t: CGFloat = 0
        let dt: CGFloat = 0.005
        for _ in 0..<2000 {
            let x = evaluate(offset: 1, velocity: 0, time: t,
                             dampingRatio: dampingRatio, stiffness: stiffness, mass: mass).offset
            if x < 0 { peak = max(peak, -x) }
            t += dt
        }
        return peak
    }
}

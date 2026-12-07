import Foundation
import CoreGraphics

/// 全局动效常量。
///
/// 设计目标与 Android 端「卡片自己撑开成整屏」保持一致，但按 iOS 原生手势习惯重写：
/// - 弹簧固定 damping = 0.8 / stiffness = 200（欠阻尼，约 2~4% 过冲，落点有确认感）；
/// - 60fps 是硬预算：每帧只用 transform / alpha（走 Core Animation 的图层合成，不触发 layout）；
/// - 跟手阶段直接写当前值，松手才交给弹簧，并把手势速度作为初速度传入 —— 这是「无硬跳变」的关键；
/// - 所有尺寸都从运行时容器 / 安全区 / 动态字体读取，不写死某个机型的像素。
public enum MotionSpec {
    // MARK: - 弹簧
    /// 阻尼比 ζ。0.8 是「有确认感但不弹过头」的经验值。
    public static let damping: CGFloat = 0.8
    /// 刚度 k。与 damping 搭配决定收敛速度。
    public static let stiffness: CGFloat = 200
    /// 质量 m，固定 1 以便直接套用 `dampingRatio / stiffness` 语义。
    public static let mass: CGFloat = 1

    // MARK: - 帧率
    /// 目标帧率基线 60fps（即每帧 16.7ms 预算）。
    ///
    /// 这里不给动画套 CADisplayLink 去「锁 60」——UIKit/SwiftUI 的弹簧本身跑在屏幕刷新率上，
    /// ProMotion 设备会自然跑满 120fps，效果只会更好。真正要做的是**保证每帧成本足够低**：
    /// 全程只改 transform / alpha / cornerRadius（走 layer 合成，不触发 layout、不重建文本），
    /// 圆角用预建形状 + 换算而非逐帧新建，几何计算全是纯函数。这样 60fps 是下限而非上限。
    public static let fps: Int = 60
    public static let frameDuration: TimeInterval = 1.0 / Double(fps)

    // MARK: - 两段式进度（与 Android 端同名常量对齐）
    /// 0 → geomShare 只做几何形变；此段内容 alpha = 0，所以非等比拉伸看不见。
    public static let geomShare: CGFloat = 0.42
    /// 内容显影起点 / 跨度：geomShare 之后才让文字控件出现。
    public static let contentStart: CGFloat = 0.44
    public static let contentSpan: CGFloat = 0.32
    /// 整屏真实背景层最后才显影，避免「卡片还没撑开，整屏底色先铺满」。
    public static let backdropStart: CGFloat = 0.60
    public static let backdropSpan: CGFloat = 0.35

    // MARK: - 几何
    /// 起始覆盖面：卡片宽高 / 整层宽高，分别夹在这两个界限内。
    /// 下限防止小按钮缩成一条线；上限让满屏卡片仍留一点形变余量。
    public static let reachMin: CGFloat = 0.06
    public static let reachMax: CGFloat = 0.96
    /// 卡片圆角，随展开收拢到 0。
    public static let cornerRadius: CGFloat = 25
    /// 无 origin（深链直开 / 编辑按钮）时的等比起始缩放。
    public static let fallbackStartScale: CGFloat = 0.82
    /// 跟手关闭时，拖动超过该进度或甩动速度超过阈值即完成关闭。
    public static let dismissProgressThreshold: CGFloat = 0.5
    public static let dismissVelocityThreshold: CGFloat = 1.5

    // MARK: - 微交互（手指直接驱动，刻意不用弹簧长尾）
    public static let pressScale: CGFloat = 0.96
    public static let pressDuration: TimeInterval = 0.14

    // MARK: - 设备自适应
    /// iPad 上卡片相对整屏更小，起始缩放下限可再放宽；圆角也更大。
    public static func cornerRadius(for userInterfaceIdiom: UIUserInterfaceIdiomLike) -> CGFloat {
        switch userInterfaceIdiom {
        case .pad: return 28
        case .phone, .unspecified, .tv, .carPlay, .vision: return cornerRadius
        }
    }
}

/// 只描述「设备大类」的轻量枚举，避免在纯数学文件里 import UIKit。
public enum UIUserInterfaceIdiomLike {
    case unspecified, phone, pad, tv, carPlay, vision
}

extension Comparable {
    func clamped(_ lower: Self, _ upper: Self) -> Self {
        min(max(self, lower), upper)
    }
}

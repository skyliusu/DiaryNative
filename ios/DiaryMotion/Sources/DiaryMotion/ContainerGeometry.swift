import Foundation
import CoreGraphics

/// 容器变换的纯几何计算。与 Android 端 `containerStartReach` / `containerAnchorFraction` 同构，
/// 但用 CGRect/CGPoint 表达，且完全不依赖 UIKit —— 因而可在 Linux/macOS 单测里跑。
public enum ContainerGeometry {
    /// X / Y 各自独立的起始覆盖面。
    public struct Reach {
        public let scaleX: CGFloat
        public let scaleY: CGFloat
        public init(scaleX: CGFloat, scaleY: CGFloat) {
            self.scaleX = scaleX
            self.scaleY = scaleY
        }
    }

    /// 无效几何（零尺寸的容器或卡片）时退回等比 0.92，避免除零 / 缩成一条线。
    public static func startReach(card: CGRect, container: CGRect) -> Reach {
        guard container.width > 0, container.height > 0,
              card.width > 0, card.height > 0 else {
            return Reach(scaleX: 0.92, scaleY: 0.92)
        }
        let sx = (card.width / container.width).clamped(MotionSpec.reachMin, MotionSpec.reachMax)
        let sy = (card.height / container.height).clamped(MotionSpec.reachMin, MotionSpec.reachMax)
        return Reach(scaleX: sx, scaleY: sy)
    }

    /// 锚点（单位：0...1 的比例，可少量越界）。
    ///
    /// 推导：图层以锚点 (ux, uy) 缩放 sx 后，左边缘落在 `ux·w·(1−sx)`。
    /// 令它等于卡片在容器内的左边 left，且宽度正好 card.width = sx·w，
    /// 解得 `ux = left / (w − card.width)`。也就是「卡片外那块剩余区域」的比例，
    /// 而非卡片中心。这样 p=0 时缩放矩形与卡片逐像素重合，不需要任何 translation 补偿。
    public static func anchor(card: CGRect, container: CGRect) -> CGPoint {
        let w = container.width
        let h = container.height
        let left = card.minX - container.minX
        let top = card.minY - container.minY

        let spanX = w - card.width
        let spanY = h - card.height
        let ux = spanX > 1 ? left / spanX : 0.5
        let uy = spanY > 1 ? top / spanY : 0.5
        return CGPoint(
            x: ux.clamped(-0.5, 1.5),
            y: uy.clamped(-0.5, 1.5)
        )
    }

    /// 几何进度用 smoothstep 缓动：快起步、缓收尾，收尾不会「被掐断」。
    public static func smoothGeom(_ progress: CGFloat) -> CGFloat {
        let t = progress.clamped(0, 1)
        return t * t * (3 - 2 * t)
    }

    /// 把归一化进度映射到两段式几何进度：0 → geomShare 专门做形变。
    public static func geometry(_ progress: CGFloat) -> CGFloat {
        smoothGeom((progress / MotionSpec.geomShare).clamped(0, 1))
    }

    /// 内容显影 alpha（形变段恒为 0，拉伸完全看不见）。
    public static func contentAlpha(_ progress: CGFloat) -> CGFloat {
        ((progress.clamped(0, 1) - MotionSpec.contentStart) / MotionSpec.contentSpan).clamped(0, 1)
    }

    /// 整屏真实背景层 alpha（最后才出现，避免抢先铺底）。
    public static func backdropAlpha(_ progress: CGFloat) -> CGFloat {
        ((progress.clamped(0, 1) - MotionSpec.backdropStart) / MotionSpec.backdropSpan).clamped(0, 1)
    }

    /// 当前帧的 X / Y 缩放。geom=0 时正好是卡片覆盖面；geom=1 时铺满整层。
    public static func scale(reach: Reach, geom: CGFloat) -> CGSize {
        CGSize(
            width: reach.scaleX + (1 - reach.scaleX) * geom,
            height: reach.scaleY + (1 - reach.scaleY) * geom
        )
    }

    /// 屏幕空间的圆角换算到图层空间：图层的 shape 半径会随 scale 一起缩，
    /// 所以形状半径要除以当前平均缩放，才能在屏幕上呈现恒定的视觉圆角。
    public static func layerCornerRadius(screenRadius: CGFloat, scale: CGSize) -> CGFloat {
        let avg = (scale.width + scale.height) * 0.5
        guard avg > 0.001 else { return 0 }
        return screenRadius / avg
    }
}

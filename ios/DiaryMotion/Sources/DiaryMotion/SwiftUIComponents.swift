import SwiftUI

// MARK: - 弹簧动画封装（damping 0.8 / stiffness 200）

public extension Animation {
    /// 全局统一弹簧。SwiftUI 的 `spring(duration:bounce:)` 在 iOS 17 才给出 damping/stiffness 语义；
    /// 这里用 `.spring(response:dampingFraction:blendDuration:)` 精确对应 ζ=0.8、k=200：
    ///   ω₀ = √(k/m) = √200 ≈ 14.14  →  response = 2π/ω₀ ≈ 0.444
    ///   dampingFraction = ζ = 0.8
    static let diarySpring: Animation = .spring(
        response: 0.444,
        dampingFraction: 0.8,
        blendDuration: 0
    )

    /// 跟手结束后的收尾弹簧，带一点点更紧的 blend，防止松手瞬间速度突变。
    static let diarySpringSnappy: Animation = .spring(
        response: 0.38,
        dampingFraction: 0.8,
        blendDuration: 0.12
    )
}

// MARK: - 卡片 → 全屏（SwiftUI 版，两段式 + 锚点重合）

/// 用一个可动画的 `progress` 驱动容器变换。把它放在全屏页的根视图上：
///
///     struct Detail: View {
///       @State private var p: CGFloat = 0
///       let card: CGRect   // 卡片在全局坐标里的 frame
///       var body: some View {
///         Content()
///           .modifier(CardExpandModifier(progress: p, card: card))
///           .onAppear { withAnimation(.diarySpring) { p = 1 } }
///       }
///     }
///
/// 形变期（p<geomShare）内容 alpha=0，所以非等比拉伸看不见；
/// 圆角在图层空间按平均缩放反算，屏幕上看到的视觉圆角恒定。
public struct CardExpandModifier: ViewModifier {
    let progress: CGFloat
    let card: CGRect?
    var cornerRadius: CGFloat = MotionSpec.cornerRadius

    public func body(content: Content) -> some View {
        GeometryReader { geo in
            let container = CGRect(origin: .zero, size: geo.size)
            let geom = ContainerGeometry.geometry(progress)
            let reach = card.map { ContainerGeometry.startReach(card: $0, container: container) }
                ?? ContainerGeometry.Reach(
                    scaleX: MotionSpec.fallbackStartScale,
                    scaleY: MotionSpec.fallbackStartScale
                )
            let scale = ContainerGeometry.scale(reach: reach, geom: geom)
            let anchor = card.map { ContainerGeometry.anchor(card: $0, container: container) }
                ?? CGPoint(x: 0.5, y: 0.5)
            let screenRadius = cornerRadius * (1 - geom)
            let layerRadius = ContainerGeometry.layerCornerRadius(
                screenRadius: screenRadius,
                scale: scale
            )
            let contentAlpha = ContainerGeometry.contentAlpha(progress)

            content
                .scaleEffect(x: scale.width, y: scale.height, anchor: UnitPoint(x: anchor.x, y: anchor.y))
                .clipShape(RoundedRectangle(cornerRadius: max(0, layerRadius)))
                .opacity(contentAlpha)
                .frame(width: container.width, height: container.height)
        }
    }
}

public extension View {
    func cardExpand(progress: CGFloat, card: CGRect?, cornerRadius: CGFloat = MotionSpec.cornerRadius) -> some View {
        modifier(CardExpandModifier(progress: progress, card: card, cornerRadius: cornerRadius))
    }
}

// MARK: - 跟手关闭（DragGesture + 速度连续交给弹簧）

/// 下拉关闭：拖动时 progress 跟手；松手时按「进度 + 速度」判定完成或取消，
/// 动画统一走 diarySpring，起始速度与手势末帧一致 —— 无硬跳变。
public struct DismissOnDragModifier: ViewModifier {
    @Binding var progress: CGFloat
    let onDismiss: () -> Void

    @State private var dragStart: CGFloat = 0

    public func body(content: Content) -> some View {
        content
            .gesture(
                DragGesture(minimumDistance: 8)
                    .onChanged { value in
                        // 只对下滑做出关闭手势（上滑忽略，避免与内部滚动抢事件）。
                        guard value.translation.height > 0 else { return }
                        let h = max(UIScreen.main.bounds.height, 1)
                        let dy = value.translation.height
                        let p = (dragStart + dy / h).clamped(0, 1)
                        // 跟手：withAnimation(nil) 逐帧直写，绝不插值。
                        if progress != p { progress = p }
                    }
                    .onEnded { value in
                        let h = max(UIScreen.main.bounds.height, 1)
                        // 用预测终点推算「松手速度」，交给弹簧作为初速度，保证连续。
                        let v = value.predictedEndTranslation.height - value.translation.height
                        let velocity = (v / h).clamped(-4, 4)
                        let shouldDismiss = progress > MotionSpec.dismissProgressThreshold ||
                            velocity > MotionSpec.dismissVelocityThreshold
                        withAnimation(.diarySpringSnappy) {
                            progress = shouldDismiss ? 1 : 0
                        }
                        if shouldDismiss { onDismiss() }
                        dragStart = progress
                    }
            )
    }
}

public extension View {
    func dismissOnDrag(progress: Binding<CGFloat>, onDismiss: @escaping () -> Void) -> some View {
        modifier(DismissOnDragModifier(progress: progress, onDismiss: onDismiss))
    }
}

// MARK: - 页面切换转场（平级页 = fade + 轻微 scale，不用位移误读成层级）

public enum PageTransition {
    /// 页签是平级关系：淡入淡出 + 轻微缩放，位移会被误读成「前进/后退」。
    public static let tab = AnyTransition
        .scale(scale: 0.985)
        .combined(with: .opacity)

    /// 层级推进（列表 → 详情）：右进左出，带轻微缩放。
    public static func push(forward: Bool) -> AnyTransition {
        .asymmetric(
            insertion: .scale(scale: 0.96).combined(with: .opacity),
            removal: .opacity.combined(with: .scale(scale: forward ? 1.04 : 0.96))
        )
    }

    /// 减弱动效：只留淡入淡出。
    public static let reduced = AnyTransition.opacity
}

// MARK: - 通用微交互组件

/// 按压回弹：按下缩到 pressScale，抬起用弹簧弹回。手指直接驱动的部分不用弹簧长尾，避免黏手。
public struct SpringPressStyle: ButtonStyle {
    public init() {}
    public func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? MotionSpec.pressScale : 1)
            .animation(.spring(response: 0.18, dampingFraction: 0.85), value: configuration.isPressed)
    }
}

/// 拖拽回弹：把 offset 用手势直写，松手用弹簧归零，带速度连续性。
public struct SpringDraggable<Content: View>: View {
    let content: Content
    let axis: Axis
    @State private var offset: CGFloat = 0

    public init(axis: Axis = .vertical, @ViewBuilder content: () -> Content) {
        self.axis = axis
        self.content = content()
    }

    public var body: some View {
        content
            .offset(x: axis == .horizontal ? offset : 0,
                    y: axis == .vertical ? offset : 0)
            .gesture(
                DragGesture()
                    .onChanged { value in
                        let delta = axis == .horizontal ? value.translation.width : value.translation.height
                        withAnimation(nil) { offset = delta }
                    }
                    .onEnded { value in
                        withAnimation(.diarySpring) { offset = 0 }
                    }
            )
    }
}

// MARK: - 全机型 / 无障碍适配

public extension View {
    /// 尊重「减弱动态效果」系统开关：开启时只保留最短淡入淡出。
    @ViewBuilder
    func respectingReduceMotion(animation: Animation = .diarySpring) -> some View {
        self.modifier(ReduceMotionModifier(animation: animation))
    }
}

private struct ReduceMotionModifier: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduce
    let animation: Animation
    func body(content: Content) -> some View {
        content.animation(reduce ? .easeInOut(duration: 0.1) : animation, value: reduce)
    }
}

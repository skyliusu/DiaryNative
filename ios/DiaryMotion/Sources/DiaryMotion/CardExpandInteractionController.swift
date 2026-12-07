import UIKit

// MARK: - 弹簧时序（UIKit 侧）

public extension UISpringTimingParameters {
    /// dampingRatio=0.8 / stiffness=200 / mass=1，带初速度。
    /// 注意 UIKit 的 `damping` 是阻尼「系数」c=2ζ√(km)，不是阻尼比 ζ，必须换算。
    static func diarySpring(velocity: CGVector = .zero) -> UISpringTimingParameters {
        UISpringTimingParameters(
            mass: MotionSpec.mass,
            stiffness: MotionSpec.stiffness,
            damping: SpringSolver.dampingCoefficient(),
            initialVelocity: velocity
        )
    }
}

// MARK: - 非交互动画器（present / 纯代码 dismiss）

public final class CardExpandAnimator: NSObject, UIViewControllerAnimatedTransitioning {
    private let isPresenting: Bool
    private let cardFrame: CGRect
    private let cornerRadius: CGFloat

    public init(isPresenting: Bool, cardFrame: CGRect, cornerRadius: CGFloat = MotionSpec.cornerRadius) {
        self.isPresenting = isPresenting
        self.cardFrame = cardFrame
        self.cornerRadius = cornerRadius
        super.init()
    }

    public func transitionDuration(using context: UIViewControllerContextTransitioning?) -> TimeInterval {
        // 弹簧没有固定时长；这里只给冲突仲裁一个上限估值。
        SpringSolver.settleDuration() + 0.1
    }

    public func animateTransition(using context: UIViewControllerContextTransitioning) {
        let container = context.containerView
        let key: UITransitionContextViewControllerKey = isPresenting ? .to : .from
        guard let vc = context.viewController(forKey: key) else {
            context.completeTransition(false)
            return
        }
        let view = vc.view!
        let targetFrame = context.finalFrame(for: vc)
        let geom = ContainerGeometry.startReach(card: cardFrame, container: targetFrame)
        let anchor = ContainerGeometry.anchor(card: cardFrame, container: targetFrame)

        if isPresenting {
            container.addSubview(view)
            // 起始态：与卡片逐像素重合（无 translation），只动 transform/alpha/corner。
            view.frame = targetFrame
            view.layer.anchorPoint = CGPoint(x: anchor.x, y: anchor.y)
            view.transform = CGAffineTransform(scaleX: geom.scaleX, y: geom.scaleY)
            view.alpha = 0
            view.layer.cornerRadius = cornerRadius
            view.layer.masksToBounds = true

            let animator = UIViewPropertyAnimator(duration: 1, timingParameters: UISpringTimingParameters.diarySpring())
            animator.addAnimations {
                view.transform = .identity
                view.alpha = 1
                view.layer.cornerRadius = 0
            }
            animator.addCompletion { _ in
                view.layer.anchorPoint = CGPoint(x: 0.5, y: 0.5)
                view.layer.cornerRadius = 0
                view.layer.masksToBounds = false
                context.completeTransition(!context.transitionWasCancelled)
            }
            animator.startAnimation()
        } else {
            view.layer.anchorPoint = CGPoint(x: anchor.x, y: anchor.y)
            let animator = UIViewPropertyAnimator(duration: 1, timingParameters: UISpringTimingParameters.diarySpring())
            animator.addAnimations {
                view.transform = CGAffineTransform(scaleX: geom.scaleX, y: geom.scaleY)
                view.alpha = 0
                view.layer.cornerRadius = self.cornerRadius
                view.layer.masksToBounds = true
            }
            animator.addCompletion { _ in
                view.transform = .identity
                view.alpha = 1
                view.layer.anchorPoint = CGPoint(x: 0.5, y: 0.5)
                context.completeTransition(!context.transitionWasCancelled)
            }
            animator.startAnimation()
        }
    }
}

// MARK: - 交互式 dismiss（跟手 + 速度连续交接）

/// 自定义 `UIViewControllerInteractiveTransitioning`：
/// 持有一个**暂停的**弹簧 animator，手势期间直接改 `fractionComplete`（跟手、逐帧只动 layer），
/// 松手时用 `continueAnimation(withTimingParameters:velocity:)` 把末帧速度交给弹簧 —— 这是「无硬跳变」的核心。
public final class CardDismissInteractiveController: NSObject, UIViewControllerInteractiveTransitioning {
    private weak var context: UIViewControllerContextTransitioning?
    private var animator: UIViewPropertyAnimator?
    private let cardFrame: CGRect
    private let cornerRadius: CGFloat

    public init(cardFrame: CGRect, cornerRadius: CGFloat = MotionSpec.cornerRadius) {
        self.cardFrame = cardFrame
        self.cornerRadius = cornerRadius
        super.init()
    }

    public var wantsInteractiveStart: Bool { true }

    public func startInteractiveTransition(_ transitionContext: UIViewControllerContextTransitioning) {
        self.context = transitionContext
        guard let vc = transitionContext.viewController(forKey: .from) else {
            transitionContext.completeTransition(false)
            return
        }
        let view = vc.view!
        let targetFrame = transitionContext.finalFrame(for: vc)
        let geom = ContainerGeometry.startReach(card: cardFrame, container: targetFrame)
        let anchor = ContainerGeometry.anchor(card: cardFrame, container: targetFrame)

        view.layer.anchorPoint = CGPoint(x: anchor.x, y: anchor.y)
        view.layer.masksToBounds = true

        let animator = UIViewPropertyAnimator(duration: 1, timingParameters: UISpringTimingParameters.diarySpring())
        animator.addAnimations {
            view.transform = CGAffineTransform(scaleX: geom.scaleX, y: geom.scaleY)
            view.alpha = 0
            view.layer.cornerRadius = self.cornerRadius
        }
        animator.addCompletion { [weak self] _ in
            guard let self, let ctx = self.context else { return }
            view.layer.anchorPoint = CGPoint(x: 0.5, y: 0.5)
            ctx.completeTransition(!ctx.transitionWasCancelled)
        }
        // 先启动再暂停，才能进入可 scrub（fractionComplete）的状态。
        animator.startAnimation()
        animator.pauseAnimation()
        self.animator = animator
    }

    /// 手势进行中：直接写进度，不触发任何 layout。
    public func update(_ progress: CGFloat) {
        animator?.fractionComplete = progress.clamped(0, 1)
    }

    /// 松手：velocity 是「进度/秒」，交给弹簧作为初速度，末帧与手势连续。
    public func finish(velocity: CGFloat) {
        guard let animator, let context else { return }
        let shouldFinish = animator.fractionComplete > MotionSpec.dismissProgressThreshold ||
            abs(velocity) > MotionSpec.dismissVelocityThreshold
        let v = CGVector(dx: 0, dy: velocity)
        if shouldFinish {
            context.finishInteractiveTransition()
            animator.continueAnimation(withTimingParameters: UISpringTimingParameters.diarySpring(velocity: v), velocity: v)
        } else {
            context.cancelInteractiveTransition()
            animator.continueAnimation(withTimingParameters: UISpringTimingParameters.diarySpring(velocity: .zero), velocity: .zero)
        }
        self.animator = nil
    }
}

// MARK: - 转场代理 + 手势安装

public final class CardExpandInteractionController: NSObject, UIViewControllerTransitioningDelegate {
    private var dismissInteraction: CardDismissInteractiveController?
    private var cardFrame: CGRect = .zero
    /// 弱引用被 present 出的全屏页；下拉手势开始时对它发起 dismiss。
    private weak var presentedVC: UIViewController?

    public func present(_ vc: UIViewController, from presenter: UIViewController, cardFrame: CGRect) {
        self.cardFrame = cardFrame
        self.presentedVC = vc
        vc.modalPresentationStyle = .custom
        vc.transitioningDelegate = self
        presenter.present(vc, animated: true)
    }

    public func animationController(
        forPresented presented: UIViewController,
        presenting: UIViewController,
        source: UIViewController
    ) -> UIViewControllerAnimatedTransitioning? {
        CardExpandAnimator(isPresenting: true, cardFrame: cardFrame)
    }

    public func animationController(forDismissed dismissed: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        CardExpandAnimator(isPresenting: false, cardFrame: cardFrame)
    }

    public func interactionControllerForDismissal(
        using animator: UIViewControllerAnimatedTransitioning
    ) -> UIViewControllerInteractiveTransitioning? {
        dismissInteraction
    }

    /// 在全屏页根 view 上装下拉手势。手势 began 时才创建交互控制器（UIKit 会在此时回调
    /// `interactionControllerForDismissal`），避免非手势 dismiss 走成交互式。
    public func attachDismissPan(to view: UIView) {
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.delegate = self
        view.addGestureRecognizer(pan)
    }

    @objc private func handlePan(_ pan: UIPanGestureRecognizer) {
        guard let view = pan.view else { return }
        let h = max(view.bounds.height, 1)
        let drag = max(0, pan.translation(in: view).y) / h

        switch pan.state {
        case .began:
            dismissInteraction = CardDismissInteractiveController(cardFrame: cardFrame)
            // 触发系统发起 interactive dismissal；UIKit 随即来取 interactionControllerForDismissal。
            presentedVC?.dismiss(animated: true)

        case .changed:
            dismissInteraction?.update(drag.clamped(0, 1))

        case .ended, .cancelled:
            let velocity = pan.state == .ended ? pan.velocity(in: view).y / h : 0
            dismissInteraction?.finish(velocity: velocity)
            dismissInteraction = nil

        default:
            break
        }
    }
}

extension CardExpandInteractionController: UIGestureRecognizerDelegate {
    public func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer
    ) -> Bool {
        !(other is UIPinchGestureRecognizer)
    }
}

import XCTest
@testable import DiaryMotion

final class MotionTests: XCTestCase {

    // MARK: - 弹簧

    func testSpringIsUnderdampedWithSmallOvershoot() {
        XCTAssertEqual(MotionSpec.damping, 0.8)
        XCTAssertEqual(MotionSpec.stiffness, 200)
        let over = SpringSolver.overshoot()
        XCTAssertGreaterThan(over, 0)
        XCTAssertLessThan(over, 0.05, "ζ=0.8 的过冲应在 2~4% 量级，不能超过 5%")
    }

    func testSpringSettlesWithoutHardJump() {
        let t = SpringSolver.settleDuration()
        XCTAssertGreaterThan(t, 0.15)
        XCTAssertLessThan(t, 0.8, "默认弹簧不应退化成超长 tween")
        // 位置与速度都连续衰减到 0（无硬跳变）。
        let end = SpringSolver.evaluate(offset: 1, velocity: 0, time: CGFloat(t))
        XCTAssertLessThan(abs(end.offset), 0.02)
        XCTAssertLessThan(abs(end.velocity), 0.5)
    }

    func testVelocityHandoffStartsFromGestureVelocity() {
        // 传入初速度后，t=0+ 的速度必须等于传入值 —— 松手不跳变的数学保证。
        let v0: CGFloat = 1.7
        let s = SpringSolver.evaluate(offset: 0.5, velocity: v0, time: 0.0001)
        XCTAssertEqual(s.velocity, v0, accuracy: 0.05)
        XCTAssertEqual(s.offset, 0.5, accuracy: 0.001)
    }

    func testDampingCoefficientConversion() {
        // UIKit 用的是系数 c = 2ζ√(km)，不是 ζ。
        XCTAssertEqual(SpringSolver.dampingCoefficient(), 2 * 0.8 * sqrt(200))
    }

    // MARK: - 两段式进度

    func testContentStaysHiddenDuringGeometryPhase() {
        XCTAssertEqual(ContainerGeometry.contentAlpha(0), 0)
        XCTAssertEqual(ContainerGeometry.contentAlpha(MotionSpec.geomShare * 0.5), 0)
        XCTAssertEqual(ContainerGeometry.contentAlpha(MotionSpec.contentStart), 0)
        XCTAssertGreaterThan(ContainerGeometry.contentAlpha(0.6), 0)
        XCTAssertEqual(ContainerGeometry.contentAlpha(0.76), 1)
        XCTAssertEqual(ContainerGeometry.contentAlpha(1), 1)
    }

    func testBackdropAppearsAfterContent() {
        XCTAssertGreaterThan(MotionSpec.backdropStart, MotionSpec.geomShare)
        XCTAssertEqual(ContainerGeometry.backdropAlpha(0.5), 0)
        XCTAssertEqual(ContainerGeometry.backdropAlpha(MotionSpec.backdropStart), 0)
        XCTAssertGreaterThan(ContainerGeometry.backdropAlpha(MotionSpec.backdropStart + 0.1), 0)
        XCTAssertEqual(ContainerGeometry.backdropAlpha(1), 1)
    }

    func testGeometryIsEasedAndClamped() {
        XCTAssertEqual(ContainerGeometry.geometry(0), 0)
        XCTAssertEqual(ContainerGeometry.geometry(MotionSpec.geomShare), 1)
        XCTAssertEqual(ContainerGeometry.geometry(1), 1)
        XCTAssertEqual(ContainerGeometry.geometry(-1), 0)
        XCTAssertLessThan(ContainerGeometry.geometry(MotionSpec.geomShare * 0.25), 0.25)
    }

    // MARK: - 容器几何（起点必须与卡片重合）

    func testStartReachIsNonUniform() {
        let card = CGRect(x: 0, y: 0, width: 850, height: 300)
        let container = CGRect(x: 0, y: 0, width: 1000, height: 2000)
        let reach = ContainerGeometry.startReach(card: card, container: container)
        XCTAssertEqual(reach.scaleX, 0.85, accuracy: 0.001)
        XCTAssertEqual(reach.scaleY, 0.15, accuracy: 0.001)
    }

    func testReachIsClamped() {
        let tiny = ContainerGeometry.startReach(
            card: CGRect(x: 0, y: 0, width: 1, height: 1),
            container: CGRect(x: 0, y: 0, width: 1000, height: 1000)
        )
        XCTAssertEqual(tiny.scaleX, MotionSpec.reachMin)
        let full = ContainerGeometry.startReach(
            card: CGRect(x: 0, y: 0, width: 1000, height: 1000),
            container: CGRect(x: 0, y: 0, width: 1000, height: 1000)
        )
        XCTAssertEqual(full.scaleX, MotionSpec.reachMax)
    }

    func testAnchorMakesScaledLayerCoincideWithCard() {
        let card = CGRect(x: 100, y: 400, width: 850, height: 300)
        let container = CGRect(x: 0, y: 0, width: 1000, height: 2000)
        let reach = ContainerGeometry.startReach(card: card, container: container)
        let anchor = ContainerGeometry.anchor(card: card, container: container)

        // 以 anchor 缩放 scaleX 后左边缘 = ux·w·(1−sx)，必须等于卡片左边。
        let left = anchor.x * container.width * (1 - reach.scaleX)
        let top = anchor.y * container.height * (1 - reach.scaleY)
        XCTAssertEqual(left, card.minX, accuracy: 0.5)
        XCTAssertEqual(top, card.minY, accuracy: 0.5)
        XCTAssertEqual(container.width * reach.scaleX, card.width, accuracy: 0.5)
        XCTAssertEqual(container.height * reach.scaleY, card.height, accuracy: 0.5)
    }

    func testAnchorHandlesFullscreenAndOffsetContainer() {
        let full = ContainerGeometry.anchor(
            card: CGRect(x: 0, y: 0, width: 1000, height: 1000),
            container: CGRect(x: 0, y: 0, width: 1000, height: 1000)
        )
        XCTAssertEqual(full.x, 0.5)
        XCTAssertEqual(full.y, 0.5)

        let offset = ContainerGeometry.anchor(
            card: CGRect(x: 200, y: 500, width: 500, height: 500),
            container: CGRect(x: 100, y: 200, width: 1000, height: 1000)
        )
        XCTAssertEqual(offset.x, 0.2, accuracy: 0.001)   // (200-100)/(1000-500)
        XCTAssertEqual(offset.y, 0.6, accuracy: 0.001)   // (500-200)/(1000-500)
    }

    func testLayerCornerRadiusCompensatesScale() {
        let r = ContainerGeometry.layerCornerRadius(
            screenRadius: 25,
            scale: CGSize(width: 0.5, height: 0.5)
        )
        XCTAssertEqual(r, 50)   // 图层半径会被 scale 缩，故除以 avg scale
    }
}

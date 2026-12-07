# DiaryMotion — iOS 原生动效模块

自包含的 SwiftUI + UIKit 动效模块，复刻 Android 端「卡片自己撑开成整屏」的交互。
**纯 Swift Package，不依赖 Android 代码。** 本机（Windows）没有 Xcode/Swift 工具链，
源码未在本机编译；请在 macOS + Xcode 15+ 下 `swift build` / `swift test` 验证。

## 目标规格

| 要求 | 实现方式 | 代码位置 |
| --- | --- | --- |
| 弹簧 damping 0.8 / stiffness 200 | 解析解 + UIKit/SwiftUI 弹簧参数（含 c=2ζ√(km) 换算） | `SpringSolver.swift`, `UISpringTimingParameters.diarySpring`, `Animation.diarySpring` |
| 60fps | 只动 `transform / alpha / cornerRadius`（图层合成，不触发 layout）；`MotionSpec.fps=60` | `CardExpandAnimator`, `CardExpandModifier` |
| 跟手交互 | 手势中 `fractionComplete` / `progress` 逐帧直写；松手把末帧速度作为弹簧初速度 | `CardDismissInteractiveController.finish(velocity:)`, `DismissOnDragModifier` |
| 无硬跳变 | 起始值与起始速度都连续（解析保证，有单测） | `SpringSolver.evaluate(offset:velocity:time:)`, `testVelocityHandoffStartsFromGestureVelocity` |
| 全机型适配 | 尺寸全从运行时容器/安全区读取；圆角按 idiom 区分；尊重减弱动效；动态字体收敛 | `ContainerGeometry`, `MotionSpec.cornerRadius(for:)`, `respectingReduceMotion` |

## 核心数学（与 Android 端同构）

- **非等比覆盖面**：`scaleX = 卡片宽/容器宽`、`scaleY = 卡片高/容器高`，各自夹在 `reachMin(0.06) ... reachMax(0.96)`。
  等比缩放在数学上无法让起点矩形与卡片重合（宽比/高比只能取其一），这正是「整个窗口一起打开」的根因。
- **锚点反解**：图层以锚点 `ux` 缩放 `sx` 后左边缘落在 `ux·w·(1−sx)`，令其等于卡片左边 `left` 且宽度 `sx·w = card.width`，
  解得 **`ux = left / (w − card.width)`**（不是卡片中心）。于是 `p=0` 时缩放矩形与卡片逐像素重合，`translation = 0`。
- **两段式进度**：`0→0.42` 只做几何形变、内容 alpha=0（拉伸不可见）；`0.44→0.76` 内容显影；
  `0.60→0.95` 整屏背景最后显影（避免底色抢先铺满）。
- **圆角换算**：图层的 shape 半径随 scale 一起缩，故 `layerRadius = screenRadius / avg(scale)`，屏幕上视觉圆角恒定。

## 接入方式

### SwiftUI

```swift
struct DetailView: View {
    @State private var progress: CGFloat = 0
    let cardRect: CGRect        // 卡片在 global 坐标里的 frame

    var body: some View {
        DetailContent()
            .cardExpand(progress: progress, card: cardRect)
            .dismissOnDrag(progress: $progress) { dismiss() }
            .respectingReduceMotion()
            .onAppear { withAnimation(.diarySpring) { progress = 1 } }
    }
}
```

页签切换 / 层级推进用 `PageTransition.tab` / `.push(forward:)`；按压用 `SpringPressStyle`；
拖拽回弹用 `SpringDraggable`。

### UIKit

```swift
let controller = CardExpandInteractionController()
controller.present(detailVC, from: self, cardFrame: cell.frame)
controller.attachDismissPan(to: detailVC.view)
```

## 单测覆盖

`Tests/DiaryMotionTests/MotionTests.swift`（纯逻辑，无需模拟器）：
弹簧欠阻尼过冲/收敛/速度连续、c 系数换算、两段式显影、几何进度缓动、
非等比覆盖面、边界 clamp、锚点重合推导、图层圆角换算。

## 已知取舍

- 弹簧用解析解描述，UIKit 侧参数通过 `c = 2ζ√(km)` 换算（`UISpringTimingParameters.damping` 是系数不是比值）。
- `dismissOnDrag` 用 `UIScreen.main.bounds.height` 估算位移比例；在 iPad 分屏等场景如要求更精确，
  可把 `h` 改为所在容器高度（模块已把几何核心抽成 `ContainerGeometry`，替换成本低）。

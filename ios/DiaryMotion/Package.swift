// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "DiaryMotion",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "DiaryMotion", targets: ["DiaryMotion"])
    ],
    targets: [
        .target(name: "DiaryMotion"),
        .testTarget(name: "DiaryMotionTests", dependencies: ["DiaryMotion"])
    ]
)

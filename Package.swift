// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "BiteCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "BiteCore", targets: ["BiteCore"]),
    ],
    targets: [
        // Foundation on Linux (the engine tests on CI) cannot unpack zlib data.
        .systemLibrary(name: "CZlib"),
        .target(name: "BiteCore", dependencies: [.target(name: "CZlib", condition: .when(platforms: [.linux]))],
                resources: [.copy("Resources/fish-ranges.bin")]),
        .testTarget(name: "BiteCoreTests", dependencies: ["BiteCore"]),
    ]
)

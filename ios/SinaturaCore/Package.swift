// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "SinaturaCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "SinaturaCore", targets: ["SinaturaCore"])],
    targets: [
        // zlib ships with iOS, macOS and Linux; used to read compressed xref and object streams.
        .systemLibrary(name: "CZlib", path: "Sources/CZlib"),
        .target(name: "SinaturaCore", dependencies: ["CZlib"]),
        .testTarget(name: "SinaturaCoreTests", dependencies: ["SinaturaCore"], exclude: ["Fixtures"]),
    ]
)

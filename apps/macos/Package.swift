// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "PiDeskApp",
    defaultLocalization: "en",
    platforms: [
        .macOS(.v14)
    ],
    products: [
        .executable(name: "PiDeskApp", targets: ["PiDeskApp"])
    ],
    targets: [
        .target(
            name: "CPiDeskFFI",
            path: "Sources/CPiDeskFFI",
            publicHeadersPath: "include"
        ),
        .target(
            name: "PiDeskFFI",
            dependencies: ["CPiDeskFFI"],
            path: "Sources/PiDeskFFI",
            swiftSettings: [.swiftLanguageMode(.v5)]
        ),
        .executableTarget(
            name: "PiDeskApp",
            dependencies: ["PiDeskFFI"],
            path: "Sources/PiDeskApp",
            resources: [
                .process("Resources")
            ],
            linkerSettings: [
                .unsafeFlags(["-LVendor", "-lpidesk_ffi"]),
                .linkedFramework("Security"),
                .linkedFramework("Network"),
                .linkedFramework("CoreFoundation"),
                .linkedFramework("SystemConfiguration")
            ]
        )
    ]
)

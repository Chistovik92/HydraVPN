// swift-tools-version:5.9
// HydraKit — переносимая логика iOS-клиента Hydra (Фаза 12): модели, парсеры ссылок и подписок,
// сборка конфига sing-box, резервная копия, маска ключей. Только Foundation — тесты гоняются
// `swift test` и на macOS, и на Linux, без симулятора.
import Foundation
import PackageDescription

// Slipstream (0.8.7): клиент — статическая библиотека SlipstreamNative.xcframework, которую собирает
// scripts/build-slipstream-mobile.sh ios и линкует только расширение HydraTunnel. Пакет её не видит,
// поэтому наличие библиотеки определяется по файлу: он есть — протокол в приложении доступен
// (движок .socksBridge), нет — скрыт, как движок без бинарника в stub-сборках Android. Сборка пакета
// (и его тесты) без библиотеки работает как раньше.
let manifestDir = #filePath.split(separator: "/").dropLast().joined(separator: "/")
let hasSlipstream = FileManager.default.fileExists(atPath: manifestDir + "/../../Frameworks/SlipstreamNative.xcframework")

let package = Package(
    name: "HydraKit",
    platforms: [.iOS(.v17), .macOS(.v13)],
    products: [
        .library(name: "HydraKit", targets: ["HydraKit"]),
    ],
    targets: [
        .target(name: "HydraKit", swiftSettings: hasSlipstream ? [.define("HYDRA_SLIPSTREAM")] : []),
        .testTarget(name: "HydraKitTests", dependencies: ["HydraKit"]),
    ]
)

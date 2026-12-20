import SwiftUI
import NetworkExtension
import Shared

struct ContentView: UIViewControllerRepresentable {
    private static let appGroupSuite = "group.com.mariaray.ios"
    private static let tunnelActiveKey = "tunnel_active"

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIViewController(context: Context) -> UIViewController {
        context.coordinator.startObserving()

        return MariaRayIosBridgeKt.MainViewController(
            isTunnelConnectedProvider: {
                let connected = UserDefaults(suiteName: Self.appGroupSuite)?.bool(forKey: Self.tunnelActiveKey) ?? false
                return KotlinBoolean(bool: connected)
            },
            onToggleTunnel: { rawUri, singBoxJson in
                let defaults = UserDefaults(suiteName: Self.appGroupSuite)
                defaults?.set(rawUri, forKey: "active_proxy_uri")
                defaults?.set(singBoxJson, forKey: "active_singbox_json")

                NETunnelProviderManager.loadAllFromPreferences { managers, loadError in
                    guard loadError == nil else {
                        defaults?.set(false, forKey: Self.tunnelActiveKey)
                        return
                    }
                    let manager = managers?.first ?? NETunnelProviderManager()
                    let status = manager.connection.status
                    let isCurrentlyUp = status == .connected || status == .connecting || status == .reasserting

                    if !isCurrentlyUp {
                        let proto = NETunnelProviderProtocol()
                        proto.providerBundleIdentifier = "com.mariaray.ios.tunnel"
                        proto.serverAddress = "MariaRay Core"
                        proto.providerConfiguration = [
                            "rawUri": rawUri,
                            "singBoxJson": singBoxJson
                        ]
                        manager.protocolConfiguration = proto
                        manager.localizedDescription = "MariaRay Tunnel"
                        manager.isEnabled = true
                        manager.saveToPreferences { saveError in
                            guard saveError == nil else {
                                defaults?.set(false, forKey: Self.tunnelActiveKey)
                                return
                            }
                            manager.loadFromPreferences { reloadError in
                                guard reloadError == nil else {
                                    defaults?.set(false, forKey: Self.tunnelActiveKey)
                                    return
                                }
                                do {
                                    try manager.connection.startVPNTunnel()
                                    defaults?.set(true, forKey: Self.tunnelActiveKey)
                                } catch {
                                    defaults?.set(false, forKey: Self.tunnelActiveKey)
                                }
                            }
                        }
                    } else {
                        manager.connection.stopVPNTunnel()
                        defaults?.set(false, forKey: Self.tunnelActiveKey)
                    }
                }
            },
            onShareText: { text in
                DispatchQueue.main.async {
                    let av = UIActivityViewController(activityItems: [text], applicationActivities: nil)
                    if let scene = UIApplication.shared.connectedScenes
                        .compactMap({ $0 as? UIWindowScene })
                        .first,
                       let root = scene.windows.first(where: { $0.isKeyWindow })?.rootViewController ?? scene.windows.first?.rootViewController {
                        var presenter = root
                        while let next = presenter.presentedViewController {
                            presenter = next
                        }
                        if let popover = av.popoverPresentationController {
                            popover.sourceView = presenter.view
                            popover.sourceRect = CGRect(
                                x: presenter.view.bounds.midX,
                                y: presenter.view.bounds.midY,
                                width: 0,
                                height: 0
                            )
                            popover.permittedArrowDirections = []
                        }
                        presenter.present(av, animated: true)
                    }
                }
            }
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}

    final class Coordinator {
        private var statusObserver: NSObjectProtocol?

        func startObserving() {
            syncCurrentStatus()
            guard statusObserver == nil else { return }
            statusObserver = NotificationCenter.default.addObserver(
                forName: .NEVPNStatusDidChange,
                object: nil,
                queue: .main
            ) { notification in
                if let connection = notification.object as? NEVPNConnection {
                    let active = connection.status == .connected || connection.status == .connecting || connection.status == .reasserting
                    UserDefaults(suiteName: ContentView.appGroupSuite)?.set(active, forKey: ContentView.tunnelActiveKey)
                } else {
                    self.syncCurrentStatus()
                }
            }
        }

        private func syncCurrentStatus() {
            NETunnelProviderManager.loadAllFromPreferences { managers, _ in
                let status = managers?.first?.connection.status ?? .disconnected
                let active = status == .connected || status == .connecting || status == .reasserting
                UserDefaults(suiteName: ContentView.appGroupSuite)?.set(active, forKey: ContentView.tunnelActiveKey)
            }
        }

        deinit {
            if let observer = statusObserver {
                NotificationCenter.default.removeObserver(observer)
            }
        }
    }
}

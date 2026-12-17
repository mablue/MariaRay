import SwiftUI
import NetworkExtension
import Shared

struct ContentView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        return MariaRayIosBridgeKt.MainViewController(
            isTunnelConnectedProvider: {
                let connected = UserDefaults(suiteName: "group.com.mariaray.ios")?.bool(forKey: "tunnel_active") ?? false
                return KotlinBoolean(bool: connected)
            },
            onToggleTunnel: { rawUri, singBoxJson in
                let defaults = UserDefaults(suiteName: "group.com.mariaray.ios")
                defaults?.set(rawUri, forKey: "active_proxy_uri")
                defaults?.set(singBoxJson, forKey: "active_singbox_json")
                let currentlyActive = defaults?.bool(forKey: "tunnel_active") ?? false
                let nextActive = !currentlyActive
                defaults?.set(nextActive, forKey: "tunnel_active")

                NETunnelProviderManager.loadAllFromPreferences { managers, _ in
                    let manager = managers?.first ?? NETunnelProviderManager()
                    if nextActive {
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
                        manager.saveToPreferences { err in
                            if err == nil {
                                manager.loadFromPreferences { _ in
                                    try? manager.connection.startVPNTunnel()
                                }
                            }
                        }
                    } else {
                        manager.connection.stopVPNTunnel()
                    }
                }
            },
            onShareText: { text in
                DispatchQueue.main.async {
                    let av = UIActivityViewController(activityItems: [text], applicationActivities: nil)
                    if let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
                       let root = scene.windows.first?.rootViewController {
                        root.present(av, animated: true)
                    }
                }
            }
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

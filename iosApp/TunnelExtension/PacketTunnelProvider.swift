import NetworkExtension
import Shared

final class PacketTunnelProvider: NEPacketTunnelProvider {
    override func startTunnel(options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void) {
        let protoConfig = (protocolConfiguration as? NETunnelProviderProtocol)?.providerConfiguration
        let defaults = UserDefaults(suiteName: "group.com.mariaray.ios")
        let rawUri = (protoConfig?["rawUri"] as? String) ?? defaults?.string(forKey: "active_proxy_uri") ?? ""
        let resolvedConfig = (protoConfig?["singBoxJson"] as? String)
            ?? MariaRayIosBridge.shared.buildSingBoxTunnelConfig(
                rawUri: rawUri,
                socksPort: 10808,
                utlsFingerprint: "chrome",
                routingModeName: "SMART_BYPASS"
            )

        guard let configJson = resolvedConfig, !configJson.isEmpty else {
            completionHandler(NSError(domain: "com.mariaray.ios.tunnel", code: 1, userInfo: [
                NSLocalizedDescriptionKey: "Missing valid proxy configuration for MariaRay tunnel"
            ]))
            return
        }

        defaults?.set(configJson, forKey: "active_singbox_json")

        let settings = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: "127.0.0.1")
        settings.mtu = 1400

        let ipv4 = NEIPv4Settings(addresses: ["172.19.0.1"], subnetMasks: ["255.255.255.252"])
        ipv4.includedRoutes = [NEIPv4Route.default()]
        settings.ipv4Settings = ipv4

        let dns = NEDNSSettings(servers: ["1.1.1.1", "8.8.8.8"])
        settings.dnsSettings = dns

        let proxy = NEProxySettings()
        proxy.httpEnabled = true
        proxy.httpServer = NEProxyServer(address: "127.0.0.1", port: 10808)
        proxy.httpsEnabled = true
        proxy.httpsServer = NEProxyServer(address: "127.0.0.1", port: 10808)
        settings.proxySettings = proxy

        setTunnelNetworkSettings(settings) { error in
            completionHandler(error)
        }
    }

    override func stopTunnel(with reason: NEProviderStopReason, completionHandler: @escaping () -> Void) {
        UserDefaults(suiteName: "group.com.mariaray.ios")?.set(false, forKey: "tunnel_active")
        completionHandler()
    }
}

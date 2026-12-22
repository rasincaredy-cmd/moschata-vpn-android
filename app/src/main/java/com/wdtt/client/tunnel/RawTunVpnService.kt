package com.wdtt.client

import android.content.Intent
import android.content.pm.PackageManager
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * VpnService для raw-IP режима (без WireGuard): TUN устанавливается сам и
 * отдаётся напрямую в go_client через [TunFdBridge].
 */
class RawTunVpnService : VpnService() {
    @Volatile
    private var tunFd: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Управляет TunnelManager; сервис — просто держатель VpnService.
        return START_STICKY
    }

    override fun onRevoke() {
        Log.w(TAG, "Raw VPN revoked")
        TunnelManager.onRawTunRevoked()
        stopSelf()
    }

    override fun onDestroy() {
        closeTun()
        instance = null
        super.onDestroy()
    }

    /** Поднимает TUN с параметрами из RAWCONF. */
    fun establish(ip: String, dnsCsv: String, mtu: Int): ParcelFileDescriptor {
        diag("establish() start: ip=$ip mtu=$mtu dnsCsv=$dnsCsv")
        diag("Android: SDK=${Build.VERSION.SDK_INT} release=${Build.VERSION.RELEASE} manufacturer=${Build.MANUFACTURER} model=${Build.MODEL}")

        val prepareResult = prepare(this)
        if (prepareResult != null) {
            diag("VpnService.prepare() returned non-null intent — VPN permission NOT granted: $prepareResult", isError = true)
            error("android: missing vpn permission")
        }
        diag("VpnService.prepare() OK — permission already granted")

        val builder = Builder()
        runCatching {
            builder.setSession("Moschata VPN")
            diag("Builder.setSession OK")
        }.onFailure { diag("Builder.setSession FAILED: ${it}", isError = true) }

        runCatching {
            builder.setMtu(mtu)
            diag("Builder.setMtu($mtu) OK")
        }.onFailure { diag("Builder.setMtu($mtu) FAILED: ${it}", isError = true) }

        runCatching {
            builder.addAddress(ip, 32)
            diag("Builder.addAddress($ip/32) OK")
        }.onFailure { diag("Builder.addAddress($ip/32) FAILED: ${it}", isError = true) }

        // setMetered() тоже НЕ вызывается — оставляем минимальный набор
        // Builder-вызовов.
        // allowBypass() НЕ вызывается — намеренно. Он разрешает системе/
        // приложениям обходить этот VPN через Socket.protect(), даже без
        // системного тумблера "Заблокировать соединения без VPN". С
        // allowBypass() на некоторых устройствах/прошивках реальный
        // browser-трафик мог полностью обходить туннель (IP клиента вместо
        // IP сервера), при этом addRoute(0.0.0.0/0) технически применялся
        // корректно.
        diag("Builder.allowBypass() НЕ вызывается (полный туннель без обхода)")

        val dnsServers = dnsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        diag("DNS servers to add: $dnsServers")
        for (dnsServer in dnsServers) {
            runCatching {
                builder.addDnsServer(dnsServer)
                diag("Builder.addDnsServer($dnsServer) OK")
            }.onFailure { diag("Builder.addDnsServer($dnsServer) FAILED: ${it}", isError = true) }
        }

        val rules = runBlocking(Dispatchers.IO) {
            val store = SettingsStore(applicationContext)
            store.migrateLegacyWhitelistMode()
            store.directRules.first()
        }
        val installed = rules.apps.filter { it != packageName && isInstalled(it) }.toSet()
        if (rules.whitelist) {
            check(installed.isNotEmpty()) { "Выберите приложения для VPN" }
            installed.forEach { builder.addAllowedApplication(it) }
        } else {
            (installed + packageName).forEach { builder.addDisallowedApplication(it) }
        }
        val routes = BypassRoutes.buildAllowedIps(rules.raw, applicationContext, compact = Build.VERSION.SDK_INT >= 33)
        if (Build.VERSION.SDK_INT >= 33) {
            // Android resolves the longest prefix first. No allowBypass() or widened ranges.
            builder.addRoute("0.0.0.0", 0)
            for (net in routes.excludedNetworks) {
                builder.excludeRoute(IpPrefix(AppDnsResolver.ipv4ToInet(net.network), net.prefixLen))
            }
        } else {
            routes.allowedIps.split(',').forEach {
                val cidr = it.trim()
                builder.addRoute(cidr.substringBefore('/'), cidr.substringAfter('/').toInt())
            }
        }

        closeTun()
        diag("Calling Builder.establish()...")
        val pfd = try {
            builder.establish()
        } catch (e: Exception) {
            diag("Builder.establish() THREW: ${e.javaClass.simpleName}: ${e.message}", isError = true)
            throw e
        }
        if (pfd == null) {
            diag("Builder.establish() returned NULL — Android denied/failed VPN interface creation", isError = true)
            error("android: VpnService.Builder.establish() failed")
        }
        tunFd = pfd
        AppliedRules.current.value = AppliedRules(rules, installed, routes)
        diag("Raw TUN established OK: fd=${pfd.fd} ip=$ip mtu=$mtu")
        Log.i(TAG, "Raw TUN established fd=${pfd.fd} ip=$ip mtu=$mtu")
        return pfd
    }

    private fun diag(message: String, isError: Boolean = false) {
        Log.i(TAG, message)
        runCatching { TunnelManager.addRawDiagLog(message, isError) }
    }

    private fun isInstalled(pkg: String): Boolean = try {
        packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun closeTun() {
        runCatching { tunFd?.close() }
        tunFd = null
    }

    fun currentTunFd(): ParcelFileDescriptor? = tunFd

    companion object {
        private const val TAG = "RawTunVpnService"

        @Volatile
        var instance: RawTunVpnService? = null
            private set
    }
}

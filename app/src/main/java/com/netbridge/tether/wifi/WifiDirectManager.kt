package com.netbridge.tether.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper

class WifiDirectManager(private val context: Context) {

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), null)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("netbridge_prefs", Context.MODE_PRIVATE)

    @SuppressLint("MissingPermission")
    fun startGroup(
        onSuccess: (ssid: String, password: String, ownerIp: String) -> Unit,
        onError: (String) -> Unit
    ) {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            onError("Wi-Fi Direct не поддерживается на этом устройстве")
            return
        }

        val generatedSsid = "DIRECT-NB-NetBridge"
        val generatedPass = getOrCreatePassphrase()

        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                fetchGroupInfoWithRetry(
                    mgr = mgr,
                    ch = ch,
                    fallbackSsid = generatedSsid,
                    fallbackPass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) generatedPass else "",
                    attemptsLeft = 6,
                    onSuccess = onSuccess,
                    onError = onError
                )
            }

            override fun onFailure(reason: Int) {
                if (reason == WifiP2pManager.BUSY) {
                    mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            createGroupInternal(mgr, ch, generatedSsid, generatedPass, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    fetchGroupInfoWithRetry(
                                        mgr = mgr,
                                        ch = ch,
                                        fallbackSsid = generatedSsid,
                                        fallbackPass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) generatedPass else "",
                                        attemptsLeft = 6,
                                        onSuccess = onSuccess,
                                        onError = onError
                                    )
                                }

                                override fun onFailure(r: Int) {
                                    onError(mapP2pError(r))
                                }
                            })
                        }

                        override fun onFailure(r: Int) {
                            onError(mapP2pError(reason))
                        }
                    })
                } else {
                    onError(mapP2pError(reason))
                }
            }
        }

        createGroupInternal(mgr, ch, generatedSsid, generatedPass, listener)
    }

    @SuppressLint("MissingPermission")
    private fun createGroupInternal(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        ssid: String,
        passphrase: String,
        listener: WifiP2pManager.ActionListener
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val config = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(passphrase)
                .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_2GHZ)
                .build()
            mgr.createGroup(ch, config, listener)
        } else {
            mgr.createGroup(ch, listener)
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchGroupInfoWithRetry(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        fallbackSsid: String,
        fallbackPass: String,
        attemptsLeft: Int,
        onSuccess: (ssid: String, password: String, ownerIp: String) -> Unit,
        onError: (String) -> Unit
    ) {
        mgr.requestGroupInfo(ch) { group ->
            val ssid = group?.networkName?.takeIf { it.isNotBlank() }
            val pass = group?.passphrase?.takeIf { it.isNotBlank() }

            if (ssid != null && pass != null) {
                onSuccess(ssid, pass, "192.168.49.1")
            } else if (attemptsLeft > 0) {
                handler.postDelayed({
                    fetchGroupInfoWithRetry(
                        mgr = mgr,
                        ch = ch,
                        fallbackSsid = fallbackSsid,
                        fallbackPass = fallbackPass,
                        attemptsLeft = attemptsLeft - 1,
                        onSuccess = onSuccess,
                        onError = onError
                    )
                }, 400L)
            } else if (fallbackPass.isNotEmpty()) {
                onSuccess(ssid ?: fallbackSsid, fallbackPass, "192.168.49.1")
            } else {
                onError("Не удалось получить пароль Wi-Fi Direct группы")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {}
            override fun onFailure(reason: Int) {}
        })
    }

    private fun getOrCreatePassphrase(): String {
        val saved = prefs.getString("wifi_direct_pass", null)
        if (!saved.isNullOrBlank() && saved.length >= 8) return saved
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        val created = (1..10).map { chars.random() }.joinToString("")
        prefs.edit().putString("wifi_direct_pass", created).apply()
        return created
    }

    private fun mapP2pError(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct не поддерживается"
        WifiP2pManager.BUSY -> "Wi-Fi занят. Попробуйте выключить и снова включить Wi-Fi"
        else -> "Ошибка запуска Wi-Fi Direct (код $reason). Проверьте, включён ли Wi-Fi"
    }
}

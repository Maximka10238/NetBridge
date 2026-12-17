package com.netbridge.tether.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper

class WifiDirectManager(context: Context) {

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), null)
    private val handler = Handler(Looper.getMainLooper())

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

        mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
        val generatedSsid = "DIRECT-NB-NetBridge"
        val generatedPass = generatePassphrase()

        val listener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                fetchGroupInfo(mgr, ch, onSuccess, onError)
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
                    // Try reading existing group info or recreating after removeGroup
                    mgr.requestGroupInfo(ch) { group ->
                        if (group != null && !group.networkName.isNullOrBlank()) {
                            onSuccess(
                                group.networkName,
                                group.passphrase ?: "",
                                "192.168.49.1"
                            )
                        } else {
                            mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                    mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            createGroupInternal(mgr, ch, generatedSsid, generatedPass, object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                                        override fun onSuccess() {
                                            fetchGroupInfo(mgr, ch, onSuccess, onError)
                                        }

                                        override fun onFailure(r: Int) {
                                            onError(mapP2pError(r))
                                        }
                                    })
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
                                    onError(mapP2pError(reason))
                                    onError(mapP2pError(r))
                                }
                            })
                        }
                    }

                        override fun onFailure(r: Int) {
                            onError(mapP2pError(reason))
                        }
                    })
                } else {
                    onError(mapP2pError(reason))
                }
            }
        })
        }

        createGroupInternal(mgr, ch, generatedSsid, generatedPass, listener)
    }

    @SuppressLint("MissingPermission")
    private fun fetchGroupInfo(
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
            if (group != null) {
                onSuccess(
                    group.networkName ?: "DIRECT-NetBridge",
                    group.passphrase ?: "",
                    "192.168.49.1"
                )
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
                onError("Не удалось получить параметры Wi-Fi Direct группы")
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

    private fun generatePassphrase(): String {
        val chars = "abcdefghjkmnpqrstuvwxyz23456789"
        return (1..10).map { chars.random() }.joinToString("")
    }

    private fun mapP2pError(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct не поддерживается"
        WifiP2pManager.BUSY -> "Wi-Fi занят. Попробуйте выключить и снова включить Wi-Fi"
        else -> "Ошибка запуска Wi-Fi Direct (код $reason). Проверьте, включён ли Wi-Fi"
    }
}

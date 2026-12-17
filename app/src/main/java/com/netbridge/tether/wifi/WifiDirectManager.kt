package com.netbridge.tether.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper

class WifiDirectManager(context: Context) {

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), null)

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
            override fun onSuccess() {
                fetchGroupInfo(mgr, ch, onSuccess, onError)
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
                                override fun onSuccess() {
                                    mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                                        override fun onSuccess() {
                                            fetchGroupInfo(mgr, ch, onSuccess, onError)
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
                        }
                    }
                } else {
                    onError(mapP2pError(reason))
                }
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun fetchGroupInfo(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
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
            } else {
                onError("Не удалось получить параметры Wi-Fi Direct группы")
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

    private fun mapP2pError(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct не поддерживается"
        WifiP2pManager.BUSY -> "Wi-Fi занят. Попробуйте выключить и снова включить Wi-Fi"
        else -> "Ошибка запуска Wi-Fi Direct (код $reason). Проверьте, включён ли Wi-Fi"
    }
}

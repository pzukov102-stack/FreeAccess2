package ru.freeaccess.app

import android.app.Activity
import android.net.VpnService
import android.os.Bundle
import android.content.Intent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config

class MainActivity : Activity() {

    private lateinit var backend: GoBackend
    private lateinit var status: TextView

    private var pendingConfig: Config? = null

    private val tunnel = object : Tunnel {
        override fun getName() = "FreeAccess"

        override fun onStateChange(newState: Tunnel.State) {
        }
    }

    companion object {
        private const val REQUEST_CONFIG = 100
        private const val REQUEST_VPN = 101
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        backend = GoBackend(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }

        status = TextView(this).apply {
            text = "FreeAccess готов"
            textSize = 22f
        }

        val importButton = Button(this).apply {
            text = "Выбрать конфигурацию"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                startActivityForResult(intent, REQUEST_CONFIG)
            }
        }

        val connectButton = Button(this).apply {
            text = "Подключить"
            setOnClickListener {
                connectVpn()
            }
        }

        val disconnectButton = Button(this).apply {
            text = "Отключить"
            setOnClickListener {
                disconnectVpn()
            }
        }

        layout.addView(status)
        layout.addView(importButton)
        layout.addView(connectButton)
        layout.addView(disconnectButton)

        setContentView(layout)
    }

    private fun connectVpn() {
        val config = pendingConfig

        if (config == null) {
            Toast.makeText(this, "Сначала выберите конфигурацию", Toast.LENGTH_LONG).show()
            return
        }

        val permission = VpnService.prepare(this)

        if (permission != null) {
            startActivityForResult(permission, REQUEST_VPN)
        } else {
            startTunnel()
        }
    }

    private fun startTunnel() {
        val config = pendingConfig ?: return

        try {
            backend.setState(tunnel, Tunnel.State.UP, config)
            status.text = "VPN подключён"
        } catch (e: Exception) {
            status.text = "Ошибка подключения"
            Toast.makeText(this, e.message ?: "Ошибка VPN", Toast.LENGTH_LONG).show()
        }
    }

    private fun disconnectVpn() {
        try {
            backend.setState(tunnel, Tunnel.State.DOWN, null)
            status.text = "VPN отключён"
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "Ошибка отключения", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (resultCode != RESULT_OK) return

        when (requestCode) {
            REQUEST_CONFIG -> {
                val uri = data?.data ?: return

                try {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        pendingConfig = Config.parse(stream)
                    }

                    status.text = "Конфигурация загружена"
                } catch (e: Exception) {
                    status.text = "Ошибка конфигурации"
                    Toast.makeText(this, e.message ?: "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
                }
            }

            REQUEST_VPN -> {
                startTunnel()
            }
        }
    }
}

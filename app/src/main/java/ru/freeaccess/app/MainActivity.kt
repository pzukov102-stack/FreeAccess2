package ru.freeaccess.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.wireguard.android.backend.Backend
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var configText: EditText
    private lateinit var connectButton: Button
    private var backend: Backend? = null
    private var activeTunnel: AppTunnel? = null
    private var isUp = false

    companion object {
        private const val REQUEST_VPN_PERMISSION = 501
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        backend = GoBackend(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 24)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        root.addView(TextView(this).apply {
            text = "FreeAccess 2.0"
            textSize = 28f
            gravity = Gravity.CENTER
        }, matchWrap())

        root.addView(TextView(this).apply {
            text = "VPN-клиент WireGuard"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 20)
        }, matchWrap())

        status = TextView(this).apply {
            text = "Статус: отключено"
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 16)
        }
        root.addView(status, matchWrap())

        configText = EditText(this).apply {
            hint = "Вставьте сюда конфигурацию WireGuard"
            minLines = 8
            gravity = Gravity.TOP or Gravity.START
            textSize = 13f
            setTextIsSelectable(true)
        }
        root.addView(configText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        root.addView(Button(this).apply {
            text = "Импортировать файл .conf"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, 502)
            }
        }, matchWrap())

        connectButton = Button(this).apply {
            text = "Подключить"
            setOnClickListener { onConnectClicked() }
        }
        root.addView(connectButton, matchWrap())

        root.addView(TextView(this).apply {
            text = "Нужен действующий файл конфигурации WireGuard (.conf) от доверенного провайдера или администратора сети. В приложении нет встроенных серверов. Не импортируйте неизвестные конфигурации: оператор узла может видеть часть метаданных вашего трафика."
            textSize = 12f
            setPadding(0, 18, 0, 0)
        }, matchWrap())

        setContentView(root)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private var pendingConfig: Config? = null

    @Deprecated("Use Activity Result APIs in production")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN_PERMISSION) {
            if (resultCode == RESULT_OK) pendingConfig?.let { startTunnel(it) }
            else Toast.makeText(this, "Разрешение VPN не предоставлено", Toast.LENGTH_SHORT).show()
            pendingConfig = null
            return
        }
        if (requestCode == 502 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openInputStream(uri)?.use {
                    configText.setText(it.bufferedReader().readText())
                }
                Toast.makeText(this, "Конфигурация загружена", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun onConnectClicked() {
        if (isUp) {
            setStatus("Отключение…")
            executor.execute {
                try {
                    activeTunnel?.let { backend?.setState(it, Tunnel.State.DOWN, null) }
                    isUp = false
                    runOnUiThread {
                        status.text = "Статус: отключено"
                        connectButton.text = "Подключить"
                    }
                } catch (e: Exception) {
                    showError("Не удалось отключить туннель: ${e.message}")
                }
            }
            return
        }

        val raw = configText.text.toString().trim()
        if (raw.isEmpty()) {
            Toast.makeText(this, "Сначала импортируйте .conf или вставьте конфигурацию", Toast.LENGTH_LONG).show()
            return
        }

        try {
            val config = Config.parse(raw.byteInputStream())
            val intent = GoBackend.VpnService.prepare(this)
            if (intent != null) {
                pendingConfig = config
                startActivityForResult(intent, REQUEST_VPN_PERMISSION)
            } else {
                startTunnel(config)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка конфигурации: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private var pendingConfig: Config? = null

    @Deprecated("Use Activity Result APIs in production")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_VPN_PERMISSION) {
            if (resultCode == RESULT_OK) pendingConfig?.let { startTunnel(it) }
            else Toast.makeText(this, "Разрешение VPN не предоставлено", Toast.LENGTH_SHORT).show()
            pendingConfig = null
            return
        }
        if (requestCode == 502 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.openInputStream(uri)?.use {
                    configText.setText(it.bufferedReader().readText())
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun startTunnel(config: Config) {
        setStatus("Подключение…")
        executor.execute {
            try {
                val tunnel = activeTunnel ?: AppTunnel("FreeAccess")
                activeTunnel = tunnel
                backend?.setState(tunnel, Tunnel.State.UP, config)
                isUp = true
                runOnUiThread {
                    status.text = "Статус: подключено"
                    connectButton.text = "Отключить"
                }
            } catch (e: Exception) {
                isUp = false
                showError("Ошибка подключения: ${e.message}")
            }
        }
    }

    private fun setStatus(value: String) = runOnUiThread { status.text = value }

    private fun showError(message: String) = runOnUiThread {
        status.text = "Статус: ошибка"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private class AppTunnel(private val tunnelName: String) : Tunnel {
        override fun getName(): String = tunnelName
        override fun onStateChange(newState: Tunnel.State) {}
    }
}

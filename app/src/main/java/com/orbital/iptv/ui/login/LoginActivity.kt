package com.orbital.iptv.ui.login

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.orbital.iptv.data.model.ServerProfile
import com.orbital.iptv.data.repository.XtreamRepository
import com.orbital.iptv.databinding.ActivityLoginBinding
import com.orbital.iptv.ui.home.HomeActivity
import com.orbital.iptv.ui.tv.TvModeActivity
import com.orbital.iptv.utils.PrefsManager
import kotlinx.coroutines.launch
import com.orbital.iptv.utils.ThemeManager
import com.orbital.iptv.R

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val repository = XtreamRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        }

        val skipAuto = intent.getBooleanExtra("skip_auto", false)
        if (!skipAuto && PrefsManager.hasCredentials(this)) {
            startHomeActivity()
            return
        }

        // Loading the theme here also records the first-run default (see ThemeManager.load).
        ThemeManager.load(this)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefillForm()
        setupClickListeners()
        setupKeyboardOnFocus()
        animateIn()
       startWebSetupServer()
    }

    private fun prefillForm() {
        val profile = PrefsManager.getActiveProfile(this)
        if (profile != null) {
            binding.etServerUrl.setText(profile.serverUrl)
            binding.etUsername.setText(profile.username)
            binding.etPassword.setText(profile.password)
        }
        // Suggest a default profile name
        val count = PrefsManager.getProfiles(this).size
        binding.etProfileName.hint = if (count == 0) "My Server" else "Server ${count + 1}"
    }

    private fun setupKeyboardOnFocus() {
        listOf(binding.etProfileName, binding.etServerUrl, binding.etUsername, binding.etPassword).forEach { et ->
            et.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) view.postDelayed({ showKeyboard(view) }, 200)
            }
            et.setOnClickListener { view -> showKeyboard(view) }
        }

        // Fire TV / Android TV on-screen keyboards capture D-pad up/down for their own key
        // grid, so D-pad focus search alone can't escape a field once the IME is open. Wire
        // the keyboard's Next/Done action explicitly so it always advances focus.
        binding.etProfileName.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) { binding.etServerUrl.requestFocus(); true } else false
        }
        binding.etServerUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) { binding.etUsername.requestFocus(); true } else false
        }
        binding.etUsername.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) { binding.etPassword.requestFocus(); true } else false
        }
        binding.etPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { binding.btnConnect.performClick(); true } else false
        }
    }

    private fun showKeyboard(view: View) {
        view.requestFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.windowInsetsController?.show(android.view.WindowInsets.Type.ime())
        } else {
            @Suppress("DEPRECATION")
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(view, InputMethodManager.SHOW_FORCED)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
            val focused = currentFocus
            if (focused is EditText) showKeyboard(focused)
        }
        return super.dispatchKeyEvent(event)
    }

    private fun setupClickListeners() {
        binding.btnConnect.setOnClickListener {
            val url  = binding.etServerUrl.text.toString().trim()
            val user = binding.etUsername.text.toString().trim()
            val pass = binding.etPassword.text.toString().trim()
            val name = binding.etProfileName.text.toString().trim().ifEmpty {
                binding.etProfileName.hint.toString()
            }

            if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
                binding.tvError.text = "PLEASE FILL IN ALL FIELDS"
                binding.tvError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            authenticate(url, user, pass, name)
        }
    }

    private fun authenticate(url: String, username: String, password: String, name: String) {
        binding.btnConnect.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE
        binding.tvError.visibility = View.GONE
        binding.tvStatus.text = "CONNECTING..."

        lifecycleScope.launch {
            val result = repository.authenticate(url, username, password)
            result.fold(
                onSuccess = {
                    val profile = ServerProfile(name = name, serverUrl = url, username = username, password = password)
                    PrefsManager.saveProfile(this@LoginActivity, profile)
                    PrefsManager.setActiveProfile(this@LoginActivity, profile.id)
                    binding.tvStatus.text = "AUTHENTICATION SUCCESSFUL"
                    startHomeActivity()
                },
                onFailure = { error ->
                    binding.btnConnect.isEnabled = true
                    binding.progressBar.visibility = View.GONE
                    binding.tvStatus.text = "READY TO CONNECT"
                    binding.tvError.text = "ERROR: ${error.message?.uppercase() ?: "CONNECTION FAILED"}"
                    binding.tvError.visibility = View.VISIBLE
                }
            )
        }
    }

    private fun startHomeActivity() {
        val dest = if (PrefsManager.isTvModeEnabled(this) && PrefsManager.getLastTvChannelUrl(this) != null) {
            Intent(this, TvModeActivity::class.java)
        } else {
            Intent(this, HomeActivity::class.java)
        }
        startActivity(dest)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun animateIn() {
        binding.root.alpha = 0f
        binding.root.animate().alpha(1f).setDuration(800).start()
    }
       private var webServer: java.net.ServerSocket? = null

    override fun onDestroy() {
        super.onDestroy()
        try { webServer?.close() } catch (_: Exception) {}
    }

    private fun startWebSetupServer() {
        Thread {
            try {
                val server = java.net.ServerSocket(8080)
                webServer = server
                val ip = getLocalIpAddress()
                val setupUrl = "http://$ip:8080"
                runOnUiThread {
                    binding.tvWebUrl.text = setupUrl
                    loadQrBitmap(setupUrl)
                }
                while (!server.isClosed) {
                    val client = server.accept()
                    handleWebClient(client)
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun getLocalIpAddress(): String {
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is java.net.Inet4Address) {
                        return addr.hostAddress ?: "192.168.1.1"
                    }
                }
            }
        } catch (_: Exception) {}
        return "192.168.1.1"
    }

    private fun loadQrBitmap(url: String) {
        Thread {
            try {
                val encoded = java.net.URLEncoder.encode(url, "UTF-8")
                                val qrApi = "https://api.qrserver." + "com/v1/create-qr-code/?size=300x300&data=$encoded"

                val bmp = android.graphics.BitmapFactory.decodeStream(java.net.URL(qrApi).openStream())
                if (bmp != null) {
                    runOnUiThread { binding.ivQrCode.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun handleWebClient(socket: java.net.Socket) {
        Thread {
            try {
                val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
                val requestLine = reader.readLine() ?: return@Thread
                var contentLength = 0
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) {
                    if (line.startsWith("Content-Length:", true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                    line = reader.readLine()
                }
                if (requestLine.startsWith("POST") && contentLength > 0) {
                    val buf = CharArray(contentLength)
                    reader.read(buf, 0, contentLength)
                    val body = String(buf)
                    val params = body.split("&").associate {
                        val kv = it.split("=", limit = 2)
                        java.net.URLDecoder.decode(kv[0], "UTF-8") to java.net.URLDecoder.decode(kv.getOrElse(1) { "" }, "UTF-8")
                    }
                    val m3u = params["m3u"]?.trim().orEmpty()
                    var sUrl = params["url"]?.trim().orEmpty()
                    var sUser = params["user"]?.trim().orEmpty()
                    var sPass = params["pass"]?.trim().orEmpty()
                    val sName = params["name"]?.trim().orEmpty().ifBlank { "EMAD 8K" }

                    if (m3u.startsWith("http", true)) {
                        val uri = android.net.Uri.parse(m3u)
                        sUrl = "${uri.scheme}://${uri.authority}"
                        sUser = uri.getQueryParameter("username").orEmpty()
                        sPass = uri.getQueryParameter("password").orEmpty()
                    }
                    if (sUrl.isNotEmpty() && sUser.isNotEmpty() && sPass.isNotEmpty()) {
                        runOnUiThread {
                            binding.etProfileName.setText(sName)
                            binding.etServerUrl.setText(sUrl)
                            binding.etUsername.setText(sUser)
                            binding.etPassword.setText(sPass)
                            authenticate(sUrl, sUser, sPass, sName)
                        }
                    }
                }
                val html = """<!DOCTYPE html><html dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>EMAD 8K Setup</title><style>body{background:#070A12;color:#fff;font-family:sans-serif;padding:20px;max-width:460px;margin:auto}h2{color:#F5C451;text-align:center}input{width:100%;padding:12px;margin:8px 0;border-radius:8px;border:1px solid #334155;background:#111827;color:#fff;box-sizing:border-box}button{width:100%;padding:14px;background:#F5C451;color:#070A12;font-weight:bold;border:none;border-radius:8px;font-size:16px;margin-top:12px}</style></head><body><h2>إرسال الاشتراك إلى التلفاز - EMAD 8K</h2><form method="POST"><label>لصق رابط M3U كامل:</label><input name="m3u" placeholder="http://server:8080/get.php?username=..."><hr style="border-color:#1E293B;margin:16px 0"><label>أو بيانات Xtream Codes:</label><input name="name" placeholder="اسم السيرفر (EMAD 8K)"><input name="url" placeholder="رابط السيرفر http://server:8080"><input name="user" placeholder="اسم المستخدم"><input name="pass" placeholder="كلمة المرور"><button type="submit">إرسال وتشغيل على التلفاز</button></form></body></html>"""
                val bytes = html.toByteArray(Charsets.UTF_8)
                val out = socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
                out.flush()
            } catch (_: Exception) {
            } finally {
                try { socket.close() } catch (_: Exception) {}
            }
        }.start()
    }
 
}

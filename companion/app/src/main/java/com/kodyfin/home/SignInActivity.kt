package com.kodyfin.home

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Jellyfin sign-in by Quick Connect: the address (prefilled by `am start ... --es server <url>`
 * from the computer, or typed with the remote), a code to type in another Jellyfin app, and the
 * token kept in this app's private storage. It asks the server only while this screen is open.
 */
class SignInActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var address: EditText
    private lateinit var code: TextView
    private lateinit var status: TextView
    private var polling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val pad = (48 * resources.displayMetrics.density).toInt()
        address = EditText(this).apply {
            setText(intent.getStringExtra("server") ?: prefs.server)
            hint = getString(R.string.signin_address)
            setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.text_quiet))
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        code = TextView(this).apply {
            setTextColor(getColor(R.color.text)); textSize = 40f; letterSpacing = 0.2f
        }
        status = TextView(this).apply { setTextColor(getColor(R.color.text_meta)); textSize = 14f }
        val start = Button(this).apply { text = getString(R.string.signin_get_code); setOnClickListener { begin() } }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(getColor(R.color.ground))
            addView(TextView(context).apply { text = getString(R.string.signin_title); setTextColor(getColor(R.color.text)); textSize = 24f })
            addView(address)
            addView(start)
            addView(code)
            addView(status)
        })
    }

    override fun onPause() {
        super.onPause()
        polling = false
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun begin() {
        val server = address.text.toString().trim().trimEnd('/')
        val prefs = Prefs(this)
        status.text = ""
        worker.execute {
            try {
                val client = prefs.client(server, token = null)
                val name = client.serverName() // proves a Jellyfin answers there
                if (!client.quickConnectEnabled()) {
                    show(getString(R.string.signin_no_quick_connect), "")
                    return@execute
                }
                val request = client.initiate()
                show(getString(R.string.signin_enter_code, name), request.code)
                polling = true
                val deadline = System.currentTimeMillis() + 10 * 60_000
                while (polling && System.currentTimeMillis() < deadline) {
                    Thread.sleep(5_000)
                    if (client.approved(request.secret)) {
                        val signed = client.authenticate(request.secret)
                        prefs.server = server
                        prefs.token = signed.token
                        prefs.userId = signed.userId
                        prefs.userName = signed.userName
                        show(getString(R.string.signin_done, signed.userName), "")
                        main.postDelayed({ finish() }, 1_500)
                        return@execute
                    }
                }
            } catch (e: Exception) {
                show(getString(R.string.signin_no_jellyfin), "")
            }
        }
    }

    private fun show(message: String, codeText: String) = main.post {
        status.text = message
        code.text = codeText
    }
}

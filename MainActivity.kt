package com.zex.dualstudio

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.zex.dualstudio.databinding.ActivityMainBinding
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var activeSession = "A"
    private var dualSplit = false
    private var micOn = true
    private var duckOthers = false
    private var loadedClipBase64: String? = null
    private lateinit var dspScript: String

    private val igUrl = "https://www.instagram.com/direct/inbox/"
    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Toast.makeText(this, "Microphone permission required for calls", Toast.LENGTH_LONG).show()
    }

    private val clipPicker = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null && bytes.size <= 8 * 1024 * 1024) {
                loadedClipBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                b.txtClipStatus.text = "Loaded clip (${bytes.size / 1024} KB). Ready to fire!"
                b.btnFireCustomClip.isEnabled = true
            } else {
                b.txtClipStatus.text = "Clip too large (max 8 MB)."
            }
        } catch (e: Exception) {
            b.txtClipStatus.text = "Load failed: ${e.message}"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        dspScript = assets.open("zex_dsp_inject.js").bufferedReader().use { it.readText() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        setupWebView(b.webSessionA, "ZEX_PROFILE_A", false)
        setupWebView(b.webSessionB, "ZEX_PROFILE_B", true)

        bindNav()
        bindDeckControls()
        bindAudioControls()
        bindClipControls()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: WebView, profileName: String, isSessionB: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val profile = ProfileStore.getInstance().getOrCreateProfile(profileName)
            WebViewCompat.setProfile(wv, profile.name)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            databaseEnabled = true
            userAgentString = desktopUa
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(dspScript, null)
                pushConfigTo(view, isSessionB)
            }
        }
        wv.loadUrl(igUrl)
    }

    private fun bindNav() {
        fun showPane(pane: View, activeBtn: View) {
            listOf(b.viewDeck, b.viewAudio, b.viewClips, b.viewConfig).forEach { it.visibility = View.GONE }
            pane.visibility = View.VISIBLE
            listOf(b.btnNavDeck, b.btnNavAudio, b.btnNavClips, b.btnNavConfig).forEach {
                it.backgroundTintList = ContextCompat.getColorStateList(this, R.color.surface_card)
                it.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            }
            activeBtn.backgroundTintList = ContextCompat.getColorStateList(this, R.color.cyan)
            (activeBtn as android.widget.Button).setTextColor(ContextCompat.getColor(this, R.color.obsidian))
        }
        b.btnNavDeck.setOnClickListener { showPane(b.viewDeck, b.btnNavDeck) }
        b.btnNavAudio.setOnClickListener { showPane(b.viewAudio, b.btnNavAudio) }
        b.btnNavClips.setOnClickListener { showPane(b.viewClips, b.btnNavClips) }
        b.btnNavConfig.setOnClickListener { showPane(b.viewConfig, b.btnNavConfig) }
    }

    private fun bindDeckControls() {
        fun applyDeckLayout() {
            if (dualSplit) {
                b.webSessionA.visibility = View.VISIBLE
                b.deckDivider.visibility = View.VISIBLE
                b.webSessionB.visibility = View.VISIBLE
                b.txtSessionBadge.text = "DUAL SPLIT • ACTIVE: $activeSession"
            } else {
                b.deckDivider.visibility = View.GONE
                b.webSessionA.visibility = if (activeSession == "A") View.VISIBLE else View.GONE
                b.webSessionB.visibility = if (activeSession == "B") View.VISIBLE else View.GONE
                b.txtSessionBadge.text = "SESSION $activeSession • ACTIVE"
            }
            b.fabSwapSession.text = if (activeSession == "A") "⇄ B" else "⇄ A"
        }

        b.fabSwapSession.setOnClickListener {
            activeSession = if (activeSession == "A") "B" else "A"
            applyDeckLayout()
        }
        b.btnModeSingle.setOnClickListener {
            dualSplit = false
            applyDeckLayout()
        }
        b.btnModeDual.setOnClickListener {
            dualSplit = true
            applyDeckLayout()
        }
        b.btnReloadActive.setOnClickListener {
            currentWebView().reload()
        }
    }

    private fun bindAudioControls() {
        b.btnMicMute.setOnClickListener {
            micOn = !micOn
            b.btnMicMute.text = if (micOn) "MIC: ON" else "MIC: OFF"
            pushAllConfigs()
        }
        b.btnDuckLocal.setOnClickListener {
            duckOthers = !duckOthers
            b.btnDuckLocal.text = if (duckOthers) "DUCK OTHERS: ON" else "DUCK OTHERS: OFF"
            pushAllConfigs()
        }
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                b.lblGain.text = "Input Preamp Gain: +${b.seekGain.progress} dB"
                b.lblBoom.text = "Boom-Boom Bass (125 Hz): +${b.seekBoom.progress} dB"
                b.lblPresence.text = "Speaker Bite (2.2 kHz): +${b.seekPresence.progress} dB"
                b.lblEcho.text = "Echo Mix (Zero Reverb): ${b.seekEcho.progress}%"
                pushAllConfigs()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        listOf(b.seekGain, b.seekBoom, b.seekPresence, b.seekEcho).forEach { it.setOnSeekBarChangeListener(listener) }
        listOf(b.chkWhisper, b.chkClipInject, b.chkSessionBClipOnly).forEach {
            it.setOnCheckedChangeListener { _, _ -> pushAllConfigs() }
        }
    }

    private fun bindClipControls() {
        b.btnPickClip.setOnClickListener { clipPicker.launch("audio/*") }
        b.btnPlayTestBoom.setOnClickListener {
            currentWebView().evaluateJavascript("window.__ZEX_FIRE_BOOM__ && window.__ZEX_FIRE_BOOM__();", null)
        }
        b.btnFireCustomClip.setOnClickListener {
            val b64 = loadedClipBase64 ?: return@setOnClickListener
            currentWebView().evaluateJavascript("window.__ZEX_PLAY_BASE64__ && window.__ZEX_PLAY_BASE64__('$b64');", null)
        }
        b.btnStopClips.setOnClickListener {
            Toast.makeText(this, "Reload call tab if loop clip stays active", Toast.LENGTH_SHORT).show()
        }
    }

    private fun currentWebView(): WebView = if (activeSession == "A") b.webSessionA else b.webSessionB

    private fun pushConfigTo(wv: WebView, isSessionB: Boolean) {
        val obj = JSONObject().apply {
            put("micOn", micOn)
            put("duckOthers", duckOthers)
            put("gainDb", b.seekGain.progress)
            put("boomDb", b.seekBoom.progress)
            put("presenceDb", b.seekPresence.progress)
            put("echoMix", b.seekEcho.progress / 100.0)
            put("whisperOn", b.chkWhisper.isChecked)
            put("clipInject", b.chkClipInject.isChecked)
            put("clipOnly", isSessionB && b.chkSessionBClipOnly.isChecked)
        }
        wv.evaluateJavascript("window.__ZEX_UPDATE_CFG__ && window.__ZEX_UPDATE_CFG__($obj);", null)
    }

    private fun pushAllConfigs() {
        pushConfigTo(b.webSessionA, false)
        pushConfigTo(b.webSessionB, true)
    }
}

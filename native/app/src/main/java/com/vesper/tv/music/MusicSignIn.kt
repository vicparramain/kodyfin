package com.vesper.tv.music

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vesper.tv.Out
import com.vesper.tv.R
import com.vesper.tv.ui.GUTTER
import com.vesper.tv.ui.look.LocalLook
import com.vesper.tv.ui.look.LocalStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

/** Google's sign-in, going on to YouTube Music once it is done (as YouTube Music's own Iniciar sesión, Metrolist's). */
private const val SIGN_IN = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true" +
    "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Ddesktop%26next%3D" +
    "https%253A%252F%252Fmusic.youtube.com%252F"

/**
 * Signing in to YouTube Music on the TV (the household does it; nothing of it is ever typed or seen by anyone else):
 * Google's own sign-in page in a web view over Música, the remote's keyboard (or its voice) for the address and the
 * password, the phone for Google's check where it asks one. YouTube Music's library answers only a browser's session
 * (its internal API has refused every OAuth token, a TV's device code too, since August 2025: ytmusicapi's #813), so this
 * is a browser's session: once the page reaches YouTube Music signed in, its cookies, its visitor's data and data sync
 * id go to [MusicStore] (encrypted with the device's keystore) and the web view forgets them. [onDone] says whether it
 * signed in.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MusicSignIn(onDone: (Boolean) -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val styles = LocalStyles.current
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var noWebView by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    fun forget(view: WebView?) {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        view?.run {
            clearHistory()
            clearCache(true)
            clearFormData()
        }
    }

    fun finish(view: WebView, cookie: String) {
        if (done) return
        done = true
        view.evaluateJavascript("(function(){try{return JSON.stringify({v:ytcfg.get('VISITOR_DATA')||'',d:ytcfg.get('DATASYNC_ID')||''})}catch(e){return '{}'}})()") { result ->
            val data = runCatching { JSONObject(JSONTokener(result).nextValue() as? String ?: "{}") }.getOrDefault(JSONObject())
            val account = MusicAccount(cookie, data.optString("v").takeIf { it.isNotEmpty() }, data.optString("d").takeIf { it.isNotEmpty() })
            scope.launch {
                withContext(Dispatchers.IO) { MusicStore.save(context, account) }
                forget(view)
                Out.i("music: signed in")
                onDone(true)
            }
        }
    }

    BackHandler {
        val view = web
        if (view != null && view.canGoBack()) view.goBack() else {
            forget(view)
            onDone(false)
        }
    }
    DisposableEffect(Unit) { onDispose { web?.destroy() } }

    Box(Modifier.fillMaxSize().background(look.ground)) {
        Column(Modifier.offset(GUTTER.dp, 48.dp).width(1584.dp)) {
            BasicText(stringResource(R.string.music_eyebrow).uppercase(), style = styles.eyebrow, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            BasicText(stringResource(R.string.music_sign_in_title), style = styles.dialogTitle, maxLines = 1)
            Spacer(Modifier.height(6.dp))
            BasicText(stringResource(if (noWebView) R.string.music_sign_in_no_web else R.string.music_sign_in_help),
                style = styles.dialogSub, maxLines = 2)
        }
        if (!noWebView) {
            AndroidView(factory = { viewContext ->
                runCatching {
                    // A session of its own: nothing left from before, nothing kept after
                    CookieManager.getInstance().removeAllCookies(null)
                    WebView(viewContext).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Google turns some embedded browsers away by their agent's "wv": this one is Chrome's own engine
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        isFocusable = true
                        isFocusableInTouchMode = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                Out.i("music: sign-in page ${url?.substringAfter("://")?.substringBefore('/') ?: "?"}")
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                view.requestFocus(View.FOCUS_DOWN)
                                if (url == null || !url.startsWith("https://music.youtube.com")) return
                                val cookie = CookieManager.getInstance().getCookie("https://music.youtube.com")
                                if (MusicAuth.signedIn(cookie)) finish(view, cookie!!)
                            }
                        }
                        loadUrl(SIGN_IN)
                        web = this
                    }
                }.getOrElse {
                    // A device without Android's web view cannot show Google's page
                    Out.w("music: no web view (${it.javaClass.simpleName})")
                    noWebView = true
                    View(viewContext)
                }
            }, modifier = Modifier.offset(GUTTER.dp, 200.dp).size(1584.dp, 840.dp).clip(RoundedCornerShape(18.dp)))
        }
    }
}

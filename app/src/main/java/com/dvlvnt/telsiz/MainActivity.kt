@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.dvlvnt.telsiz

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.core.content.ContextCompat
import com.dvlvnt.telsiz.svc.Radio
import com.dvlvnt.telsiz.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.dvlvnt.telsiz.svc.Chat.init(this)
        if (intent?.getStringExtra("tab") == "msg") startTab.value = "msg"
        setContent { App(this) }
    }

    val startTab = kotlinx.coroutines.flow.MutableStateFlow("radio")
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra("tab") == "msg") startTab.value = "msg"
    }

    fun perms(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_ADVERTISE); add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.NEARBY_WIFI_DEVICES); add(Manifest.permission.POST_NOTIFICATIONS) }
        if (Build.VERSION.SDK_INT <= 32) add(Manifest.permission.ACCESS_FINE_LOCATION)
    }.toTypedArray()

    fun granted() = perms().filter { it != Manifest.permission.POST_NOTIFICATIONS }
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    /** Ses tuşları bas-konuş: basılıyken konuş, bırakınca bitir */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val vol = e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || e.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (vol && Radio.state.value.on && Radio.volKey(this)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) Radio.pttDown()
            if (e.action == KeyEvent.ACTION_UP) Radio.pttUp()
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}

@Composable
private fun App(act: MainActivity) {
    var name by remember { mutableStateOf(Radio.myName(act)) }
    val s by Radio.state.collectAsState()
    var settings by remember { mutableStateOf(false) }
    var beeps by remember { mutableStateOf(Radio.beeps(act)) }
    var volKey by remember { mutableStateOf(Radio.volKey(act)) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (act.granted()) Radio.start(act)
        else Toast.makeText(act, "Telsiz için mikrofon ve yakındaki cihazlar izni gerekli", Toast.LENGTH_LONG).show()
    }
    fun power() {
        if (s.on) Radio.stopAll()
        else if (act.granted()) Radio.start(act) else launcher.launch(act.perms())
    }

    if (name.isBlank()) {
        NameScreen(android.os.Build.MODEL) { Radio.setName(act, it); name = it.trim(); launcher.launch(act.perms()) }
        return
    }
    LaunchedEffect(Unit) { if (!s.on) { if (act.granted()) Radio.start(act) else launcher.launch(act.perms()) } }

    // ayarlardan dönünce sorunu yeniden kontrol et ve aramayı baştan başlat
    var problem by remember { mutableStateOf(Radio.problem(act)) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                val was = problem; problem = Radio.problem(act)
                if (was != null && problem == null) Radio.retryAll()
            }
        }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val tab by act.startTab.collectAsState()
    val chat by com.dvlvnt.telsiz.svc.Chat.state.collectAsState()
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed = true
            if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) resumed = false
        }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val chatVisible = tab == "msg" && resumed
    LaunchedEffect(chatVisible, chat.msgs.size) {
        com.dvlvnt.telsiz.svc.Chat.visible = chatVisible
        if (chatVisible) com.dvlvnt.telsiz.svc.Chat.markSeen()
    }
    // Material yapı: alt gezinme çubuğu sistem tuşlarının üstünde durur (kendi kenar boşluğunu alır);
    // klavye açılınca gizlenir ve içerik klavyenin hemen üstünde biter.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val ime = WindowInsets.isImeVisible
    val unread = chat.msgs.count { !it.mine && !it.seen }
    androidx.compose.material3.Scaffold(
        containerColor = K.bg,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = { if (!ime) TabBar(tab, unread) { act.startTab.value = it } },
    ) { pad ->
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            if (tab == "msg") ChatScreen(s, chat) else RadioScreen(s, problem,
                onFix = {
                    runCatching {
                        act.startActivity(android.content.Intent(
                            if (problem == "loc") android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS else android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                },
                onRetry = { problem = Radio.problem(act); Radio.retryAll() },
                onSettings = { settings = true }, onPower = ::power)
        }
    }
    s.pending?.let { p -> PairDialog(p.name, p.code) { Radio.answer(it) } }
    if (settings) SettingsDialog(name, beeps, volKey,
        onName = { Radio.setName(act, it); name = it.trim() },
        onBeeps = { Radio.setPref(act, "beeps", it); beeps = it },
        onVolKey = { Radio.setPref(act, "volkey", it); volKey = it },
        onClose = { settings = false })
}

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
import androidx.core.content.ContextCompat
import com.dvlvnt.telsiz.svc.Radio
import com.dvlvnt.telsiz.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App(this) }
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

    RadioScreen(s, onSettings = { settings = true }, onPower = ::power)
    s.pending?.let { p -> PairDialog(p.name, p.code) { Radio.answer(it) } }
    if (settings) SettingsDialog(name, beeps, volKey,
        onName = { Radio.setName(act, it); name = it.trim() },
        onBeeps = { Radio.setPref(act, "beeps", it); beeps = it },
        onVolKey = { Radio.setPref(act, "volkey", it); volKey = it },
        onClose = { settings = false })
}

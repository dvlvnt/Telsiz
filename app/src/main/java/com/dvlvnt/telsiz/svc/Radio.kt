package com.dvlvnt.telsiz.svc

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.*
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.dvlvnt.telsiz.MainActivity
import com.dvlvnt.telsiz.R
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread
import kotlin.math.sqrt

data class Peer(val id: String, val name: String, val talking: Boolean = false, val level: Float = 0f)
data class Pending(val id: String, val name: String, val code: String)

data class RadioState(
    val on: Boolean = false,
    val peers: List<Peer> = emptyList(),
    val searching: Boolean = false,
    val talking: Boolean = false,
    val micLevel: Float = 0f,
    val pending: Pending? = null,
    val note: String? = null,
)

/**
 * Bas-konuş motoru: Nearby Connections (Bluetooth + Wi-Fi Direct, internet yok).
 * Konuşurken mikrofon sesi canlı akış (stream payload) olarak tüm bağlı telefonlara gider.
 */
object Radio {
    private const val SERVICE = "com.dvlvnt.telsiz.ch1"
    private const val RATE = 16_000
    val state = MutableStateFlow(RadioState())

    private lateinit var app: Context
    internal lateinit var client: ConnectionsClient
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var rec: AudioRecord? = null
    @Volatile private var out: OutputStream? = null
    private val names = HashMap<String, String>()

    private fun prefs() = app.getSharedPreferences("telsiz", Context.MODE_PRIVATE)
    fun myName(c: Context): String = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).getString("name", "") ?: ""
    fun setName(c: Context, n: String) = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).edit().putString("name", n.trim().take(20)).apply()
    private fun trusted(): Set<String> = prefs().getStringSet("trusted", emptySet()) ?: emptySet()
    private fun trust(n: String) = prefs().edit().putStringSet("trusted", trusted() + n).apply()
    fun beeps(c: Context) = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).getBoolean("beeps", true)
    fun volKey(c: Context) = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).getBoolean("volkey", true)
    fun setPref(c: Context, k: String, v: Boolean) = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).edit().putBoolean(k, v).apply()

    private fun update(f: (RadioState) -> RadioState) { state.value = f(state.value) }
    private fun note(s: String) = update { it.copy(note = s) }

    fun start(c: Context) {
        if (state.value.on) return
        app = c.applicationContext
        client = Nearby.getConnectionsClient(app)
        Chat.init(app)
        update { it.copy(on = true) }
        c.startForegroundService(Intent(c, RadioService::class.java))
        advertise(); discover()
    }

    fun stopAll() {
        if (!state.value.on) return
        pttUp()
        runCatching { client.stopAllEndpoints(); client.stopAdvertising(); client.stopDiscovery() }
        state.value = RadioState()
        RadioService.stop(app)
    }

    private val opts get() = Strategy.P2P_CLUSTER

    private var advTries = 0
    private fun advertise() {
        client.startAdvertising(myName(app).ifBlank { Build.MODEL }, SERVICE, lifecycle,
            AdvertisingOptions.Builder().setStrategy(opts).build())
            .addOnSuccessListener { advTries = 0 }
            .addOnFailureListener {
                val code = (it as? com.google.android.gms.common.api.ApiException)?.statusCode
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING || !state.value.on) return@addOnFailureListener
                // bazı telefonlarda (Android 10) Bluetooth ilk anda hazır olmuyor: birkaç kez yeniden dene
                if (advTries++ < 4) main.postDelayed({ if (state.value.on) advertise() }, 2500L * advTries)
                else if (state.value.peers.isEmpty()) note(when (problem(app)) {
                    "loc" -> "Konum kapalı. Android 10 ve 11'de yakındaki telefonları bulmak için konum açık olmalı."
                    "bt" -> "Bluetooth kapalı. Bluetooth'u açıp tekrar dene."
                    else -> "Görünür olunamadı (kod $code). Bluetooth'u kapatıp açıp tekrar dene."
                })
            }
    }

    /** Telefonda eksik olan ayar: konum kapalı / Bluetooth kapalı (null = sorun yok) */
    fun problem(c: Context): String? {
        val bt = runCatching { (c.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter?.isEnabled }.getOrNull()
        if (bt == false) return "bt"
        if (Build.VERSION.SDK_INT <= 32) {
            val lm = c.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val on = if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else
                lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
            if (!on) return "loc"
        }
        return null
    }

    /** Ayar düzeltildikten sonra baştan dene */
    fun retryAll() {
        if (!state.value.on) return
        update { it.copy(note = null) }
        advTries = 0; discTries = 0
        runCatching { client.stopAdvertising(); client.stopDiscovery() }
        advertise(); discover()
    }

    private var discTries = 0
    private fun discover() {
        update { it.copy(searching = true) }
        client.startDiscovery(SERVICE, object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
                names[id] = info.endpointName
                if (state.value.peers.none { it.id == id })
                    client.requestConnection(myName(app).ifBlank { Build.MODEL }, id, lifecycle)
            }
            override fun onEndpointLost(id: String) {}
        }, DiscoveryOptions.Builder().setStrategy(opts).build())
            .addOnSuccessListener { discTries = 0 }
            .addOnFailureListener {
                val code = (it as? com.google.android.gms.common.api.ApiException)?.statusCode
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING || !state.value.on) return@addOnFailureListener
                if (discTries++ < 4) { main.postDelayed({ if (state.value.on) discover() }, 2500L * discTries); return@addOnFailureListener }
                update { s -> s.copy(searching = false) }
                if (state.value.peers.isEmpty()) note(when (problem(app)) {
                    "loc" -> "Konum kapalı. Android 10 ve 11'de yakındaki telefonları bulmak için konum açık olmalı."
                    "bt" -> "Bluetooth kapalı. Bluetooth'u açıp tekrar dene."
                    else -> "Arama başlatılamadı (kod $code). Bluetooth'u kapatıp açıp tekrar dene."
                })
            }
    }

    /** Yeniden ara (kopan bağlantılar için) */
    fun rescan() {
        if (!state.value.on) return
        runCatching { client.stopDiscovery() }
        discover()
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            names[id] = info.endpointName
            if (info.endpointName in trusted()) client.acceptConnection(id, payloads)
            else update { it.copy(pending = Pending(id, info.endpointName, info.authenticationToken)) }
        }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            if (r.status.isSuccess) {
                val n = names[id] ?: "Telsiz"
                trust(n)
                update { s -> s.copy(peers = (s.peers.filter { it.id != id } + Peer(id, n)), pending = null, note = null) }
                beep(true); vibrate(60)
                RadioService.refresh(app)
                main.postDelayed({ Chat.onPeer(id) }, 600)
            }
        }
        override fun onDisconnected(id: String) {
            update { s -> s.copy(peers = s.peers.filter { it.id != id }) }
            RadioService.refresh(app)
            main.postDelayed({ rescan() }, 1500)
        }
    }

    fun answer(accept: Boolean) {
        val p = state.value.pending ?: return
        update { it.copy(pending = null) }
        if (accept) client.acceptConnection(p.id, payloads) else client.rejectConnection(p.id)
    }

    // ---------- karşıdan gelen ----------
    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            when (p.type) {
                Payload.Type.BYTES -> {
                    val b = p.asBytes() ?: return
                    when (val msg = String(b)) {
                        "T1" -> { setTalking(id, true); beep(true) }
                        "T0" -> { setTalking(id, false); beep(false) }
                        else -> Chat.onBytes(id, msg)
                    }
                }
                Payload.Type.STREAM -> p.asStream()?.asInputStream()?.let { play(id, it) }
                Payload.Type.FILE -> Chat.onFile(p)
            }
        }
        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) { Chat.onUpdate(id, u) }
    }

    private fun setTalking(id: String, on: Boolean) {
        update { s -> s.copy(peers = s.peers.map { if (it.id == id) it.copy(talking = on, level = if (on) it.level else 0f) else it }) }
        if (on) vibrate(40)
        RadioService.refresh(app)
    }

    private fun play(id: String, input: InputStream) = thread(name = "play") {
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        track.play()
        val buf = ByteArray(1024)
        try {
            while (true) {
                val n = input.read(buf); if (n <= 0) break
                track.write(buf, 0, n)
                val lv = level(buf, n)
                main.post { update { s -> s.copy(peers = s.peers.map { if (it.id == id) it.copy(level = lv, talking = true) else it }) } }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { input.close(); track.stop(); track.release() }
            main.post { setTalking(id, false) }
        }
    }

    // ---------- bas-konuş ----------
    @SuppressLint("MissingPermission")
    fun pttDown() {
        val s = state.value
        if (!s.on || s.talking) return
        val ids = s.peers.map { it.id }
        update { it.copy(talking = true) }
        beep(true); vibrate(30)
        if (ids.isEmpty()) { note("Bağlı telefon yok"); return }
        client.sendPayload(ids, Payload.fromBytes("T1".toByteArray()))
        val pipe = ParcelFileDescriptor.createPipe()
        client.sendPayload(ids, Payload.fromStream(pipe[0]))
        val os = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]); out = os
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = runCatching {
            // VOICE_RECOGNITION: telefonun görüşme filtreleri (yankı/gürültü bastırma) sesi boğuk ve uzak yapıyor; bu kaynak temiz ve yakın
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, min * 2).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                ?: AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2)
        }.getOrNull()
        gain = 2.5f
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { note("Mikrofon açılamadı"); pttUp(); return }
        rec = r
        thread(name = "rec") {
            val buf = ByteArray(1024)
            // bip sesi bitmeden kaydı başlatma (karşıya bip gitmesin)
            Thread.sleep(120)
            runCatching { r.startRecording() }
            try {
                while (rec === r) {
                    val n = r.read(buf, 0, buf.size)
                    if (n > 0) {
                        boost(buf, n)
                        os.write(buf, 0, n); os.flush()
                        val lv = level(buf, n)
                        main.post { update { it.copy(micLevel = lv) } }
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { r.stop(); r.release() }
                runCatching { os.close() }
            }
        }
    }

    fun pttUp() {
        val s = state.value
        if (!s.talking) return
        rec = null; out = null
        update { it.copy(talking = false, micLevel = 0f) }
        val ids = s.peers.map { it.id }
        if (ids.isNotEmpty()) client.sendPayload(ids, Payload.fromBytes("T0".toByteArray()))
        beep(false)
    }

    /**
     * Otomatik ses yükseltme: konuşma sesini hedef seviyeye çeker (en çok 8 kat),
     * sessizlikte gürültüyü büyütmez, yüksek seste yumuşak sınırlayıcıyla cızırtıyı önler.
     */
    @Volatile private var gain = 2.5f
    private fun boost(b: ByteArray, n: Int) {
        var sum = 0.0; var c = 0; var i = 0
        while (i + 1 < n) { val v = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort().toInt(); sum += v.toDouble() * v; i += 2; c++ }
        if (c == 0) return
        val rms = sqrt(sum / c).toFloat()
        val target = 5200f
        gain = if (rms > 250f) gain + ((target / rms).coerceIn(1f, 8f) - gain) * 0.15f   // konuşma: hedefe yaklaş
               else gain + (2.5f - gain) * 0.05f                                          // sessizlik: yavaşça orta değere dön
        i = 0
        while (i + 1 < n) {
            val v = ((b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)).toShort().toInt()
            var y = v * gain
            // yumuşak sınırlayıcı
            val lim = 26000f
            if (y > lim) y = lim + (32767f - lim) * (1f - Math.exp(-((y - lim) / (32767f - lim)).toDouble()).toFloat())
            else if (y < -lim) y = -lim - (32767f - lim) * (1f - Math.exp(-((-y - lim) / (32767f - lim)).toDouble()).toFloat())
            val o = y.toInt().coerceIn(-32768, 32767)
            b[i] = (o and 0xff).toByte(); b[i + 1] = ((o shr 8) and 0xff).toByte()
            i += 2
        }
    }

    /** Medya ses seviyesi (gelen konuşmalar bu seviyede çalar). Ses tuşları bas-konuş olduğu için uygulamadan ayarlanır. */
    fun volume(c: Context): Float {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }
    fun setVolume(c: Context, f: Float) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, (f * max).toInt().coerceIn(0, max), 0) }
    }

    private fun level(b: ByteArray, n: Int): Float {
        var sum = 0.0; var i = 0; var c = 0
        while (i + 1 < n) { val v = (b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8); sum += v.toShort() * v.toShort().toDouble(); i += 2; c++ }
        if (c == 0) return 0f
        return (sqrt(sum / c) / 6000.0).toFloat().coerceIn(0f, 1f)
    }

    // ---------- telsiz sesleri ----------
    private var beepOn: AudioTrack? = null; private var beepOff: AudioTrack? = null
    private fun tone(up: Boolean): AudioTrack {
        val sr = 22050; val len = (sr * 0.16).toInt()
        val pcm = ShortArray(len)
        val rnd = java.util.Random(if (up) 1 else 2)
        for (i in 0 until len) {
            val t = i.toDouble() / sr
            val f = if (up) (if (t < 0.07) 1250.0 else 1650.0) else (if (t < 0.07) 1650.0 else 1100.0)
            val env = (1 - t / 0.16).coerceAtLeast(0.0)
            val noise = if (t < 0.03) (rnd.nextDouble() * 2 - 1) * 0.5 else 0.0  // kısa cızırtı
            pcm[i] = ((Math.sin(2 * Math.PI * f * t) * 0.35 + noise) * env * 32767 * 0.6).toInt().toShort()
        }
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(len * 2).setTransferMode(AudioTrack.MODE_STATIC).build().apply { write(pcm, 0, len) }
    }

    fun beep(up: Boolean) {
        if (!::app.isInitialized || !beeps(app)) return
        runCatching {
            val t = if (up) (beepOn ?: tone(true).also { beepOn = it }) else (beepOff ?: tone(false).also { beepOff = it })
            t.stop(); t.reloadStaticData(); t.play()
        }
    }

    private fun vibrate(ms: Long) = runCatching {
        val v = app.getSystemService(Vibrator::class.java)
        v?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

class RadioService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, "Telsiz açık", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == A_OFF) { Radio.stopAll(); return START_NOT_STICKY }
        if (!Radio.state.value.on) { stopSelf(); return START_NOT_STICKY }
        val type = if (Build.VERSION.SDK_INT >= 30)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        runCatching { ServiceCompat.startForeground(this, ID, build(this), type) }
            .onFailure { runCatching { ServiceCompat.startForeground(this, ID, build(this), 0) } }
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telsiz:on").apply { acquire(8 * 3600_000L) }
        return START_NOT_STICKY
    }

    override fun onDestroy() { runCatching { wake?.release() }; super.onDestroy() }

    companion object {
        const val CH = "radio"; const val ID = 3; const val A_OFF = "off"
        fun build(c: Context): Notification {
            val s = Radio.state.value
            val talker = s.peers.firstOrNull { it.talking }
            return NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(when {
                    talker != null -> "${talker.name} konuşuyor"
                    s.peers.isEmpty() -> "Telsiz açık · telefon aranıyor"
                    else -> "Telsiz açık · ${s.peers.size} bağlı"
                })
                .setContentText(s.peers.joinToString(", ") { it.name }.ifBlank { "Gelen konuşmalar ekran kapalıyken de duyulur" })
                .setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
                .setColor(0xFFFF6A13.toInt())
                .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .addAction(0, "Kapat", PendingIntent.getService(c, 1, Intent(c, RadioService::class.java).setAction(A_OFF), PendingIntent.FLAG_IMMUTABLE))
                .build()
        }
        fun refresh(c: Context) {
            if (!Radio.state.value.on) return
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, build(c)) }
        }
        fun stop(c: Context) {
            runCatching { c.getSystemService(NotificationManager::class.java).cancel(ID) }
            c.stopService(Intent(c, RadioService::class.java))
        }
    }
}

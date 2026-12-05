package com.dvlvnt.telsiz.svc

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.dvlvnt.telsiz.MainActivity
import com.dvlvnt.telsiz.R
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Bir mesaj. status: 0 bekliyor, 1 ulaştı, 2 görüldü (kendi mesajlarımız için) */
data class Msg(
    val id: String,
    val from: String,
    val mine: Boolean,
    val kind: String,            // text | photo | voice
    val text: String = "",
    val file: String? = null,    // uygulama klasöründeki dosya
    val dur: Int = 0,            // sesli mesaj ms
    val ts: Long,
    val status: Int = 0,
    val seen: Boolean = false,   // gelen mesajı gördük mü
    val replyTo: String? = null, // alıntılanan mesaj
    val replyFrom: String = "",
    val replyText: String = "",
    val reactions: Map<String, String> = emptyMap(), // kişi -> emoji
    val edited: Boolean = false,
    val deliveredAt: Long = 0,
    val seenAt: Long = 0,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("from", from).put("mine", mine).put("kind", kind).put("text", text)
        .put("file", file ?: "").put("dur", dur).put("ts", ts).put("status", status).put("seen", seen)
        .put("replyTo", replyTo ?: "").put("replyFrom", replyFrom).put("replyText", replyText)
        .put("reactions", JSONObject(reactions as Map<*, *>)).put("edited", edited).put("deliveredAt", deliveredAt).put("seenAt", seenAt)
    /** Kısa önizleme: alıntı ve bildirimlerde */
    fun preview() = when (kind) { "photo" -> "Fotoğraf"; "voice" -> "Sesli mesaj · %d:%02d".format(dur / 60000, dur / 1000 % 60); "deleted" -> "Silinen mesaj"; else -> text }
    companion object {
        fun of(o: JSONObject): Msg {
            val r = o.optJSONObject("reactions")
            val rx = HashMap<String, String>(); r?.keys()?.forEach { k -> rx[k] = r.optString(k) }
            return Msg(o.getString("id"), o.optString("from"), o.optBoolean("mine"), o.optString("kind", "text"), o.optString("text"),
                o.optString("file").ifBlank { null }, o.optInt("dur"), o.optLong("ts"), o.optInt("status"), o.optBoolean("seen"),
                o.optString("replyTo").ifBlank { null }, o.optString("replyFrom"), o.optString("replyText"), rx, o.optBoolean("edited"),
                o.optLong("deliveredAt"), o.optLong("seenAt"))
        }
    }
}

data class ChatState(
    val msgs: List<Msg> = emptyList(),
    val typing: Map<String, Long> = emptyMap(),     // isim -> son "yazıyor" zamanı
    val drafts: Map<String, String> = emptyMap(),   // isim -> canlı taslak
)

/** Telsiz bağlantısı üzerinden mesajlaşma: yazı, fotoğraf, sesli mesaj; tikler, yazıyor, canlı yazma. */
object Chat {
    val state = MutableStateFlow(ChatState())
    @Volatile var visible = false          // mesaj ekranı açık mı (görüldü + bildirim için)
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val pidMeta = HashMap<Long, JSONObject>()
    private val pidPayload = HashMap<Long, Payload>()

    private fun dir() = File(app.filesDir, "chat").apply { mkdirs() }
    private fun store() = File(dir(), "messages.json")
    fun file(name: String) = File(dir(), name)
    fun liveTyping(c: Context) = c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).getBoolean("live", false)
    fun setLiveTyping(c: Context, v: Boolean) { c.getSharedPreferences("telsiz", Context.MODE_PRIVATE).edit().putBoolean("live", v).apply(); if (!v) draft("") }

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        val l = runCatching {
            val a = JSONArray(store().readText()); (0 until a.length()).map { Msg.of(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        state.value = ChatState(l)
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("msg", "Mesajlar", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun save() {
        val a = JSONArray(); state.value.msgs.forEach { a.put(it.json()) }
        runCatching { store().writeText(a.toString()) }
    }

    private fun set(f: (List<Msg>) -> List<Msg>) { state.value = state.value.copy(msgs = f(state.value.msgs)); save() }
    fun me() = Radio.myName(app).ifBlank { android.os.Build.MODEL }
    private fun peers() = Radio.state.value.peers.map { it.id }
    private fun bytes(ids: List<String>, s: String) { if (ids.isNotEmpty()) runCatching { Radio.client.sendPayload(ids, Payload.fromBytes(s.toByteArray())) } }

    val unread get() = state.value.msgs.count { !it.mine && !it.seen }

    // ---------- gönder ----------
    /** Yanıtlanan mesaj (yazma çubuğunun üstünde gösterilir) */
    val replying = MutableStateFlow<Msg?>(null)
    private fun withReply(m: Msg): Msg {
        val r = replying.value ?: return m
        replying.value = null
        return m.copy(replyTo = r.id, replyFrom = if (r.mine) me() else r.from, replyText = r.preview().take(120))
    }

    fun sendText(t: String) {
        if (t.isBlank()) return
        val m = withReply(Msg(UUID.randomUUID().toString(), me(), true, "text", t.trim(), ts = System.currentTimeMillis()))
        set { it + m }; deliver(m); typing(false); draft("")
    }

    /** Galeriden seçilen fotoğraf: küçültüp uygulama klasörüne kopyala, gönder */
    fun sendPhoto(uri: Uri) = Thread {
        val id = UUID.randomUUID().toString()
        val f = file("$id.jpg")
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1; while (o.outWidth / s > 3200 || o.outHeight / s > 3200) s *= 2
            val bmp = app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }!!
            val k = 1600f / maxOf(bmp.width, bmp.height)
            val sc = if (k < 1) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
            f.outputStream().use { sc.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }.onFailure { return@Thread }
        main.post { val m = withReply(Msg(id, me(), true, "photo", file = f.name, ts = System.currentTimeMillis())); set { it + m }; deliver(m) }
    }.start()

    fun sendVoice(f: File, durMs: Int) {
        if (durMs < 600) { f.delete(); return }
        val m = withReply(Msg(f.nameWithoutExtension, me(), true, "voice", file = f.name, dur = durMs, ts = System.currentTimeMillis()))
        set { it + m }; deliver(m)
    }

    /** Bağlı herkese gönder; kimse yoksa bekler, bağlanınca onPeer yeniden gönderir */
    private fun deliver(m: Msg, only: List<String>? = null) {
        val ids = only ?: peers()
        if (ids.isEmpty()) return
        val meta = m.json().put("file", m.file ?: "")
        if (m.kind == "text") { bytes(ids, "M$meta"); return }
        val f = file(m.file ?: return); if (!f.exists()) return
        val p = Payload.fromFile(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
        bytes(ids, "F" + meta.put("pid", p.id))
        runCatching { Radio.client.sendPayload(ids, p) }
    }

    fun onPeer(id: String) {
        // menzil dışındayken birikenleri gönder
        state.value.msgs.filter { it.mine && it.status == 0 && it.kind != "deleted" }.forEach { deliver(it, listOf(id)) }
        pendingDeletes().forEach { bytes(listOf(id), "X$it") }
    }

    private var lastTyping = 0L
    fun typing(on: Boolean) {
        val now = System.currentTimeMillis()
        if (on && now - lastTyping < 2500) return
        lastTyping = if (on) now else 0L
        bytes(peers(), if (on) "Y1" else "Y0")
    }

    private var pendingDraft: String? = null
    private var draftQueued = false
    /** Canlı yazma: taslağı en çok 8 kez/sn gönder */
    fun draft(text: String) {
        if (!::app.isInitialized) return
        if (text.isNotEmpty() && !liveTyping(app)) return
        pendingDraft = text
        if (draftQueued) return
        draftQueued = true
        main.postDelayed({ draftQueued = false; pendingDraft?.let { bytes(peers(), "D" + it.take(800)) }; pendingDraft = null }, 120)
    }

    /** Mesaj ekranı açıkken gelenleri "görüldü" yap ve karşıya bildir */
    fun markSeen() {
        val unseen = state.value.msgs.filter { !it.mine && !it.seen }
        if (unseen.isEmpty()) return
        set { l -> l.map { if (!it.mine && !it.seen) it.copy(seen = true) else it } }
        unseen.forEach { bytes(peers(), "R" + it.id) }
        runCatching { app.getSystemService(NotificationManager::class.java).cancel(77) }
    }

    /** Tepki ver (aynı emojiye tekrar basınca kaldırır) */
    fun react(id: String, emoji: String) {
        val m = state.value.msgs.firstOrNull { it.id == id } ?: return
        val e = if (m.reactions[me()] == emoji) "" else emoji
        applyReaction(id, me(), e)
        bytes(peers(), "E" + JSONObject().put("id", id).put("from", me()).put("e", e))
    }
    private fun applyReaction(id: String, who: String, e: String) =
        set { l -> l.map { if (it.id == id) it.copy(reactions = if (e.isEmpty()) it.reactions - who else it.reactions + (who to e)) else it } }

    /** Kendi yazılı mesajını düzenle (15 dk içinde) */
    fun canEdit(m: Msg) = m.mine && m.kind == "text" && System.currentTimeMillis() - m.ts < 15 * 60_000
    fun edit(id: String, text: String) {
        if (text.isBlank()) return
        set { l -> l.map { if (it.id == id && it.mine) it.copy(text = text.trim(), edited = true) else it } }
        bytes(peers(), "U" + JSONObject().put("id", id).put("text", text.trim()))
    }

    /** Benden sil: sadece bu telefondan kaldır */
    fun delete(id: String) { state.value.msgs.firstOrNull { it.id == id }?.file?.let { file(it).delete() }; set { l -> l.filter { it.id != id } } }

    /** Herkesten sil: kendi mesajımı iki tarafta da "silindi" yap. Karşı taraf menzil dışındaysa bağlanınca silinir. */
    fun deleteForAll(id: String) {
        val m = state.value.msgs.firstOrNull { it.id == id && it.mine } ?: return
        m.file?.let { file(it).delete() }
        set { l -> l.map { if (it.id == id) it.copy(kind = "deleted", text = "", file = null) else it } }
        val p = pendingDeletes() + id
        prefs().edit().putStringSet("pdel", p).apply()
        bytes(peers(), "X$id")
    }
    private fun prefs() = app.getSharedPreferences("telsiz", Context.MODE_PRIVATE)
    private fun pendingDeletes(): Set<String> = prefs().getStringSet("pdel", emptySet()) ?: emptySet()

    // ---------- al ----------
    fun onBytes(peer: String, s: String) {
        if (s.isEmpty()) return
        val body = s.substring(1)
        main.post {
            val who = Radio.state.value.peers.firstOrNull { it.id == peer }?.name ?: "?"
            when (s[0]) {
                'M' -> runCatching { received(Msg.of(JSONObject(body)), peer) }
                'F' -> runCatching { val o = JSONObject(body); pidMeta[o.getLong("pid")] = o; tryFile(o.getLong("pid"), peer) }
                'A' -> set { l -> l.map { if (it.id == body && it.mine && it.status < 1) it.copy(status = 1, deliveredAt = System.currentTimeMillis()) else it } }
                'R' -> set { l -> l.map { if (it.id == body && it.mine && it.status < 2) it.copy(status = 2, seenAt = System.currentTimeMillis(), deliveredAt = if (it.deliveredAt == 0L) System.currentTimeMillis() else it.deliveredAt) else it } }
                'E' -> runCatching { val o = JSONObject(body); applyReaction(o.getString("id"), o.getString("from"), o.optString("e")) }
                'U' -> runCatching { val o = JSONObject(body); val id = o.getString("id")
                    set { l -> l.map { if (it.id == id && !it.mine) it.copy(text = o.getString("text"), edited = true) else it } } }
                'X' -> {
                    state.value.msgs.firstOrNull { it.id == body && !it.mine }?.file?.let { file(it).delete() }
                    set { l -> l.map { if (it.id == body && !it.mine) it.copy(kind = "deleted", text = "", file = null) else it } }
                    bytes(listOf(peer), "Z$body")
                }
                'Z' -> prefs().edit().putStringSet("pdel", pendingDeletes() - body).apply()
                'Y' -> state.value = state.value.copy(typing = if (body == "1") state.value.typing + (who to System.currentTimeMillis()) else state.value.typing - who,
                    drafts = if (body == "0") state.value.drafts - who else state.value.drafts)
                'D' -> state.value = state.value.copy(drafts = if (body.isEmpty()) state.value.drafts - who else state.value.drafts + (who to body),
                    typing = if (body.isEmpty()) state.value.typing else state.value.typing + (who to System.currentTimeMillis()))
            }
        }
    }

    fun onFile(p: Payload) { main.post { pidPayload[p.id] = p } }

    private val doneFiles = HashSet<Long>()
    fun onUpdate(peer: String, u: PayloadTransferUpdate) {
        if (u.status == PayloadTransferUpdate.Status.SUCCESS) main.post { doneFiles += u.payloadId; tryFile(u.payloadId, peer) }
    }

    /** Dosya ve bilgisi birlikte gelince mesaja dönüştür */
    private fun tryFile(pid: Long, peer: String) {
        val meta = pidMeta[pid] ?: return
        val p = pidPayload[pid] ?: return
        if (pid !in doneFiles) return
        pidMeta.remove(pid); pidPayload.remove(pid); doneFiles.remove(pid)
        val m = Msg.of(meta)
        val ext = if (m.kind == "voice") "m4a" else "jpg"
        val dst = file("${m.id}.$ext")
        Thread {
            runCatching {
                val pf = p.asFile()!!
                val src = pf.asUri()
                if (src != null) app.contentResolver.openInputStream(src)!!.use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
                else pf.asJavaFile()!!.copyTo(dst, true)
                runCatching { if (src != null) app.contentResolver.delete(src, null, null) else pf.asJavaFile()?.delete() }
            }
            main.post { received(m.copy(file = dst.name), peer) }
        }.start()
    }

    private fun received(m: Msg, peer: String) {
        bytes(listOf(peer), "A" + m.id)
        if (state.value.msgs.any { it.id == m.id }) return
        val msg = m.copy(mine = false, status = 1, seen = visible, reactions = emptyMap())
        set { (it + msg).sortedBy { x -> x.ts } }
        state.value = state.value.copy(typing = state.value.typing - m.from, drafts = state.value.drafts - m.from)
        if (visible) bytes(listOf(peer), "R" + m.id) else notify(msg)
    }

    private fun notify(m: Msg) = runCatching {
        val n = NotificationCompat.Builder(app, "msg")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(m.from)
            .setContentText(m.preview())
            .setAutoCancel(true).setColor(0xFFFF6A13.toInt())
            .setContentIntent(PendingIntent.getActivity(app, 5, Intent(app, MainActivity::class.java).putExtra("tab", "msg"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        app.getSystemService(NotificationManager::class.java).notify(77, n)
    }
}

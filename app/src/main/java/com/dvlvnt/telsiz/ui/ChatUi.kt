package com.dvlvnt.telsiz.ui

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dvlvnt.telsiz.svc.Chat
import com.dvlvnt.telsiz.svc.ChatState
import com.dvlvnt.telsiz.svc.Msg
import com.dvlvnt.telsiz.svc.RadioState
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun ChatScreen(r: RadioState, c: ChatState) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(Chat.liveTyping(ctx)) }
    var viewer by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<Msg?>(null) }
    val list = rememberLazyListState()
    val player = remember { VoicePlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    LaunchedEffect(c.msgs.size) { if (c.msgs.isNotEmpty()) list.animateScrollToItem(0) }

    // "yazıyor" birkaç saniye sinyal gelmezse kaybolsun
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val typers = c.typing.filter { now - it.value < 5000 }.keys
    val draftLen = typers.sumOf { c.drafts[it]?.length ?: 0 }
    LaunchedEffect(typers.size, draftLen / 40) { if (list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0) }
    val imeUp = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    LaunchedEffect(imeUp) { if (imeUp && c.msgs.isNotEmpty()) list.scrollToItem(0) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(Chat::sendPhoto) }

    // gün ayırıcıları ve ardışık mesaj grupları için ters sıralı liste
    val rows = remember(c.msgs) { buildRows(c.msgs) }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        ChatTopBar(r, typers, live) { live = !live; Chat.setLiveTyping(ctx, live) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp)) {
                typers.forEach { who ->
                    item(key = "typing-$who") {
                        Box(Modifier.padding(top = 6.dp)) {
                            val d = c.drafts[who]
                            if (!d.isNullOrEmpty()) LiveDraft(who, d) else Typing(who)
                        }
                    }
                }
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is ChatRow.Day -> DayChip(row.label)
                        is ChatRow.Item -> Box(Modifier.padding(top = if (row.groupStart) 10.dp else 2.dp)) {
                            Bubble(row.m, r.peers.size > 1 && row.groupStart, row.groupEnd, player, onPhoto = { viewer = it }, onLong = { menu = row.m })
                        }
                    }
                }
            }
            if (c.msgs.isEmpty() && typers.isEmpty()) EmptyChat(Modifier.align(Alignment.Center))
        }
        androidx.compose.animation.AnimatedVisibility(live) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Visibility, null, tint = K.orange, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                T("Canlı yazma açık: yazdıkların anında görünüyor", 12.sp, K.orange, FontWeight.Medium)
            }
        }
        // yazma çubuğu
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(K.body2).padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Rounded.AddPhotoAlternate, "Fotoğraf gönder", K.sub) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                Box(Modifier.weight(1f).padding(vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) T("Mesaj", 16.sp, K.dim)
                    BasicTextField(text, { v ->
                        text = v
                        Chat.typing(v.isNotEmpty())
                        Chat.draft(v)
                    }, textStyle = TextStyle(color = K.text, fontSize = 16.sp, fontFamily = Body, lineHeight = 22.sp), cursorBrush = SolidColor(K.orange),
                        maxLines = 5, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.animation.Crossfade(text.isNotBlank(), label = "send") { canSend ->
                if (canSend) Box(Modifier.size(52.dp).clip(RoundedCornerShape(50)).background(K.orange).clickable { Chat.sendText(text); text = "" },
                    contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Rounded.Send, "Gönder", tint = K.bg) }
                else VoiceButton()
            }
        }
    }
    viewer?.let { f -> PhotoViewer(Chat.file(f)) { viewer = null } }
    menu?.let { m -> MsgMenu(m) { menu = null } }
}

/** Mesaja basılı tutunca: WhatsApp gibi seçenekler */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MsgMenu(m: Msg, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onClose, containerColor = K.body2, dragHandle = { BottomSheetDefaults.DragHandle(color = K.line) }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 24.dp)) {
            T(SimpleDateFormat("d MMMM, HH:mm", Locale("tr")).format(Date(m.ts)) +
                if (m.mine && m.kind != "deleted") " · " + listOf("bekliyor", "ulaştı", "görüldü")[m.status] else "",
                13.sp, K.sub, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (m.kind == "text") MenuItem(Icons.Rounded.ContentCopy, "Kopyala") {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("mesaj", m.text)); onClose()
            }
            if (m.mine && m.kind != "deleted") MenuItem(Icons.Rounded.DeleteSweep, "Herkesten sil", K.red) { confirm = "all" }
            MenuItem(Icons.Rounded.Delete, "Benden sil", if (m.mine) K.text else K.red) { confirm = "me" }
        }
    }
    confirm?.let { c ->
        AlertDialog({ confirm = null },
            confirmButton = { TextButton({ if (c == "all") Chat.deleteForAll(m.id) else Chat.delete(m.id); confirm = null; onClose() }) {
                T(if (c == "all") "Herkesten sil" else "Benden sil", 16.sp, K.red, FontWeight.SemiBold) } },
            dismissButton = { TextButton({ confirm = null }) { T("Vazgeç", 16.sp, K.sub) } },
            title = { H(if (c == "all") "Herkesten silinsin mi?" else "Senden silinsin mi?", 22.sp) },
            text = { T(if (c == "all") "Mesaj iki telefonda da \"Bu mesaj silindi\" olarak görünecek. Karşı telefon şu an bağlı değilse bağlanınca silinir."
                else "Mesaj sadece bu telefondan kaldırılır. Karşı tarafta durmaya devam eder.", 15.sp, K.sub, lh = 20.sp) },
            containerColor = K.body2)
    }
}

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: androidx.compose.ui.graphics.Color = K.text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        T(label, 16.sp, color, FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: Msg, showName: Boolean, tail: Boolean, player: VoicePlayer, onPhoto: (String) -> Unit, onLong: () -> Unit) {
    val time = remember(m.ts) { SimpleDateFormat("HH:mm", Locale("tr")).format(Date(m.ts)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 290.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (m.mine || !tail) 18.dp else 4.dp, bottomEnd = if (m.mine && tail) 4.dp else 18.dp))
                .background(if (m.kind == "deleted") K.body else if (m.mine) K.orange else K.body2)
                .combinedClickable(onClick = { if (m.kind == "photo") m.file?.let(onPhoto) }, onLongClick = onLong)
                .padding(if (m.kind == "photo") 4.dp else 12.dp),
        ) {
            val fg = if (m.mine && m.kind != "deleted") K.bg else K.text
            if (!m.mine && showName) T(m.from, 12.sp, K.orange, FontWeight.SemiBold, modifier = Modifier.padding(horizontal = if (m.kind == "photo") 8.dp else 0.dp))
            when (m.kind) {
                "deleted" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, tint = fg.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    T(if (m.mine) "Bu mesajı sildin" else "Bu mesaj silindi", 15.sp, fg.copy(alpha = 0.65f))
                }
                "photo" -> Thumb(m.file)
                "voice" -> VoiceRow(m, player, fg)
                else -> T(m.text, 16.sp, fg, lh = 22.sp)
            }
            Row(Modifier.align(Alignment.End).padding(top = 2.dp, end = if (m.kind == "photo") 8.dp else 0.dp, bottom = if (m.kind == "photo") 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                T(time, 11.sp, fg.copy(alpha = 0.65f))
                if (m.mine && m.kind != "deleted") {
                    Spacer(Modifier.width(4.dp))
                    Icon(when (m.status) { 0 -> Icons.Rounded.Schedule; 1 -> Icons.Rounded.Done; else -> Icons.Rounded.DoneAll }, when (m.status) { 0 -> "Bekliyor"; 1 -> "Ulaştı"; else -> "Görüldü" },
                        tint = if (m.status == 2) K.bg else K.bg.copy(alpha = 0.55f), modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}

@Composable
private fun Thumb(name: String?) {
    val bmp by produceState<ImageBitmap?>(null, name) {
        value = name?.let { n -> runCatching {
            val f = Chat.file(n)
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
            var s = 1; while (o.outWidth / s > 700) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
        }.getOrNull() }
    }
    val b = bmp
    if (b != null) Image(b, "Fotoğraf", Modifier.width(240.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
    else Box(Modifier.size(200.dp, 150.dp).clip(RoundedCornerShape(14.dp)).background(K.body), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = K.orange, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun PhotoViewer(f: File, onClose: () -> Unit) {
    val bmp = remember(f) { runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(K.bg).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            bmp?.let { Image(it, "Fotoğraf", Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) }
        }
    }
}

/** Karşı taraf yazıyor: üç zıplayan nokta */
@Composable
private fun Typing(who: String) {
    val inf = rememberInfiniteTransition(label = "t")
    val p by inf.animateFloat(0f, 3f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "p")
    Row(Modifier.clip(RoundedCornerShape(18.dp)).background(K.body2).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        T("$who yazıyor", 14.sp, K.sub)
        Spacer(Modifier.width(8.dp))
        for (i in 0 until 3) {
            val up = if (p.toInt() == i) 1f else 0.35f
            Box(Modifier.padding(horizontal = 2.dp).offset(y = if (p.toInt() == i) (-3).dp else 0.dp).size(6.dp).clip(RoundedCornerShape(50)).background(K.text.copy(alpha = up)))
        }
    }
}

/** Canlı yazma: karşı tarafın taslağı, yanıp sönen imleçle */
@Composable
private fun LiveDraft(who: String, d: String) {
    val inf = rememberInfiniteTransition(label = "c")
    val a by inf.animateFloat(1f, 0f, infiniteRepeatable(tween(550), RepeatMode.Reverse), label = "a")
    Column(Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp)).background(K.body).padding(12.dp)) {
        T("$who yazıyor…", 12.sp, K.orange, FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.Bottom) {
            T(d, 16.sp, K.text.copy(alpha = 0.7f), lh = 22.sp, modifier = Modifier.weight(1f, fill = false))
            Box(Modifier.padding(start = 1.dp, bottom = 3.dp).size(2.dp, 18.dp).alpha(a).background(K.orange))
        }
    }
}

// ---------- sesli mesaj ----------
class VoicePlayer {
    var playing by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f)
    private var mp: MediaPlayer? = null
    fun toggle(m: Msg) {
        if (playing == m.id) { stop(); return }
        stop()
        val f = Chat.file(m.file ?: return)
        mp = runCatching { MediaPlayer().apply { setDataSource(f.path); prepare(); start(); setOnCompletionListener { stop() } } }.getOrNull()
        if (mp != null) playing = m.id
    }
    fun tick() { mp?.let { runCatching { progress = it.currentPosition.toFloat() / it.duration.coerceAtLeast(1) } } }
    fun stop() { runCatching { mp?.stop(); mp?.release() }; mp = null; playing = null; progress = 0f }
}

@Composable
private fun VoiceRow(m: Msg, p: VoicePlayer, fg: androidx.compose.ui.graphics.Color) {
    val me = p.playing == m.id
    LaunchedEffect(me) { while (me) { p.tick(); delay(100) } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(210.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).background(fg.copy(alpha = 0.15f)).clickable { p.toggle(m) }, contentAlignment = Alignment.Center) {
            Icon(if (me) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (me) "Durdur" else "Dinle", tint = fg)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            LinearProgressIndicator({ if (me) p.progress else 0f }, Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = fg, trackColor = fg.copy(alpha = 0.25f))
            Spacer(Modifier.height(4.dp))
            T("%d:%02d".format(m.dur / 60000, m.dur / 1000 % 60), 12.sp, fg.copy(alpha = 0.75f))
        }
    }
}

/** Basılı tut: kaydet, bırak: gönder */
@Composable
private fun VoiceButton() {
    val ctx = LocalContext.current
    var rec by remember { mutableStateOf<MediaRecorder?>(null) }
    var start by remember { mutableLongStateOf(0L) }
    var file by remember { mutableStateOf<File?>(null) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(rec) { while (rec != null) { now = System.currentTimeMillis(); delay(200) } }
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(if (rec != null) K.red else K.body2)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val f = Chat.file(UUID.randomUUID().toString() + ".m4a")
                    val r = runCatching {
                        (if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()).apply {
                            setAudioSource(MediaRecorder.AudioSource.MIC)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioEncodingBitRate(64000); setAudioSamplingRate(32000)
                            setOutputFile(f.path); prepare(); start()
                        }
                    }.getOrNull()
                    if (r != null) { rec = r; file = f; start = System.currentTimeMillis() }
                    tryAwaitRelease()
                    val dur = (System.currentTimeMillis() - start).toInt()
                    runCatching { rec?.stop() }; runCatching { rec?.release() }
                    rec = null
                    file?.let { if (r != null) Chat.sendVoice(it, dur) }
                    file = null
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Mic, "Basılı tut: sesli mesaj", tint = K.text)
    }
    if (rec != null) {
        val s = ((now - start) / 1000).toInt().coerceAtLeast(0)
        Popup(s)
    }
}

@Composable
private fun Popup(sec: Int) {
    androidx.compose.ui.window.Popup(alignment = Alignment.BottomCenter, offset = androidx.compose.ui.unit.IntOffset(0, -260)) {
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(K.red).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Mic, null, tint = K.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            H("Kaydediliyor %d:%02d · bırakınca gider".format(sec / 60, sec % 60), 16.sp)
        }
    }
}


/** Liste satırları: mesaj ya da gün ayırıcı. Ters sıralı (en yeni başta). */
private sealed interface ChatRow {
    val key: String
    data class Day(val label: String, override val key: String) : ChatRow
    data class Item(val m: Msg, val groupStart: Boolean, val groupEnd: Boolean) : ChatRow { override val key get() = m.id }
}

private fun dayLabel(ts: Long): String {
    val c = Calendar.getInstance(); val t = Calendar.getInstance().apply { timeInMillis = ts }
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    if (same(c, t)) return "Bugün"
    c.add(Calendar.DAY_OF_YEAR, -1); if (same(c, t)) return "Dün"
    return SimpleDateFormat("d MMMM EEEE", Locale("tr")).format(Date(ts))
}

private fun buildRows(msgs: List<Msg>): List<ChatRow> {
    val out = ArrayList<ChatRow>()
    for (i in msgs.indices) {
        val m = msgs[i]; val prev = msgs.getOrNull(i - 1); val next = msgs.getOrNull(i + 1)
        val newDay = prev == null || dayLabel(prev.ts) != dayLabel(m.ts)
        if (newDay) out += ChatRow.Day(dayLabel(m.ts), "day-" + m.id)
        fun same(a: Msg?, b: Msg) = a != null && a.mine == b.mine && a.from == b.from && kotlin.math.abs(a.ts - b.ts) < 3 * 60_000 && dayLabel(a.ts) == dayLabel(b.ts)
        out += ChatRow.Item(m, groupStart = newDay || !same(prev, m), groupEnd = !same(next, m))
    }
    return out.asReversed()
}

@Composable
private fun DayChip(label: String) = Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
    T(label, 12.sp, K.sub, FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(K.body).padding(horizontal = 12.dp, vertical = 5.dp))
}

@Composable
private fun EmptyChat(modifier: Modifier) = Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(64.dp).clip(RoundedCornerShape(50)).background(K.body), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Lock, null, tint = K.orange, modifier = Modifier.size(28.dp))
    }
    Spacer(Modifier.height(14.dp))
    H("Sohbet burada başlar", 20.sp)
    Spacer(Modifier.height(6.dp))
    T("Mesajlar internete çıkmaz, sadece bu telefonlarda saklanır.", 14.sp, K.sub, lh = 20.sp,
        modifier = Modifier.widthIn(max = 260.dp))
}

/** Üst bar: kişi(ler), durum satırı (yazıyor / bağlı / bekliyor), canlı yazma düğmesi */
@Composable
private fun ChatTopBar(r: RadioState, typers: Set<String>, live: Boolean, onLive: () -> Unit) {
    val title = when (r.peers.size) { 0 -> "Mesajlar"; 1 -> r.peers[0].name; else -> "Grup · ${r.peers.size} kişi" }
    val (sub, col) = when {
        typers.isNotEmpty() -> (if (r.peers.size > 1) typers.joinToString(", ") + " yazıyor…" else "yazıyor…") to K.green
        r.peers.isNotEmpty() -> (if (r.peers.size > 1) r.peers.joinToString(", ") { it.name } else "bağlı · yakında") to K.sub
        !r.on -> "Telsiz kapalı · mesajlar telsiz açılınca gider" to K.dim
        else -> "Kimse bağlı değil · mesajlar bekler" to K.dim
    }
    Row(Modifier.fillMaxWidth().background(K.body).padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(50)).background(if (r.peers.isEmpty()) K.body2 else K.orange), contentAlignment = Alignment.Center) {
            if (r.peers.size == 1) H(r.peers[0].name.take(1).uppercase(Locale("tr")), 20.sp, K.bg)
            else Icon(if (r.peers.size > 1) Icons.Rounded.Groups else Icons.Rounded.ChatBubbleOutline, null, tint = if (r.peers.isEmpty()) K.sub else K.bg, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            H(title, 20.sp)
            androidx.compose.animation.AnimatedContent(sub to col, label = "sub") { (t, c) -> T(t, 13.sp, c, FontWeight.Medium, maxLines = 1) }
        }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(if (live) K.orange.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onLive),
            contentAlignment = Alignment.Center) {
            Icon(if (live) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, if (live) "Canlı yazmayı kapat" else "Canlı yazmayı aç",
                tint = if (live) K.orange else K.sub, modifier = Modifier.size(22.dp))
        }
    }
}

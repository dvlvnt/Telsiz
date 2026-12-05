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
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

/**
 * Mesaj ekranı. WhatsApp alışkanlıkları: sağa kaydır = yanıtla, basılı tut = seç (çoklu seçim),
 * tek seçimde tepki şeridi, düzenle, bilgi; arama; aşağı in düğmesi.
 */
@Composable
fun ChatScreen(r: RadioState, c: ChatState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var live by remember { mutableStateOf(Chat.liveTyping(ctx)) }
    var viewer by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var editing by remember { mutableStateOf<Msg?>(null) }
    var info by remember { mutableStateOf<Msg?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hit by remember { mutableIntStateOf(0) }
    var flash by remember { mutableStateOf<String?>(null) }
    val replying by Chat.replying.collectAsState()
    val list = rememberLazyListState()
    val player = remember { VoicePlayer() }
    DisposableEffect(Unit) { onDispose { player.stop() } }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val typers = c.typing.filter { now - it.value < 5000 }.keys
    val rows = remember(c.msgs) { buildRows(c.msgs) }
    val typingCount = typers.size

    // yeni mesaj gelince en alttaysak aşağı in
    LaunchedEffect(c.msgs.size) { if (c.msgs.isNotEmpty() && list.firstVisibleItemIndex <= 3) list.animateScrollToItem(0) }
    val draftLen = typers.sumOf { c.drafts[it]?.length ?: 0 }
    LaunchedEffect(typingCount, draftLen / 40) { if (list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0) }
    val imeUp = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    LaunchedEffect(imeUp) { if (imeUp && c.msgs.isNotEmpty() && list.firstVisibleItemIndex <= 3) list.scrollToItem(0) }
    LaunchedEffect(flash) { if (flash != null) { delay(1400); flash = null } }

    fun jumpTo(id: String) {
        val i = rows.indexOfFirst { it is ChatRow.Item && it.m.id == id }
        if (i >= 0) scope.launch { list.animateScrollToItem(i + typingCount, -200); flash = id }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(Chat::sendPhoto) }
    val selMsgs = c.msgs.filter { it.id in selected }
    val results = remember(query, c.msgs) {
        if (query.length < 2) emptyList() else c.msgs.filter { it.kind == "text" && it.text.contains(query, true) }.asReversed()
    }
    LaunchedEffect(results, hit) { results.getOrNull(hit)?.let { jumpTo(it.id) } }

    BackHandler(selected.isNotEmpty() || searching || editing != null) {
        when { selected.isNotEmpty() -> selected = emptySet(); editing != null -> { editing = null; text = "" }; else -> { searching = false; query = "" } }
    }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        when {
            selected.isNotEmpty() -> SelectionBar(selMsgs,
                onClose = { selected = emptySet() },
                onReply = { Chat.replying.value = selMsgs.first(); selected = emptySet() },
                onCopy = {
                    val t = selMsgs.sortedBy { it.ts }.filter { it.kind == "text" }.joinToString("\n") { if (selMsgs.size > 1) "${it.from}: ${it.text}" else it.text }
                    ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("mesaj", t))
                    selected = emptySet()
                },
                onEdit = { val m = selMsgs.first(); editing = m; text = m.text; selected = emptySet() },
                onInfo = { info = selMsgs.first(); selected = emptySet() },
                onDelete = { askDelete = true },
                onAll = { selected = c.msgs.filter { it.kind != "deleted" }.map { it.id }.toSet() })
            searching -> SearchBar(query, results.size, hit,
                onQuery = { query = it; hit = 0 },
                onPrev = { if (results.isNotEmpty()) hit = (hit + 1) % results.size },
                onNext = { if (results.isNotEmpty()) hit = (hit - 1 + results.size) % results.size },
                onClose = { searching = false; query = "" })
            else -> ChatTopBar(r, typers, live, onSearch = { searching = true }) { live = !live; Chat.setLiveTyping(ctx, live) }
        }
        // tek mesaj seçiliyken tepki şeridi
        androidx.compose.animation.AnimatedVisibility(selMsgs.size == 1 && selMsgs.first().kind != "deleted") {
            val m = selMsgs.firstOrNull()
            Row(Modifier.fillMaxWidth().background(K.body).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                REACTIONS.forEach { e ->
                    val mine = m?.reactions?.get(Chat.me()) == e
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(if (mine) K.orange.copy(alpha = 0.25f) else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { m?.let { Chat.react(it.id, e) }; selected = emptySet() }, contentAlignment = Alignment.Center) {
                        androidx.compose.material3.Text(e, fontSize = 24.sp)
                    }
                }
            }
        }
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
                        is ChatRow.Item -> {
                            val m = row.m
                            val sel = m.id in selected
                            val hl = flash == m.id || (searching && results.getOrNull(hit)?.id == m.id)
                            Box(Modifier.fillMaxWidth().padding(top = if (row.groupStart) 8.dp else 2.dp)
                                .background(when { sel -> K.orange.copy(alpha = 0.14f); hl -> K.green.copy(alpha = 0.12f); else -> androidx.compose.ui.graphics.Color.Transparent }, RoundedCornerShape(8.dp))) {
                                SwipeToReply(enabled = selected.isEmpty() && m.kind != "deleted", onReply = { Chat.replying.value = m }) {
                                    Bubble(m, r.peers.size > 1 && row.groupStart, row.groupEnd, player, query.takeIf { searching },
                                        onTap = {
                                            if (selected.isNotEmpty()) selected = if (sel) selected - m.id else selected + m.id
                                            else if (m.kind == "photo") m.file?.let { viewer = it }
                                        },
                                        onLong = { selected = selected + m.id },
                                        onQuote = { m.replyTo?.let(::jumpTo) })
                                }
                            }
                        }
                    }
                }
            }
            if (c.msgs.isEmpty() && typers.isEmpty()) EmptyChat(Modifier.align(Alignment.Center))
            // aşağı in düğmesi
            val away by remember { derivedStateOf { list.firstVisibleItemIndex > 4 } }
            androidx.compose.animation.AnimatedVisibility(away, Modifier.align(Alignment.BottomEnd).padding(14.dp),
                enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut()) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(K.body2).clickable { scope.launch { list.animateScrollToItem(0) } },
                    contentAlignment = Alignment.Center) { Icon(Icons.Rounded.KeyboardDoubleArrowDown, "En alta in", tint = K.text) }
            }
        }
        androidx.compose.animation.AnimatedVisibility(live && editing == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Visibility, null, tint = K.orange, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                T("Canlı yazma açık: yazdıkların anında görünüyor", 12.sp, K.orange, FontWeight.Medium)
            }
        }
        // yanıt / düzenleme şeridi
        val ctxMsg = editing ?: replying
        androidx.compose.animation.AnimatedVisibility(ctxMsg != null) {
            val m = ctxMsg ?: return@AnimatedVisibility
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp).clip(RoundedCornerShape(14.dp)).background(K.body)
                .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (editing != null) Icons.Rounded.Edit else Icons.AutoMirrored.Rounded.Reply, null, tint = K.orange, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    T(if (editing != null) "Mesajı düzenle" else if (m.mine) "Kendine yanıt" else "${m.from} kişisine yanıt", 13.sp, K.orange, FontWeight.SemiBold)
                    T(m.preview(), 14.sp, K.sub, maxLines = 1)
                }
                IconBtn(Icons.Rounded.Close, "Vazgeç", K.sub) { if (editing != null) { editing = null; text = "" } else Chat.replying.value = null }
            }
        }
        // yazma çubuğu
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(K.body2).padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (editing == null) IconBtn(Icons.Rounded.AddPhotoAlternate, "Fotoğraf gönder", K.sub) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                else Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).padding(vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) T("Mesaj", 16.sp, K.dim)
                    BasicTextField(text, { v ->
                        text = v
                        if (editing == null) { Chat.typing(v.isNotEmpty()); Chat.draft(v) }
                    }, textStyle = TextStyle(color = K.text, fontSize = 16.sp, fontFamily = Body, lineHeight = 22.sp), cursorBrush = SolidColor(K.orange),
                        maxLines = 5, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.width(8.dp))
            androidx.compose.animation.Crossfade(text.isNotBlank() || editing != null, label = "send") { canSend ->
                if (canSend) Box(Modifier.size(52.dp).clip(RoundedCornerShape(50)).background(K.orange).clickable {
                    val e = editing
                    if (e != null) { Chat.edit(e.id, text); editing = null } else Chat.sendText(text)
                    text = ""
                }, contentAlignment = Alignment.Center) {
                    Icon(if (editing != null) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Send, if (editing != null) "Kaydet" else "Gönder", tint = K.bg)
                }
                else VoiceButton()
            }
        }
    }
    viewer?.let { f -> PhotoViewer(Chat.file(f)) { viewer = null } }
    info?.let { m -> InfoDialog(m) { info = null } }
    if (askDelete) DeleteDialog(selMsgs, onDone = { askDelete = false; selected = emptySet() }, onCancel = { askDelete = false })
}

/** Sağa çekince yanıtla: eşik geçilince titreşir, bırakınca yanıt açılır, balon yerine yaylanır */
@Composable
private fun SwipeToReply(enabled: Boolean, onReply: () -> Unit, content: @Composable () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val limit = with(density) { 72.dp.toPx() }
    Box(Modifier.fillMaxWidth().pointerInput(enabled) {
        if (!enabled) return@pointerInput
        detectHorizontalDragGestures(
            onDragEnd = { if (armed) onReply(); armed = false; scope.launch { x.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 500f)) } },
            onDragCancel = { armed = false; scope.launch { x.animateTo(0f) } },
        ) { ch, d ->
            val nx = (x.value + d * 0.6f).coerceIn(0f, limit * 1.3f)
            if (nx > 0f) ch.consume()
            scope.launch { x.snapTo(nx) }
            if (!armed && nx >= limit) { armed = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
            if (armed && nx < limit * 0.8f) armed = false
        }
    }) {
        // yanıt simgesi: çekildikçe belirir
        val p = (x.value / limit).coerceIn(0f, 1f)
        Box(Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(34.dp).alpha(p).clip(RoundedCornerShape(50))
            .background(if (armed) K.orange else K.body2), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.Reply, null, tint = if (armed) K.bg else K.text, modifier = Modifier.size(18.dp))
        }
        Box(Modifier.offset { IntOffset(x.value.roundToInt(), 0) }) { content() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: Msg, showName: Boolean, tail: Boolean, player: VoicePlayer, query: String?,
                   onTap: () -> Unit, onLong: () -> Unit, onQuote: () -> Unit) {
    val time = remember(m.ts) { SimpleDateFormat("HH:mm", Locale("tr")).format(Date(m.ts)) }
    val deleted = m.kind == "deleted"
    val fg = if (m.mine && !deleted) K.bg else K.text
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
        Column(
            Modifier.widthIn(max = 296.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (m.mine || !tail) 18.dp else 4.dp, bottomEnd = if (m.mine && tail) 4.dp else 18.dp))
                .background(if (deleted) K.body else if (m.mine) K.orange else K.body2)
                .combinedClickable(onClick = onTap, onLongClick = onLong)
                .padding(if (m.kind == "photo") 4.dp else 10.dp),
        ) {
            val inner = if (m.kind == "photo") Modifier.padding(horizontal = 8.dp) else Modifier
            if (!m.mine && showName) T(m.from, 12.sp, K.orange, FontWeight.SemiBold, modifier = inner.padding(bottom = 2.dp))
            // alıntı kutusu (yan çubuk yok: tam renkli kutu + isim)
            if (m.replyTo != null && !deleted) Column(
                Modifier.padding(bottom = 6.dp).then(if (m.kind == "photo") Modifier.padding(4.dp) else Modifier).widthIn(min = 120.dp)
                    .clip(RoundedCornerShape(10.dp)).background(if (m.mine) K.bg.copy(alpha = 0.14f) else K.bg.copy(alpha = 0.35f))
                    .clickable(onClick = onQuote).padding(horizontal = 10.dp, vertical = 6.dp)) {
                T(m.replyFrom.ifBlank { "Mesaj" }, 12.sp, if (m.mine) K.bg else K.orange, FontWeight.SemiBold, maxLines = 1)
                T(m.replyText, 13.sp, fg.copy(alpha = 0.75f), maxLines = 2)
            }
            when (m.kind) {
                "deleted" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, tint = fg.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    T(if (m.mine) "Bu mesajı sildin" else "Bu mesaj silindi", 15.sp, fg.copy(alpha = 0.65f))
                }
                "photo" -> Thumb(m.file)
                "voice" -> VoiceRow(m, player, fg)
                else -> Highlighted(m.text, query, fg)
            }
            Row(Modifier.align(Alignment.End).padding(top = 2.dp, end = if (m.kind == "photo") 8.dp else 0.dp, bottom = if (m.kind == "photo") 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (m.edited && !deleted) { T("düzenlendi", 11.sp, fg.copy(alpha = 0.6f)); Spacer(Modifier.width(6.dp)) }
                T(time, 11.sp, fg.copy(alpha = 0.65f))
                if (m.mine && !deleted) {
                    Spacer(Modifier.width(4.dp))
                    Icon(when (m.status) { 0 -> Icons.Rounded.Schedule; 1 -> Icons.Rounded.Done; else -> Icons.Rounded.DoneAll }, when (m.status) { 0 -> "Bekliyor"; 1 -> "Ulaştı"; else -> "Görüldü" },
                        tint = if (m.status == 2) K.bg else K.bg.copy(alpha = 0.55f), modifier = Modifier.size(15.dp))
                }
            }
        }
        // tepkiler
        if (m.reactions.isNotEmpty() && !deleted) {
            val grouped = m.reactions.values.groupingBy { it }.eachCount()
            Row(Modifier.offset(y = (-6).dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(12.dp)).background(K.body2)
                .padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                grouped.forEach { (e, n) ->
                    androidx.compose.material3.Text(e, fontSize = 14.sp)
                    if (n > 1) T("$n", 12.sp, K.sub, modifier = Modifier.padding(end = 4.dp))
                }
            }
        }
    }
}

/** Aramada eşleşen kısmı vurgula */
@Composable
private fun Highlighted(text: String, q: String?, fg: androidx.compose.ui.graphics.Color) {
    if (q.isNullOrBlank() || q.length < 2) { T(text, 16.sp, fg, lh = 22.sp); return }
    val a = androidx.compose.ui.text.buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val j = text.indexOf(q, i, ignoreCase = true)
            if (j < 0) { append(text.substring(i)); break }
            append(text.substring(i, j))
            pushStyle(androidx.compose.ui.text.SpanStyle(background = K.green.copy(alpha = 0.45f), fontWeight = FontWeight.SemiBold))
            append(text.substring(j, j + q.length)); pop()
            i = j + q.length
        }
    }
    androidx.compose.material3.Text(a, color = fg, fontSize = 16.sp, fontFamily = Body, lineHeight = 22.sp)
}

/** Seçim modu üst barı */
@Composable
private fun SelectionBar(sel: List<Msg>, onClose: () -> Unit, onReply: () -> Unit, onCopy: () -> Unit, onEdit: () -> Unit,
                         onInfo: () -> Unit, onDelete: () -> Unit, onAll: () -> Unit) {
    val one = sel.size == 1
    val m = sel.firstOrNull()
    Row(Modifier.fillMaxWidth().background(K.body2).padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.Rounded.Close, "Seçimi kapat", K.text, onClick = onClose)
        H("${sel.size}", 22.sp, modifier = Modifier.padding(start = 4.dp).weight(1f))
        if (one && m?.kind != "deleted") IconBtn(Icons.AutoMirrored.Rounded.Reply, "Yanıtla", K.text, onClick = onReply)
        if (sel.any { it.kind == "text" }) IconBtn(Icons.Rounded.ContentCopy, "Kopyala", K.text, onClick = onCopy)
        if (one && m != null && Chat.canEdit(m)) IconBtn(Icons.Rounded.Edit, "Düzenle", K.text, onClick = onEdit)
        if (one && m?.mine == true && m.kind != "deleted") IconBtn(Icons.Rounded.Info, "Mesaj bilgisi", K.text, onClick = onInfo)
        IconBtn(Icons.Rounded.SelectAll, "Tümünü seç", K.text, onClick = onAll)
        IconBtn(Icons.Rounded.Delete, "Sil", K.red, onClick = onDelete)
    }
}

/** Arama barı: yukarı/aşağı ile eşleşmeler arasında gez */
@Composable
private fun SearchBar(q: String, count: Int, hit: Int, onQuery: (String) -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit) {
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Row(Modifier.fillMaxWidth().background(K.body).padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Aramayı kapat", K.text, onClick = onClose)
        Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
            if (q.isEmpty()) T("Mesajlarda ara", 16.sp, K.dim)
            BasicTextField(q, onQuery, singleLine = true, textStyle = TextStyle(color = K.text, fontSize = 16.sp, fontFamily = Body),
                cursorBrush = SolidColor(K.orange), modifier = Modifier.fillMaxWidth().focusRequester(fr))
        }
        if (q.length >= 2) T(if (count == 0) "Yok" else "${hit + 1}/$count", 13.sp, K.sub)
        IconBtn(Icons.Rounded.KeyboardArrowUp, "Önceki eşleşme", if (count > 0) K.text else K.dim, onClick = onPrev)
        IconBtn(Icons.Rounded.KeyboardArrowDown, "Sonraki eşleşme", if (count > 0) K.text else K.dim, onClick = onNext)
    }
}

@Composable
private fun InfoDialog(m: Msg, onClose: () -> Unit) {
    val f = SimpleDateFormat("d MMM HH:mm", Locale("tr"))
    AlertDialog(onClose, confirmButton = { TextButton(onClose) { T("Tamam", 16.sp, K.orange, FontWeight.SemiBold) } },
        title = { H("Mesaj bilgisi", 22.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoLine(Icons.AutoMirrored.Rounded.Send, "Gönderildi", f.format(Date(m.ts)))
                InfoLine(Icons.Rounded.Done, "Ulaştı", if (m.status >= 1) (if (m.deliveredAt > 0) f.format(Date(m.deliveredAt)) else "evet") else "henüz değil")
                InfoLine(Icons.Rounded.DoneAll, "Görüldü", if (m.status >= 2) (if (m.seenAt > 0) f.format(Date(m.seenAt)) else "evet") else "henüz değil")
            }
        }, containerColor = K.body2)
}

@Composable
private fun InfoLine(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, v: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, tint = K.sub, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(12.dp))
    T(label, 15.sp, K.text, FontWeight.Medium, modifier = Modifier.weight(1f)); T(v, 15.sp, K.sub)
}

@Composable
private fun DeleteDialog(sel: List<Msg>, onDone: () -> Unit, onCancel: () -> Unit) {
    val allMine = sel.isNotEmpty() && sel.all { it.mine && it.kind != "deleted" }
    AlertDialog(onCancel, confirmButton = {}, containerColor = K.body2,
        title = { H(if (sel.size == 1) "Mesaj silinsin mi?" else "${sel.size} mesaj silinsin mi?", 22.sp) },
        text = {
            Column {
                if (allMine) {
                    TextButton({ sel.forEach { Chat.deleteForAll(it.id) }; onDone() }, Modifier.fillMaxWidth()) { T("Herkesten sil", 16.sp, K.red, FontWeight.SemiBold) }
                    T("İki telefonda da \"silindi\" olarak görünür. Karşı telefon bağlı değilse bağlanınca silinir.", 13.sp, K.sub, lh = 18.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
                }
                TextButton({ sel.forEach { Chat.delete(it.id) }; onDone() }, Modifier.fillMaxWidth()) { T("Benden sil", 16.sp, K.red, FontWeight.SemiBold) }
                TextButton(onCancel, Modifier.fillMaxWidth()) { T("Vazgeç", 16.sp, K.sub) }
            }
        })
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
    var speed by mutableFloatStateOf(1f)
    private var mp: MediaPlayer? = null
    fun cycleSpeed() {
        speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        mp?.let { runCatching { it.playbackParams = it.playbackParams.setSpeed(speed) } }
    }
    fun toggle(m: Msg) {
        if (playing == m.id) { stop(); return }
        stop()
        val f = Chat.file(m.file ?: return)
        mp = runCatching { MediaPlayer().apply { setDataSource(f.path); prepare(); runCatching { playbackParams = playbackParams.setSpeed(speed) }; start(); setOnCompletionListener { stop() } } }.getOrNull()
        if (mp != null) playing = m.id
    }
    fun tick() { mp?.let { runCatching { progress = it.currentPosition.toFloat() / it.duration.coerceAtLeast(1) } } }
    fun stop() { runCatching { mp?.stop(); mp?.release() }; mp = null; playing = null; progress = 0f }
}

@Composable
private fun VoiceRow(m: Msg, p: VoicePlayer, fg: androidx.compose.ui.graphics.Color) {
    val me = p.playing == m.id
    LaunchedEffect(me) { while (me) { p.tick(); delay(100) } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.width(240.dp)) {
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
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(16.dp)).background(fg.copy(alpha = 0.15f)).clickable { p.cycleSpeed() },
            contentAlignment = Alignment.Center) { T((if (p.speed == 1f) "1" else if (p.speed == 1.5f) "1,5" else "2") + "×", 12.sp, fg, FontWeight.SemiBold) }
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
private fun ChatTopBar(r: RadioState, typers: Set<String>, live: Boolean, onSearch: () -> Unit, onLive: () -> Unit) {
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
        IconBtn(Icons.Rounded.Search, "Mesajlarda ara", K.sub, onClick = onSearch)
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(if (live) K.orange.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onLive),
            contentAlignment = Alignment.Center) {
            Icon(if (live) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, if (live) "Canlı yazmayı kapat" else "Canlı yazmayı aç",
                tint = if (live) K.orange else K.sub, modifier = Modifier.size(22.dp))
        }
    }
}

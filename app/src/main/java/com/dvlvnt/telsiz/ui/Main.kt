package com.dvlvnt.telsiz.ui

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvlvnt.telsiz.svc.Radio
import com.dvlvnt.telsiz.svc.RadioState

@Composable
fun NameScreen(initial: String, onDone: (String) -> Unit) {
    var n by remember { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize().background(K.bg).systemBarsPadding().imePadding().padding(24.dp)) {
        Spacer(Modifier.height(40.dp))
        H("Telsiz", 46.sp)
        Spacer(Modifier.height(6.dp))
        T("Yakındaki telefonlarla internetsiz bas-konuş. Önce adını yaz; karşı tarafta \"Levent konuşuyor\" gibi görünecek.", 16.sp, K.sub, lh = 22.sp)
        Spacer(Modifier.height(28.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.body2).padding(16.dp)) {
            if (n.isEmpty()) T("Adın", 22.sp, K.dim)
            BasicTextField(n, { n = it.take(20) }, singleLine = true,
                textStyle = TextStyle(color = K.text, fontSize = 22.sp, fontFamily = Chakra, fontWeight = FontWeight.Bold),
                cursorBrush = SolidColor(K.orange), modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.weight(1f))
        Btn("Devam", if (n.isBlank()) K.body2 else K.orange, if (n.isBlank()) K.dim else K.bg, Modifier.fillMaxWidth()) { if (n.isNotBlank()) onDone(n) }
    }
}

@Composable
fun RadioScreen(s: RadioState, problem: String?, onFix: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit, onPower: () -> Unit) {
    val ctx = LocalContext.current
    val reduce = remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    val talker = s.peers.firstOrNull { it.talking }

    Column(Modifier.fillMaxSize().background(K.bg)) {
        // üst bar: başlık + kanal durumu, ayarlar, güç
        Row(Modifier.fillMaxWidth().background(K.body).padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                H("Telsiz", 22.sp)
                T(when { !s.on -> "Kapalı"; s.peers.isEmpty() -> "Kanal açık · aranıyor"; else -> "Kanal açık · ${s.peers.size} bağlı" }, 13.sp,
                    if (s.on && s.peers.isNotEmpty()) K.green else K.sub, FontWeight.Medium)
            }
            IconBtn(Icons.Rounded.Tune, "Ayarlar", K.sub, onClick = onSettings)
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(if (s.on) K.orange.copy(alpha = 0.18f) else K.body2).clickable(onClick = onPower),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PowerSettingsNew, if (s.on) "Telsizi kapat" else "Telsizi aç", tint = if (s.on) K.orange else K.dim, modifier = Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(14.dp))
        // ekran
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF0F1412))
                .border(1.dp, K.line, RoundedCornerShape(18.dp)).padding(18.dp),
        ) {
            val (msg, col) = when {
                !s.on -> "Kapalı" to K.dim
                s.talking -> "Konuşuyorsun" to K.orange
                talker != null -> "${talker.name} konuşuyor" to K.green
                s.peers.isEmpty() -> "Telefon aranıyor…" to K.sub
                else -> "Hazır" to K.green
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SignalBars(if (s.talking) s.micLevel else talker?.level ?: 0f, if (s.talking) K.orange else K.green, s.on)
                Spacer(Modifier.width(12.dp))
                H(msg, 26.sp, col)
            }
            Spacer(Modifier.height(10.dp))
            if (s.peers.isEmpty()) T(if (s.on) "Diğer telefonda da Telsiz'i aç. Birbirlerini kendileri bulur." else "Açmak için sağ üstteki düğmeye bas.", 14.sp, K.sub, lh = 19.sp)
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.peers.take(4).forEach { p ->
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(if (p.talking) K.green.copy(alpha = 0.16f) else K.body).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(if (p.talking) K.green else K.sub))
                        Spacer(Modifier.width(6.dp))
                        T(p.name, 14.sp, K.text, FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
        if (s.on && (problem != null || s.note != null)) {
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.red.copy(alpha = 0.12f)).padding(14.dp)) {
                T(when (problem) {
                    "loc" -> "Konum kapalı. Bu telefonda yakındaki telefonları bulmak için konum açık olmalı (konumun kullanılmaz, Android'in kuralı)."
                    "bt" -> "Bluetooth kapalı. Telsiz için Bluetooth açık olmalı."
                    else -> s.note ?: ""
                }, 14.sp, K.text, lh = 19.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (problem != null) Btn(if (problem == "loc") "Konumu aç" else "Bluetooth'u aç", K.orange, K.bg, Modifier.weight(1f), onFix)
                    Btn("Tekrar dene", K.body2, K.text, Modifier.weight(1f), onRetry)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Ptt(s, reduce)
        }
        BottomControls(s)
        }
    }
}

/** Küçük sinyal çubukları: ses seviyesini gösterir */
@Composable
private fun SignalBars(level: Float, color: Color, on: Boolean) {
    val lv by animateFloatAsState(level, tween(120), label = "lv")
    Canvas(Modifier.size(width = 34.dp, height = 24.dp)) {
        val n = 5; val gap = 3.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val h = size.height * (i + 1) / n
            val lit = on && lv * n > i
            drawRect(if (lit) color else K.line, Offset(i * (w + gap), size.height - h), androidx.compose.ui.geometry.Size(w, h))
        }
    }
}

/** Büyük bas-konuş düğmesi: hoparlör ızgarası, konuşurken turuncu dalgalar, dinlerken yeşil */
@Composable
private fun Ptt(s: RadioState, reduce: Boolean) {
    val talker = s.peers.firstOrNull { it.talking }
    val active = s.talking || talker != null
    val col = if (s.talking) K.orange else K.green
    val lvl = if (s.talking) s.micLevel else talker?.level ?: 0f
    val inf = rememberInfiniteTransition(label = "w")
    val wave by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave")
    val press by animateFloatAsState(if (s.talking) 0.94f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "p")
    val lv by animateFloatAsState(lvl, tween(100), label = "l")

    Box(
        Modifier.size(300.dp).semantics { contentDescription = "Bas-konuş düğmesi. Basılı tutarak konuş." }
            .pointerInput(s.on) {
                if (!s.on) return@pointerInput
                detectTapGestures(onPress = {
                    Radio.pttDown()
                    tryAwaitRelease()
                    Radio.pttUp()
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 * 0.72f * press
            // dalgalar
            if (active && !reduce) for (k in 0 until 3) {
                val ph = (wave + k / 3f) % 1f
                drawCircle(col.copy(alpha = (1 - ph) * (0.25f + lv * 0.5f)), r + (size.minDimension / 2 - r) * ph, center, style = Stroke((2 + lv * 6).dp.toPx()))
            }
            // gövde
            drawCircle(Brush.radialGradient(listOf(K.body2, K.body), center, r), r, center)
            drawCircle(if (s.talking) K.orange else if (talker != null) K.green.copy(alpha = 0.7f) else K.line, r, center, style = Stroke(5.dp.toPx()))
            // hoparlör ızgarası
            val step = 13.dp.toPx(); val dot = 2.6.dp.toPx()
            var y = center.y - r + step
            while (y < center.y + r) {
                var x = center.x - r + step
                while (x < center.x + r) {
                    val d = (Offset(x, y) - center).getDistance()
                    if (d < r * 0.78f) {
                        val a = if (active) (0.35f + lv * 0.65f * (1 - d / r)) else 0.22f
                        drawCircle((if (active) col else K.text).copy(alpha = a), dot, Offset(x, y))
                    }
                    x += step
                }
                y += step
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (s.talking) Icons.Rounded.Mic else Icons.Rounded.MicNone, null, tint = if (s.on) (if (s.talking) K.orange else K.text) else K.dim, modifier = Modifier.size(44.dp))
            H(if (s.talking) "Konuş" else "Bas", 22.sp, if (s.on) K.text else K.dim)
        }
    }
}

@Composable
fun SettingsDialog(name: String, beeps: Boolean, volKey: Boolean, onName: (String) -> Unit, onBeeps: (Boolean) -> Unit, onVolKey: (Boolean) -> Unit, onClose: () -> Unit) {
    var n by remember { mutableStateOf(name) }
    AlertDialog(onClose, confirmButton = { TextButton({ if (n.isNotBlank()) onName(n); onClose() }) { T("Tamam", 16.sp, K.orange, FontWeight.SemiBold) } },
        title = { H("Ayarlar", 24.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column {
                    T("Adın", 13.sp, K.sub)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(K.body).padding(12.dp)) {
                        BasicTextField(n, { n = it.take(20) }, singleLine = true,
                            textStyle = TextStyle(color = K.text, fontSize = 18.sp, fontFamily = Chakra, fontWeight = FontWeight.Bold),
                            cursorBrush = SolidColor(K.orange), modifier = Modifier.fillMaxWidth())
                    }
                    T("Ad değişikliği telsizi kapatıp açınca geçerli olur.", 12.sp, K.dim)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Telsiz sesleri (bip)", 16.sp, modifier = Modifier.weight(1f)); Toggle(beeps, onBeeps)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Ses tuşu ile bas-konuş", 16.sp, modifier = Modifier.weight(1f)); Toggle(volKey, onVolKey)
                }
            }
        }, containerColor = K.body2)
}

@Composable
private fun Toggle(v: Boolean, on: (Boolean) -> Unit) = Switch(v, on,
    colors = SwitchDefaults.colors(checkedTrackColor = K.orange, checkedThumbColor = K.text, uncheckedTrackColor = K.body, uncheckedThumbColor = K.dim, uncheckedBorderColor = K.line))

@Composable
fun PairDialog(name: String, code: String, onAnswer: (Boolean) -> Unit) = AlertDialog({ onAnswer(false) },
    confirmButton = { TextButton({ onAnswer(true) }) { T("Bağlan", 16.sp, K.orange, FontWeight.SemiBold) } },
    dismissButton = { TextButton({ onAnswer(false) }) { T("Reddet", 16.sp, K.sub) } },
    title = { H("$name bağlanmak istiyor", 22.sp) },
    text = {
        Column {
            T("İki telefonda da aynı kod görünüyorsa bağlan. Bu kişiye bir sonraki sefer otomatik bağlanılır.", 15.sp, K.sub, lh = 20.sp)
            Spacer(Modifier.height(14.dp))
            H(code, 40.sp, K.orange)
        }
    }, containerColor = K.body2)

/**
 * Alt kontrol satırı: solda ses düğmesi (seviyeyi küçük çubuklarla gösterir).
 * Dokununca büyük, sürüklenebilir ses paneli açılır; 3 sn dokunulmazsa kendiliğinden kapanır.
 * İpucu yazısı ilk birkaç konuşmadan sonra gizlenir.
 */
@Composable
private fun BottomControls(s: RadioState) {
    val ctx = LocalContext.current
    var v by remember { mutableFloatStateOf(Radio.volume(ctx)) }
    var open by remember { mutableStateOf(false) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    val prefs = remember { ctx.getSharedPreferences("telsiz", android.content.Context.MODE_PRIVATE) }
    var talks by remember { mutableIntStateOf(prefs.getInt("talks", 0)) }
    LaunchedEffect(s.talking) { if (s.talking) { talks++; prefs.edit().putInt("talks", talks).apply() } }
    LaunchedEffect(open, touchedAt) { if (open) { kotlinx.coroutines.delay(3000); open = false } }
    fun setV(x: Float) { v = x.coerceIn(0f, 1f); Radio.setVolume(ctx, v); touchedAt = System.currentTimeMillis() }

    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        androidx.compose.animation.AnimatedVisibility(open,
            enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(18.dp)).background(K.body).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.Rounded.Remove, "Sesi kıs", K.text, 44.dp) { setV(v - 1f / 15) }
                // sürüklenebilir segmentli ses göstergesi
                androidx.compose.foundation.Canvas(Modifier.weight(1f).height(44.dp).padding(horizontal = 6.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { o -> setV(o.x / size.width) }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { ch, _ -> setV(ch.position.x / size.width) }
                    }) {
                    val n = 15; val gap = 3.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
                    for (i in 0 until n) {
                        val lit = v * n > i + 0.01f
                        val h = size.height * (0.35f + 0.65f * (i + 1) / n)
                        drawRoundRect(if (lit) (if (i >= 12) K.red else K.orange) else K.line,
                            Offset(i * (w + gap), size.height - h), androidx.compose.ui.geometry.Size(w, h),
                            androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                    }
                }
                IconBtn(Icons.Rounded.Add, "Sesi aç", K.text, 44.dp) { setV(v + 1f / 15) }
                H("${(v * 100).toInt()}", 20.sp, K.text, modifier = Modifier.width(44.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ses düğmesi: simge + mini seviye
            Row(Modifier.clip(RoundedCornerShape(24.dp)).background(if (open) K.orange.copy(alpha = 0.18f) else K.body)
                .clickable { v = Radio.volume(ctx); open = !open; touchedAt = System.currentTimeMillis() }
                .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when { v < 0.01f -> Icons.Rounded.VolumeOff; v < 0.5f -> Icons.Rounded.VolumeDown; else -> Icons.Rounded.VolumeUp },
                    "Ses seviyesi", tint = if (open) K.orange else K.text, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                androidx.compose.foundation.Canvas(Modifier.size(28.dp, 16.dp)) {
                    val n = 5; val gap = 2.dp.toPx(); val w = (size.width - gap * (n - 1)) / n
                    for (i in 0 until n) {
                        val h = size.height * (i + 1) / n
                        drawRect(if (v * n > i + 0.01f) K.orange else K.line, Offset(i * (w + gap), size.height - h), androidx.compose.ui.geometry.Size(w, h))
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            androidx.compose.animation.AnimatedVisibility(talks < 3 || !s.on, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                T(if (s.on) "Basılı tut ve konuş. Ağzına 10–15 cm yakın tut." else "Telsiz kapalı.", 13.sp, K.sub, lh = 18.sp)
            }
        }
    }
}

/** Alt gezinme: Material NavigationBar (sistem tuşlarının üstünde kalır), okunmamış rozetiyle */
@Composable
fun TabBar(tab: String, unread: Int, onTab: (String) -> Unit) {
    NavigationBar(containerColor = K.body, tonalElevation = 0.dp) {
        val colors = NavigationBarItemDefaults.colors(
            selectedIconColor = K.bg, selectedTextColor = K.orange, indicatorColor = K.orange,
            unselectedIconColor = K.sub, unselectedTextColor = K.sub)
        NavigationBarItem(tab == "radio", { onTab("radio") },
            icon = { Icon(Icons.Rounded.SettingsInputAntenna, null) },
            label = { T("Telsiz", 13.sp, if (tab == "radio") K.orange else K.sub, FontWeight.SemiBold) }, colors = colors)
        NavigationBarItem(tab == "msg", { onTab("msg") },
            icon = {
                BadgedBox(badge = { if (unread > 0) Badge(containerColor = K.green, contentColor = K.bg) { T("$unread", 11.sp, K.bg, FontWeight.SemiBold) } }) {
                    Icon(Icons.Rounded.ChatBubble, null)
                }
            },
            label = { T("Mesaj", 13.sp, if (tab == "msg") K.orange else K.sub, FontWeight.SemiBold) }, colors = colors)
    }
}

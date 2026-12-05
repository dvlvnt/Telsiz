package com.dvlvnt.telsiz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dvlvnt.telsiz.R

/** Şantiye telsizi: kömür gövde, ikaz turuncusu, alıcıda sinyal yeşili. */
object K {
    val bg = Color(0xFF16181A)
    val body = Color(0xFF202326)
    val body2 = Color(0xFF2A2E32)
    val line = Color(0xFF363B40)
    val text = Color(0xFFEDEBE6)
    val sub = Color(0xFF9EA3A6)
    val dim = Color(0xFF5E6468)
    val orange = Color(0xFFFF6A13)
    val green = Color(0xFF36D67A)
    val red = Color(0xFFFF4B3E)
}

val Chakra = FontFamily(Font(R.font.chakra_medium, FontWeight.Medium), Font(R.font.chakra_bold, FontWeight.Bold))
val Body = FontFamily(Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold))

@Composable
fun T(text: String, size: TextUnit = 15.sp, color: Color = K.text, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, lh: TextUnit = TextUnit.Unspecified) =
    Text(text, modifier, color = color, fontSize = size, fontFamily = Body, fontWeight = weight, maxLines = maxLines, lineHeight = lh, overflow = TextOverflow.Ellipsis)

@Composable
fun H(text: String, size: TextUnit, color: Color = K.text, weight: FontWeight = FontWeight.Bold, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, fontSize = size, fontFamily = Chakra, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
fun IconBtn(icon: ImageVector, desc: String, tint: Color = K.sub, size: Dp = 48.dp, onClick: () -> Unit) =
    Box(Modifier.size(size).clip(RoundedCornerShape(50)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = tint, modifier = Modifier.size(size * 0.48f))
    }

@Composable
fun Btn(label: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        H(label, 19.sp, fg)
    }

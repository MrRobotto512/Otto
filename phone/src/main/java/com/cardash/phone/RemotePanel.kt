package com.cardash.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.Remote

/*
 * The passenger remote: what the tablet is playing, with pause, skip and volume. It shows only while this phone is
 * linked and the tablet has said what is on; the buttons are the same ones the dashboard has.
 */
@Composable
internal fun RemotePanel() {
    val n = LinkClient.playing ?: return
    if (LinkClient.state != LinkClient.State.CONNECTED) return
    Label("Playing in the truck")
    Panel(pad = 16.dp) {
        Text(n.title ?: "Nothing playing", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = if (n.title != null) Ink else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (n.artist != null) Text(n.artist!!, fontFamily = Raj, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Key(Icons.Filled.SkipPrevious, "Previous", 52, n.canPrev) { LinkClient.remote(Remote.PREV) }
            Box(Modifier.size(68.dp).clip(CircleShape).background(Brush.horizontalGradient(listOf(Accent, Color(0xFF2B63F0)))).clickable { LinkClient.remote(Remote.TOGGLE) }, contentAlignment = Alignment.Center) {
                Icon(if (n.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (n.playing) "Pause" else "Play", Modifier.size(36.dp), tint = Color.White)
            }
            Key(Icons.Filled.SkipNext, "Next", 52, true) { LinkClient.remote(Remote.NEXT) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Key(Icons.AutoMirrored.Filled.VolumeDown, "Quieter", 46, n.vol > 0) { LinkClient.remote(Remote.VOL_DOWN) }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Line)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(n.vol.toFloat() / n.max).clip(RoundedCornerShape(4.dp)).background(Accent))
            }
            Spacer(Modifier.width(12.dp))
            Key(Icons.AutoMirrored.Filled.VolumeUp, "Louder", 46, n.vol < n.max) { LinkClient.remote(Remote.VOL_UP) }
        }
    }
}

@Composable
private fun Key(icon: ImageVector, what: String, size: Int, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.size(size.dp).clip(shape).background(PanelBot).border(1.dp, Line, shape).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, what, Modifier.size((size / 2).dp), tint = if (enabled) Ink else Faint)
    }
}

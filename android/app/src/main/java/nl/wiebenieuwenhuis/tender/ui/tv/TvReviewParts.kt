package nl.wiebenieuwenhuis.tender.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.EventRoute
import nl.wiebenieuwenhuis.tender.ui.components.LabelIcon
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.ItemCache
import nl.wiebenieuwenhuis.tender.ui.review.ReviewActions
import nl.wiebenieuwenhuis.tender.ui.review.ReviewEntry
import nl.wiebenieuwenhuis.tender.ui.review.isReviewed
import java.util.Date

/** A review item as a card: its picture, its labels, the time, a dot while it is not reviewed. */
@Composable
fun TvReviewCard(
    serverId: String,
    item: ReviewItem,
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val client = AppModel.connection(serverId)?.client
    TvCard(modifier, onLongClick = onLongClick, onFocus = onFocus, onClick = onClick) {
        RemoteImage(client?.thumbnailUrl(item), Modifier.fillMaxSize())
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            item.labels.take(3).forEach { LabelIcon(it, size = 18.dp) }
        }
        if (!item.isReviewed) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(9.dp).background(Color(0xFF5B9BFF), CircleShape))
        Text(
            if (item.inProgress) "LIVE" else Format.time(item.startTime),
            Modifier.align(Alignment.BottomStart).padding(6.dp)
                .background(if (item.inProgress) Color(0xFFE5484D) else Color.Black.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

/** The camera's name as Frigate shows it. */
fun cameraTitle(serverId: String, camera: String): String =
    AppModel.connection(serverId)?.camera(camera)?.displayName ?: Format.prettyName(camera)

/**
 * Holding OK on a review item: play, details, mark reviewed, save in Frigate, describe and delete,
 * in a panel.
 */
fun openReviewPanel(
    entry: ReviewEntry,
    actions: ReviewActions,
    nav: NavController,
    onPlay: () -> Unit,
    onMarkReviewed: (() -> Unit)? = null,
    returnTo: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val item = entry.item
    TvChrome.open(cameraTitle(entry.serverId, item.camera), Format.dateTime(Date((item.startTime * 1000).toLong())), returnTo) { close ->
        TvPanelRow(stringResource(R.string.review_play), icon = Icons.Filled.PlayArrow) { close(); onPlay() }
        TvPanelRow(stringResource(R.string.tv_details), icon = Icons.Outlined.Info) {
            close(); ItemCache.put(item); nav.navigate(EventRoute(entry.serverId, item.id))
        }
        if (onMarkReviewed != null && !item.isReviewed) TvPanelRow(stringResource(R.string.review_mark_reviewed), icon = Icons.Outlined.DoneAll) {
            close(); onMarkReviewed()
        }
        val req = actions.request(entry)
        if (req != null) TvPanelRow(stringResource(R.string.review_save_to_frigate), icon = Icons.Outlined.Save, enabled = !actions.isWorking) {
            close(); actions.saveToFrigate(req)
        }
        if (actions.canDescribe(entry)) TvPanelRow(stringResource(R.string.review_generate_description), icon = Icons.Outlined.AutoAwesome, enabled = !actions.isWorking) {
            close(); actions.describe(entry)
        }
        if (AppModel.connection(entry.serverId)?.isAdmin == true) TvPanelRow(stringResource(R.string.review_delete), icon = Icons.Outlined.DeleteOutline, destructive = true) {
            close(); actions.pendingDelete = entry
        }
    }
}

/**
 * The top of Review and Explore: the focused item's picture large at the right, fading into the
 * screen, with what it is at the left.
 */
@Composable
fun TvHero(
    imageUrl: String?,
    videoUrl: String?,
    overline: String,
    title: String,
    line: String,
    labels: List<String>,
    hint: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().height(196.dp)) {
        Box(Modifier.align(Alignment.TopEnd).fillMaxHeight().aspectRatio(16f / 9f)) {
            RemoteImage(imageUrl, Modifier.fillMaxSize())
            // The preview plays once the focus rests a moment.
            var play by remember(videoUrl) { mutableStateOf(false) }
            LaunchedEffect(videoUrl) { if (videoUrl != null) { kotlinx.coroutines.delay(900); play = true } }
            if (play && videoUrl != null) nl.wiebenieuwenhuis.tender.ui.live.LoopingVideo(videoUrl, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to TvColors.background, 0.45f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to TvColors.background)))
        }
        Column(Modifier.padding(start = TvSafeX, top = 6.dp).width(400.dp)) {
            Text(overline.uppercase(), fontSize = 11.sp, letterSpacing = 1.sp, color = TvColors.accent, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(title, Modifier.padding(top = 4.dp), fontSize = 27.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(line, Modifier.padding(top = 4.dp), fontSize = 14.sp, color = TvColors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (labels.isNotEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.take(4).forEach { l ->
                    Row(Modifier.height(24.dp).background(TvColors.pill, CircleShape).padding(start = 4.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LabelIcon(l, size = 17.dp)
                        Text(Format.labelName(l), fontSize = 12.sp, color = TvColors.text, maxLines = 1)
                    }
                }
            }
            Text(hint, Modifier.padding(top = 12.dp), fontSize = 12.sp, color = TvColors.dim, maxLines = 1)
        }
    }
}

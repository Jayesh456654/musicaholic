package dev.lelonio.square.ui.jam

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Bold
import com.adamglin.phosphoricons.Fill
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.bold.Users
import com.adamglin.phosphoricons.fill.Play
import com.adamglin.phosphoricons.regular.Copy
import com.adamglin.phosphoricons.regular.LinkSimple
import com.adamglin.phosphoricons.regular.Plus
import com.adamglin.phosphoricons.regular.QrCode
import com.adamglin.phosphoricons.regular.ShareNetwork
import com.adamglin.phosphoricons.regular.SignOut
import com.adamglin.phosphoricons.regular.Trash
import com.adamglin.phosphoricons.regular.User
import com.adamglin.phosphoricons.regular.WifiHigh
import com.adamglin.phosphoricons.regular.X
import dev.lelonio.square.R
import dev.lelonio.square.data.CatalogPlaylist
import dev.lelonio.square.playback.jam.JamQueueItem
import dev.lelonio.square.playback.jam.JamRoomState
import dev.lelonio.square.playback.jam.JamTrack
import dev.lelonio.square.playback.jam.SquareJamModels
import dev.lelonio.square.playback.jam.SquareJamReducer
import dev.lelonio.square.playback.jam.SquareJamSession
import dev.lelonio.square.playback.jam.SquareJamTransport
import dev.lelonio.square.ui.components.AmbientArtworkBackground
import dev.lelonio.square.ui.components.Artwork
import dev.lelonio.square.ui.components.TabHeader
import dev.lelonio.square.ui.glass.LiquidButton
import dev.lelonio.square.ui.glass.LiquidToggle
import dev.lelonio.square.ui.glass.LocalGlassEffectConfig
import dev.lelonio.square.ui.glass.backdrop.Backdrop
import dev.lelonio.square.ui.glass.backdrop.backdrops.layerBackdrop
import dev.lelonio.square.ui.glass.backdrop.backdrops.rememberLayerBackdrop
import dev.lelonio.square.ui.glass.glassGlowColor
import dev.lelonio.square.ui.glass.isLightGlassPage
import dev.lelonio.square.ui.glass.liquidGlass
import dev.lelonio.square.ui.glass.rememberGlassPressState
import dev.lelonio.square.ui.glass.shapes.ContinuousCapsule
import dev.lelonio.square.ui.player.GlassFilm
import dev.lelonio.square.ui.player.GlassSurface
import dev.lelonio.square.ui.player.JamSection
import dev.lelonio.square.ui.theme.Accent
import dev.lelonio.square.ui.theme.Ink
import dev.lelonio.square.ui.theme.InkDim
import dev.lelonio.square.ui.theme.pageGround

/**
 * Liquid Glass Group Jam tab:
 * - Up to 10 people listening in sync across Spotify (Soloist & librespot) & YouTube Music
 * - Join from anywhere via E2EE WebSocket relay (`wss://...`) or on the same Wi-Fi/hotspot
 * - 3D [DepthCarousel] suggestion deck combining everyone's songs & playlists
 */
@Composable
fun JamTabScreen(
    defaultName: String,
    currentTrack: JamTrack?,
    suggestedTracks: List<JamTrack>,
    suggestedPlaylists: List<CatalogPlaylist>,
    contentPadding: PaddingValues,
    showSpotifySoloistJam: Boolean,
    onPlayTrack: (JamTrack) -> Unit,
    onOpenPlaylist: (CatalogPlaylist) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ui by SquareJamSession.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { SquareJamSession.init(context) }
    LaunchedEffect(suggestedTracks) { SquareJamSession.updateLocalSuggestions(suggestedTracks) }

    var displayName by rememberSaveable(defaultName) {
        mutableStateOf(defaultName.ifBlank { ui.myName.ifBlank { "Listener" } })
    }
    var relayInput by rememberSaveable(ui.relayUrl) { mutableStateOf(ui.relayUrl) }
    var joinInput by rememberSaveable { mutableStateOf("") }
    var showSoloistJam by rememberSaveable { mutableStateOf(false) }

    val clipboardInvite = remember(ui.active) {
        clipboard.getText()?.text?.takeIf { SquareJamTransport.parseInvite(it) != null }
    }

    val room = ui.room
    val carouselItems = remember(room?.suggestions, suggestedTracks, suggestedPlaylists) {
        buildList {
            if (room != null && room.suggestions.isNotEmpty()) {
                room.suggestions.forEach { s ->
                    add(
                        DepthCarouselItem(
                            id = "room_${s.suggestedById}_${s.track.uri}",
                            title = s.track.title,
                            subtitle = s.track.artist,
                            artworkUrl = s.track.artworkUrl,
                            badge = s.suggestedByName,
                            track = s.track,
                        ),
                    )
                }
            } else {
                suggestedTracks.take(8).forEach { t ->
                    add(
                        DepthCarouselItem(
                            id = "track_${t.uri}",
                            title = t.title,
                            subtitle = t.artist,
                            artworkUrl = t.artworkUrl,
                            badge = "For everyone",
                            track = t,
                        ),
                    )
                }
            }
            suggestedPlaylists.take(6).forEach { pl ->
                add(
                    DepthCarouselItem(
                        id = "pl_${pl.uri}",
                        title = pl.name,
                        subtitle = pl.subtitle.orEmpty().ifBlank { "Suggested playlist" },
                        artworkUrl = pl.artworkUrl,
                        badge = "Playlist",
                        playlist = pl,
                    ),
                )
            }
        }.distinctBy { it.id }
    }

    val overline = if (ui.active) {
        stringResource(R.string.group_jam_live_overline, ui.memberCount, SquareJamModels.MAX_MEMBERS)
    } else {
        stringResource(R.string.group_jam_overline, SquareJamModels.MAX_MEMBERS)
    }

    // Local backdrop recorded strictly over the Jam background so GlassSurface,
    // LiquidButton, and LiquidToggle refract live artwork color with zero recursion.
    val jamBackdrop = rememberLayerBackdrop()
    val ambientArt = room?.playback?.track?.artworkUrl
        ?: currentTrack?.artworkUrl
        ?: carouselItems.firstOrNull()?.artworkUrl

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(pageGround())
                .layerBackdrop(jamBackdrop),
        ) {
            AmbientArtworkBackground(
                artworkModel = ambientArt,
                tone = Accent.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxSize(),
                enabled = ambientArt != null,
                toneFloor = 0.16f,
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding() + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item("header") {
                TabHeader(
                    title = stringResource(R.string.jam_title),
                    overline = overline,
                )
            }

            val errorText = ui.error
            if (!errorText.isNullOrBlank()) {
                item("error") {
                    GlassCard(jamBackdrop) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = SquareJamSession::clearError) {
                                Icon(
                                    PhosphorIcons.Regular.X,
                                    contentDescription = null,
                                    tint = InkDim,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (room == null) {
                item("setup") {
                    GlassCard(jamBackdrop) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.group_jam_intro),
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkDim,
                            )

                            // Anywhere (Relay) vs Same Wi-Fi mode toggle
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val anywhere = ui.mode == SquareJamSession.TransportKind.ANYWHERE_RELAY
                                LiquidButton(
                                    onClick = { SquareJamSession.setMode(SquareJamSession.TransportKind.ANYWHERE_RELAY) },
                                    backdrop = jamBackdrop,
                                    tint = if (anywhere) Accent else Color.Unspecified,
                                    contentHeight = 40.dp,
                                    contentPadding = 12.dp,
                                    flat = true,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        PhosphorIcons.Regular.LinkSimple,
                                        contentDescription = null,
                                        tint = Ink,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.group_jam_mode_anywhere),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Ink,
                                        maxLines = 1,
                                    )
                                }
                                LiquidButton(
                                    onClick = { SquareJamSession.setMode(SquareJamSession.TransportKind.SAME_WIFI) },
                                    backdrop = jamBackdrop,
                                    tint = if (!anywhere) Accent else Color.Unspecified,
                                    contentHeight = 40.dp,
                                    contentPadding = 12.dp,
                                    flat = true,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        PhosphorIcons.Regular.WifiHigh,
                                        contentDescription = null,
                                        tint = Ink,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        stringResource(R.string.group_jam_mode_wifi),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Ink,
                                        maxLines = 1,
                                    )
                                }
                            }

                            GlassInputPill(
                                value = displayName,
                                onValueChange = { displayName = it.take(32) },
                                placeholder = stringResource(R.string.group_jam_your_name),
                                icon = PhosphorIcons.Regular.User,
                                backdrop = jamBackdrop,
                            )

                            LiquidButton(
                                onClick = {
                                    SquareJamSession.startHost(
                                        displayName = displayName,
                                        anywhere = ui.mode == SquareJamSession.TransportKind.ANYWHERE_RELAY,
                                        relayInput = relayInput,
                                    )
                                },
                                backdrop = jamBackdrop,
                                enabled = !ui.busy,
                                tint = Accent,
                                contentHeight = 46.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (ui.busy) {
                                    CircularProgressIndicator(
                                        color = Ink,
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Icon(
                                        PhosphorIcons.Bold.Users,
                                        contentDescription = null,
                                        tint = Ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    stringResource(R.string.group_jam_start),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Ink,
                                )
                            }
                        }
                    }
                }

                item("join") {
                    GlassCard(jamBackdrop) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GlassInputPill(
                                value = joinInput,
                                onValueChange = { joinInput = it },
                                placeholder = stringResource(R.string.group_jam_join_hint),
                                icon = PhosphorIcons.Regular.QrCode,
                                backdrop = jamBackdrop,
                                imeAction = ImeAction.Go,
                                onSubmit = {
                                    if (joinInput.isNotBlank()) {
                                        SquareJamSession.joinRoom(joinInput, displayName)
                                    }
                                },
                            )
                            LiquidButton(
                                onClick = { SquareJamSession.joinRoom(joinInput, displayName) },
                                backdrop = jamBackdrop,
                                enabled = !ui.busy && joinInput.isNotBlank(),
                                surfaceColor = Ink.copy(alpha = 0.14f),
                                contentHeight = 44.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(R.string.jam_join),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Ink,
                                )
                            }
                            JamRow(
                                icon = PhosphorIcons.Regular.QrCode,
                                label = stringResource(R.string.jam_scan),
                                onClick = {
                                    runCatching {
                                        com.google.mlkit.vision.codescanner.GmsBarcodeScanning
                                            .getClient(context)
                                            .startScan()
                                            .addOnSuccessListener { code ->
                                                val raw = code.rawValue ?: return@addOnSuccessListener
                                                joinInput = raw
                                                SquareJamSession.joinRoom(raw, displayName)
                                            }
                                    }
                                },
                            )
                            if (clipboardInvite != null) {
                                JamRow(
                                    icon = PhosphorIcons.Regular.LinkSimple,
                                    label = stringResource(R.string.group_jam_join_clipboard),
                                    onClick = {
                                        joinInput = clipboardInvite
                                        SquareJamSession.joinRoom(clipboardInvite, displayName)
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                item("room_info") {
                    RoomHeaderCard(
                        room = room,
                        isHost = ui.isHost,
                        anywhere = ui.mode == SquareJamSession.TransportKind.ANYWHERE_RELAY,
                        inviteLink = ui.inviteLink,
                        backdrop = jamBackdrop,
                        onCopy = { link -> clipboard.setText(AnnotatedString(link)) },
                        onShare = { link ->
                            val send = Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, link)
                            context.startActivity(
                                Intent.createChooser(send, context.getString(R.string.jam_share))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                        onLeaveOrEnd = SquareJamSession::leaveOrEnd,
                    )
                }

                item("now_playing") {
                    NowPlayingCard(room = room, status = ui.status, backdrop = jamBackdrop)
                }

                if (ui.isHost) {
                    item("host_controls") {
                        GlassCard(jamBackdrop) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        stringResource(R.string.group_jam_guests_control),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = Ink,
                                    )
                                    Text(
                                        stringResource(R.string.group_jam_guests_control_note),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = InkDim,
                                    )
                                }
                                LiquidToggle(
                                    selected = { room.guestsCanControl },
                                    onSelect = SquareJamSession::setGuestsCanControl,
                                    backdrop = jamBackdrop,
                                    accent = Accent,
                                )
                            }
                        }
                    }
                }

                item("members_card") {
                    MembersCard(
                        room = room,
                        myId = ui.myId,
                        isHost = ui.isHost,
                        backdrop = jamBackdrop,
                        onKick = SquareJamSession::kickMember,
                    )
                }

                item("queue_header") {
                    GlassCard(jamBackdrop) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${stringResource(R.string.group_jam_queue)} (${room.queue.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Ink,
                                    modifier = Modifier.weight(1f),
                                )
                                if (currentTrack != null) {
                                    LiquidButton(
                                        onClick = { SquareJamSession.addTrackToQueue(currentTrack) },
                                        backdrop = jamBackdrop,
                                        contentHeight = 34.dp,
                                        contentPadding = 12.dp,
                                        flat = true,
                                    ) {
                                        Icon(
                                            PhosphorIcons.Regular.Plus,
                                            contentDescription = null,
                                            tint = Ink,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            stringResource(R.string.group_jam_add_current),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Ink,
                                        )
                                    }
                                }
                            }
                            if (room.queue.isEmpty()) {
                                Text(
                                    stringResource(R.string.group_jam_queue_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = InkDim,
                                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                                )
                            }
                        }
                    }
                }

                if (room.queue.isNotEmpty()) {
                    items(room.queue, key = { it.entryId }) { item ->
                        QueueRow(
                            item = item,
                            canPlay = SquareJamReducer.canControl(room, ui.myId),
                            canRemove = ui.isHost || item.addedById == ui.myId,
                            backdrop = jamBackdrop,
                            onPlay = { SquareJamSession.requestPlayTrack(item.track) },
                            onRemove = { SquareJamSession.removeFromQueue(item.entryId) },
                        )
                    }
                }
            }

            if (carouselItems.isNotEmpty()) {
                item("suggestions_heading") {
                    Column(Modifier.padding(horizontal = 22.dp, vertical = 2.dp)) {
                        Text(
                            stringResource(R.string.group_jam_suggestions_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Ink,
                        )
                        Text(
                            stringResource(
                                if (room != null) R.string.group_jam_suggestions_room_note
                                else R.string.group_jam_suggestions_idle_note,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = InkDim,
                        )
                    }
                }

                item("depth_carousel") {
                    DepthCarousel(
                        items = carouselItems,
                        backdrop = jamBackdrop,
                        depth = 220f,
                        spread = 90f,
                        tilt = 22f,
                        tiltDirection = TiltDirection.Right,
                        perspective = 1400f,
                        visibleCards = 4,
                        falloff = 0.2f,
                        blur = 6f,
                        autoplay = true,
                        loop = true,
                        onPrimaryAction = { item ->
                            val track = item.track
                            val pl = item.playlist
                            when {
                                track != null -> {
                                    if (room != null) {
                                        SquareJamSession.requestPlayTrack(track)
                                    } else {
                                        onPlayTrack(track)
                                    }
                                }
                                pl != null -> onOpenPlaylist(pl)
                            }
                        },
                        onQueueAction = if (room != null) { item ->
                            item.track?.let(SquareJamSession::addTrackToQueue)
                        } else null,
                    )
                }
            }

            if (showSpotifySoloistJam) {
                item("soloist_toggle") {
                    GlassCard(jamBackdrop) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { showSoloistJam = !showSoloistJam }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.group_jam_spotify_soloist),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Ink,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    if (showSoloistJam) "−" else "+",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = InkDim,
                                )
                            }
                            if (showSoloistJam) {
                                HorizontalDivider(color = Ink.copy(alpha = 0.08f))
                                JamSection()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomHeaderCard(
    room: JamRoomState,
    isHost: Boolean,
    anywhere: Boolean,
    inviteLink: String?,
    backdrop: Backdrop,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onLeaveOrEnd: () -> Unit,
) {
    GlassCard(backdrop) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.group_jam_room_code, room.code),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Ink,
                    )
                    val cap = if (room.isFull) {
                        stringResource(R.string.group_jam_full)
                    } else {
                        stringResource(
                            R.string.group_jam_capacity,
                            room.members.size,
                            SquareJamModels.MAX_MEMBERS,
                        )
                    }
                    val modeTag = stringResource(
                        if (anywhere) R.string.group_jam_mode_anywhere else R.string.group_jam_mode_wifi,
                    )
                    Text(
                        "$cap · $modeTag",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkDim,
                    )
                }
            }

            if (isHost && inviteLink != null) {
                val qr = remember(inviteLink) { qrBitmap(inviteLink) }
                if (qr != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = qr,
                            contentDescription = inviteLink,
                            modifier = Modifier
                                .size(172.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White)
                                .padding(10.dp),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LiquidButton(
                        onClick = { onShare(inviteLink) },
                        backdrop = backdrop,
                        tint = Accent,
                        contentHeight = 40.dp,
                        flat = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(PhosphorIcons.Regular.ShareNetwork, contentDescription = null, tint = Ink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.jam_share), style = MaterialTheme.typography.labelLarge, color = Ink)
                    }
                    LiquidButton(
                        onClick = { onCopy(inviteLink) },
                        backdrop = backdrop,
                        contentHeight = 40.dp,
                        flat = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(PhosphorIcons.Regular.Copy, contentDescription = null, tint = Ink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.jam_copy), style = MaterialTheme.typography.labelLarge, color = Ink)
                    }
                }
            }

            JamRow(
                icon = if (isHost) PhosphorIcons.Regular.X else PhosphorIcons.Regular.SignOut,
                label = stringResource(if (isHost) R.string.jam_end else R.string.jam_leave),
                tint = MaterialTheme.colorScheme.error,
                onClick = onLeaveOrEnd,
            )
        }
    }
}

@Composable
private fun NowPlayingCard(room: JamRoomState, status: String?, backdrop: Backdrop) {
    val track = room.playback.track
    GlassCard(backdrop) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.group_jam_now_playing),
                style = MaterialTheme.typography.labelLarge,
                color = InkDim,
            )
            if (track == null) {
                Text(
                    status ?: stringResource(R.string.group_jam_nothing_playing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkDim,
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Artwork(
                        url = track.artworkUrl,
                        title = track.title,
                        modifier = Modifier.size(50.dp),
                        corner = 12.dp,
                        decodeSize = 50.dp,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = InkDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        if (room.playback.playing) "Live" else "Paused",
                        style = MaterialTheme.typography.labelMedium,
                        color = InkDim,
                    )
                }
            }
        }
    }
}

@Composable
private fun MembersCard(
    room: JamRoomState,
    myId: String,
    isHost: Boolean,
    backdrop: Backdrop,
    onKick: (String) -> Unit,
) {
    GlassCard(backdrop) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                "${stringResource(R.string.group_jam_members)} (${room.members.size}/${SquareJamModels.MAX_MEMBERS})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Ink,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 8.dp),
            )
            room.members.forEachIndexed { index, member ->
                if (index > 0) HorizontalDivider(color = Ink.copy(alpha = 0.08f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Ink.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            member.name.take(1).uppercase(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Ink,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            member.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val role = listOfNotNull(
                            stringResource(R.string.jam_host).takeIf { member.isHost },
                            stringResource(R.string.jam_you).takeIf { member.id == myId },
                        ).joinToString(" · ")
                        if (role.isNotEmpty()) {
                            Text(role, style = MaterialTheme.typography.bodySmall, color = InkDim)
                        }
                    }
                    if (isHost && !member.isHost) {
                        IconButton(onClick = { onKick(member.id) }) {
                            Icon(
                                PhosphorIcons.Regular.X,
                                contentDescription = stringResource(R.string.group_jam_kick),
                                tint = InkDim,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun QueueRow(
    item: JamQueueItem,
    canPlay: Boolean,
    canRemove: Boolean,
    backdrop: Backdrop,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
) {
    GlassCard(backdrop) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                url = item.track.artworkUrl,
                title = item.track.title,
                modifier = Modifier.size(44.dp),
                corner = 10.dp,
                decodeSize = 44.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${item.track.artist} · ${stringResource(R.string.group_jam_added_by, item.addedByName)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canPlay) {
                IconButton(onClick = onPlay) {
                    Icon(
                        PhosphorIcons.Fill.Play,
                        contentDescription = stringResource(R.string.play),
                        tint = Ink,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (canRemove) {
                IconButton(onClick = onRemove) {
                    Icon(
                        PhosphorIcons.Regular.Trash,
                        contentDescription = null,
                        tint = InkDim,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassCard(backdrop: Backdrop, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    GlassSurface(
        backdrop = backdrop,
        shape = shape,
        surfaceColor = GlassFilm,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .border(0.75.dp, Ink.copy(alpha = 0.14f), shape),
    ) {
        content()
    }
}

@Composable
private fun GlassInputPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    icon: ImageVector,
    backdrop: Backdrop,
    imeAction: ImeAction = ImeAction.Done,
    onSubmit: (() -> Unit)? = null,
) {
    val light = isLightGlassPage()
    val shape = ContinuousCapsule()
    val press = rememberGlassPressState()
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .then(press.gestureModifier)
            .liquidGlass(
                config = LocalGlassEffectConfig.current,
                shape = shape,
                ownBackdrop = backdrop,
                backdropScale = 0.4f,
            )
            .then(press.glowModifier(glassGlowColor(light), radius = 1.5f))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = InkDim, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = TextStyle(fontSize = 14.sp, color = InkDim),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 14.sp, color = Ink),
                cursorBrush = SolidColor(Ink),
                keyboardOptions = KeyboardOptions(imeAction = imeAction),
                keyboardActions = KeyboardActions(onAny = { onSubmit?.invoke() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                PhosphorIcons.Regular.X,
                contentDescription = null,
                tint = InkDim,
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onValueChange("") },
            )
        }
    }
}

@Composable
private fun JamRow(
    icon: ImageVector,
    label: String,
    tint: Color = Ink,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = tint,
        )
    }
}

private fun qrBitmap(text: String): ImageBitmap? = runCatching {
    val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
        text,
        com.google.zxing.BarcodeFormat.QR_CODE,
        512,
        512,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 0),
    )
    val bitmap = android.graphics.Bitmap.createBitmap(
        matrix.width,
        matrix.height,
        android.graphics.Bitmap.Config.ARGB_8888,
    )
    for (y in 0 until matrix.height) {
        for (x in 0 until matrix.width) {
            bitmap.setPixel(
                x,
                y,
                if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE,
            )
        }
    }
    bitmap.asImageBitmap()
}.getOrNull()

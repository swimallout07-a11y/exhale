/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.playback

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import com.ozyern.exhale.R
import com.ozyern.exhale.lyrics.LyricsEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The screen [LockScreenLyrics] puts up over the keyguard: the cover blurred into the background,
 * the time, the line being sung large with its neighbours quiet around it, and the transport.
 * Swipe up to unlock; it also gets out of the way by itself once the phone is unlocked.
 */
class LockScreenLyricsActivity : ComponentActivity() {
    private var unlockReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        enableEdgeToEdge()
        val aod = LockScreenLyrics.aod
        if (aod) enterAodWindow()
        LockScreenLyrics.showing = true
        // Up: the notification that may have opened it has done its job.
        runCatching {
            getSystemService(android.app.NotificationManager::class.java)?.cancel(LockScreenLyrics.NOTIFICATION_ID)
        }

        // Unlocked some other way (fingerprint, face): nothing more to show.
        unlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_USER_PRESENT) {
                    LockScreenLyrics.aodDismissed = false
                    finish()
                }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            IntentFilter(Intent.ACTION_USER_PRESENT),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val player = LockScreenLyrics.player
        if (player == null) {
            finish()
            return
        }
        setContent {
            if (aod) AodLyricsScreen(player, onDismiss = ::dismissAod)
            else LockLyricsScreen(player, onUnlock = ::unlock)
        }
    }

    /**
     * The always-on style: the display is woken dimmed and held on for as long as music plays.
     * A touch (or playback stopping) hands the screen back to the system's own timeout.
     */
    private fun enterAodWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = AOD_BRIGHTNESS }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun dismissAod() {
        LockScreenLyrics.aodDismissed = true
        finish()
    }

    private fun unlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && keyguard?.isKeyguardLocked == true) {
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = finish()
                },
            )
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        LockScreenLyrics.showing = false
        unlockReceiver?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }
}

@Composable
private fun LockLyricsScreen(player: Player, onUnlock: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lines by LockScreenLyrics.lines.collectAsState()
    var index by remember { mutableIntStateOf(-1) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var artwork by remember { mutableStateOf<String?>(null) }
    var clock by remember { mutableStateOf(clockText(System.currentTimeMillis())) }

    LaunchedEffect(player) {
        while (isActive) {
            // This screen lives over the lock screen, and the display turns off under it: the
            // composition stays alive, so without this it polled twelve times a second, screen
            // dark, for as long as the music played.
            val power = context.getSystemService(android.os.PowerManager::class.java)
            while (power != null && !power.isInteractive) delay(500)
            index = currentIndex(LockScreenLyrics.lines.value, player.currentPosition)
            playing = player.isPlaying
            val meta = player.currentMediaItem?.mediaMetadata
            title = meta?.title?.toString().orEmpty()
            artist = meta?.artist?.toString().orEmpty()
            artwork = meta?.artworkUri?.toString()
            clock = clockText(System.currentTimeMillis())
            delay(150)
        }
    }

    var dragged by remember { mutableStateOf(0f) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragged < -120f) onUnlock()
                        dragged = 0f
                    },
                    onVerticalDrag = { _, amount -> dragged += amount },
                )
            },
    ) {
        AsyncImage(
            model = artwork,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .blur(60.dp),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.75f)),
                    ),
                ),
        )

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(36.dp))
            Text(
                text = clock.time,
                color = Color.White,
                fontSize = 72.sp,
                fontWeight = FontWeight.Light,
            )
            Text(
                text = clock.date,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 16.sp,
            )

            // The words: the line before, the line now, the two after.
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
            ) {
                LyricLine(lines.getOrNull(index - 1)?.text, Role.Past)
                AnimatedContent(
                    targetState = index,
                    transitionSpec = {
                        (slideInVertically(tween(360)) { it / 2 } + fadeIn(tween(360))) togetherWith
                            (slideOutVertically(tween(300)) { -it / 2 } + fadeOut(tween(220)))
                    },
                    label = "lockLyric",
                ) { i ->
                    LyricLine(lines.getOrNull(i)?.text ?: if (i < 0) "♪" else null, Role.Now)
                }
                LyricLine(lines.getOrNull(index + 1)?.text, Role.Next)
                LyricLine(lines.getOrNull(index + 2)?.text, Role.Later)
            }

            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Transport(R.drawable.skip_previous, 52) { player.seekToPreviousMediaItem() }
                Transport(if (playing) R.drawable.pause else R.drawable.play, 68) {
                    if (player.isPlaying) player.pause() else player.play()
                }
                Transport(R.drawable.skip_next, 52) { player.seekToNextMediaItem() }
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = "Swipe up to unlock",
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 13.sp,
                modifier = Modifier.clickable(onClick = onUnlock).padding(8.dp),
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

private enum class Role { Past, Now, Next, Later }

@Composable
private fun LyricLine(text: String?, role: Role) {
    if (text.isNullOrBlank()) {
        Spacer(Modifier.height(if (role == Role.Now) 44.dp else 28.dp))
        return
    }
    val (size, alpha) = when (role) {
        Role.Now -> 30 to 1f
        Role.Next -> 22 to 0.55f
        Role.Past -> 20 to 0.35f
        Role.Later -> 20 to 0.35f
    }
    Text(
        text = text,
        color = Color.White.copy(alpha = alpha),
        fontSize = size.sp,
        lineHeight = (size * 1.2f).sp,
        fontWeight = if (role == Role.Now) FontWeight.Bold else FontWeight.SemiBold,
        textAlign = TextAlign.Start,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (role == Role.Now) 10.dp else 6.dp),
    )
}

@Composable
private fun Transport(icon: Int, size: Int, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = if (size > 60) 0.22f else 0.12f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size((size * 0.44f).dp))
    }
}

/** Lowest brightness that still reads on an AMOLED panel; the window override, not the system setting. */
private const val AOD_BRIGHTNESS = 0.01f

/** Longest the always-on screen stays up with playback paused before it lets the display sleep. */
private const val AOD_PAUSE_GRACE_MS = 20_000L

/** How often the content moves, and by how much, so no pixel stays lit for long. */
private const val AOD_SHIFT_PERIOD_MS = 60_000L
private val AodShiftSteps = listOf(0 to 0, 14 to -10, -12 to 14, 10 to 18, -14 to -12)

/**
 * Pure black, nothing but the time, the line being sung and the next one. The text is kept
 * dim and the whole block drifts a few dp every minute against burn-in.
 */
@Composable
private fun AodLyricsScreen(player: Player, onDismiss: () -> Unit) {
    val lines by LockScreenLyrics.lines.collectAsState()
    var index by remember { mutableIntStateOf(-1) }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var clock by remember { mutableStateOf(clockText(System.currentTimeMillis())) }
    var shift by remember { mutableStateOf(0) }

    LaunchedEffect(player) {
        var pausedSince = 0L
        while (isActive) {
            index = currentIndex(LockScreenLyrics.lines.value, player.currentPosition)
            val meta = player.currentMediaItem?.mediaMetadata
            title = meta?.title?.toString().orEmpty()
            artist = meta?.artist?.toString().orEmpty()
            val now = System.currentTimeMillis()
            clock = clockText(now)
            if (player.isPlaying) {
                pausedSince = 0L
            } else {
                if (pausedSince == 0L) pausedSince = now
                if (now - pausedSince > AOD_PAUSE_GRACE_MS) onDismiss()
            }
            delay(250)
        }
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(AOD_SHIFT_PERIOD_MS)
            shift = (shift + 1) % AodShiftSteps.size
        }
    }

    val (dx, dy) = AodShiftSteps[shift]
    val dim = 0.72f
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp)
                .offset(x = dx.dp, y = dy.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(96.dp))
            Text(
                text = clock.time,
                color = Color.White.copy(alpha = dim),
                fontSize = 64.sp,
                fontWeight = FontWeight.Light,
            )
            Text(
                text = clock.date,
                color = Color.White.copy(alpha = dim * 0.7f),
                fontSize = 15.sp,
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
            ) {
                AnimatedContent(
                    targetState = index,
                    transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) },
                    label = "aodLyric",
                ) { i ->
                    Text(
                        text = lines.getOrNull(i)?.text ?: if (i < 0) "♪" else "",
                        color = Color.White.copy(alpha = dim),
                        fontSize = 28.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = lines.getOrNull(index + 1)?.text.orEmpty(),
                    color = Color.White.copy(alpha = dim * 0.45f),
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(title, color = Color.White.copy(alpha = dim * 0.8f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, color = Color.White.copy(alpha = dim * 0.55f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(72.dp))
        }
    }
}

/** The clock as drawn; equal values do not invalidate the screen, so it recomposes once a minute, not once a poll. */
private data class ClockText(val time: String, val date: String)

private var clockMinute = -1L
private var clockCache = ClockText("", "")

/** Main thread only. Formats once per minute and hands back the same value in between. */
private fun clockText(now: Long): ClockText {
    val minute = now / 60_000L
    if (minute != clockMinute) {
        val at = Date(now)
        val locale = Locale.getDefault()
        clockCache = ClockText(
            time = SimpleDateFormat("HH:mm", locale).format(at),
            date = SimpleDateFormat("EEEE, d MMMM", locale).format(at),
        )
        clockMinute = minute
    }
    return clockCache
}

/** The last line whose time has come, or -1 before the first. */
private fun currentIndex(lines: List<LyricsEntry>, position: Long): Int {
    var found = -1
    for (i in lines.indices) {
        if (lines[i].time <= position + 150) found = i else break
    }
    return found
}

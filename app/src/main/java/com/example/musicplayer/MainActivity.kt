package com.example.musicplayer

import android.Manifest
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.snackbar.Snackbar
import java.util.concurrent.Executors

data class Track(
    val title: String,
    val artist: String,
    val durationSeconds: Int,
    val uri: Uri?,
    val artwork: ByteArray?,
    @Transient var cachedBitmap: Bitmap? = null
)

private enum class AppPage(val navIndex: Int) {
    PLAYER(0), PLAYLISTS(2), SETTINGS(3)
}

class MainActivity : AppCompatActivity() {
    private val tracks = mutableListOf<Track>()
    private var index = 0
    private var playing = false
    private var seconds = 0
    private var activePage = AppPage.PLAYER

    private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val sansSerifMedium by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    private var musicService: MusicService? = null
    private var bound = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
            bound = true
            musicService = (binder as MusicService.LocalBinder).service()
            musicService?.setListener(serviceListener)
            musicService?.setTracks(tracks)
            index = musicService?.currentIndex ?: 0
            playing = musicService?.isPlaying ?: false
            seconds = musicService?.positionSeconds ?: 0
            render()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            musicService = null
        }
    }

    private val serviceListener = object : MusicServiceListener {
        override fun onStateChanged(index: Int, playing: Boolean, direction: Int) {
            if (isFinishing || isDestroyed) return
            val changedTrack = direction != 0
            this@MainActivity.index = index
            this@MainActivity.playing = playing
            if (changedTrack) seconds = 0
            renderText()
            if (changedTrack && tracks.size > 1) {
                animateCarousel(direction)
            } else {
                renderArtwork()
                applyCarouselPositions()
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("library", MODE_PRIVATE) }
    private val metadataExecutor = Executors.newSingleThreadExecutor()

    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var progress: SeekBar
    private lateinit var play: ImageView
    private lateinit var artwork: ImageView
    private lateinit var previousArt: ImageView
    private lateinit var nextArt: ImageView

    private lateinit var playerPage: View
    private lateinit var playlistsPage: View
    private lateinit var settingsPage: View
    private lateinit var playlistCount: TextView
    private lateinit var playlistEmptyState: TextView
    private lateinit var playlistSongs: LinearLayout
    private lateinit var navIndicator: View
    private lateinit var navTabStrip: View
    private lateinit var navigationBar: View
    private lateinit var mainView: View

    private val hideNavRunnable = Runnable { fadeOutNavigationBar() }
    private lateinit var navIcons: List<ImageView>
    private lateinit var navLabels: List<TextView>
    private val navIconColorAnimators = MutableList<ValueAnimator?>(4) { null }
    private val navLabelColorAnimators = MutableList<ValueAnimator?>(4) { null }

    private var dragView: View? = null
    private var dragOriginalIndex = -1
    private var dragStartRawY = 0f
    private var dragActive = false
    private val dragShiftMap = mutableMapOf<View, Float>()

    private val dragStartRunnable = Runnable {
        dragView?.let { view ->
            dragActive = true
            dragOriginalIndex = playlistSongs.indexOfChild(view)
            if (dragOriginalIndex < 0) {
                dragActive = false
                return@let
            }
            dragShiftMap.clear()
            view.parent?.requestDisallowInterceptTouchEvent(true)
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            view.animate()
                .translationZ(dp(12).toFloat())
                .scaleX(1.02f)
                .scaleY(1.02f)
                .alpha(0.95f)
                .setDuration(120L)
                .start()
        }
    }
    private val dragTouchSlop: Int get() = ViewConfiguration.get(this).scaledTouchSlop

    private val sideScaleX = 0.836f
    private val sideScaleY = 0.792f
    private val sideAlpha = 0.98f

    private val cardSpacing: Float
        get() {
            val dm = resources.displayMetrics
            val screenWidthDp = dm.widthPixels / dm.density
            return (screenWidthDp * 0.68f) * dm.density
        }

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult

        val existingUriStrings = tracks.mapNotNull { it.uri?.toString() }.toSet()
        val duplicateUriCount = uris.count { uri -> existingUriStrings.contains(uri.toString()) }
        val candidateUris = uris.filterNot { uri -> existingUriStrings.contains(uri.toString()) }

        candidateUris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some providers do not expose persistable permissions.
            }
        }

        metadataExecutor.execute {
            val imported = candidateUris.mapNotNull(::readTrack)
            val newlyAdded = mutableListOf<Track>()
            var metadataDuplicateCount = 0

            for (track in imported) {
                val isDuplicate = tracks.any { existing ->
                    (existing.uri != null && existing.uri == track.uri) ||
                    (existing.title.equals(track.title, ignoreCase = true) && existing.artist.equals(track.artist, ignoreCase = true))
                }
                if (isDuplicate) {
                    metadataDuplicateCount++
                } else {
                    newlyAdded += track
                }
            }

            val totalDuplicates = duplicateUriCount + metadataDuplicateCount

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (newlyAdded.isNotEmpty()) {
                    tracks += newlyAdded
                    saveUris()
                    musicService?.setTracks(tracks)
                    render()
                }

                val message = when {
                    newlyAdded.isEmpty() && totalDuplicates > 0 -> {
                        if (totalDuplicates == 1) "This song is already added" else "These songs are already added"
                    }
                    newlyAdded.isEmpty() -> {
                        "No playable audio was added"
                    }
                    totalDuplicates > 0 -> {
                        val addedText = if (newlyAdded.size == 1) "1 song" else "${newlyAdded.size} songs"
                        "Added $addedText ($totalDuplicates already added)"
                    }
                    else -> {
                        if (newlyAdded.size == 1) "Added 1 song" else "Added ${newlyAdded.size} songs"
                    }
                }

                Snackbar.make(findViewById(R.id.main), message, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            musicService?.let { seconds = it.positionSeconds }
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        applyResponsivePlayerUi()
        bindActions()
        findViewById<TextView>(R.id.versionValue).text = "Version ${appVersionName()}"

        val savedUris = prefs.getStringSet("uris", emptySet()).orEmpty().map(Uri::parse)
        metadataExecutor.execute {
            val restored = savedUris.mapNotNull(::readTrack)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    tracks += restored
                    musicService?.setTracks(tracks)
                    render()
                }
            }
        }

        bindService(Intent(this, MusicService::class.java), connection, BIND_AUTO_CREATE)
        render()
        navTabStrip.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateNavigation(activePage.navIndex, false)
        }
        navTabStrip.post { updateNavigation(activePage.navIndex, false) }
        scheduleNavAutoHide()
        handler.post(ticker)
    }

    private fun bindViews() {
        mainView = findViewById(R.id.main)
        navigationBar = findViewById(R.id.navigationBar)
        title = findViewById(R.id.songTitle)
        artist = findViewById(R.id.artistName)
        elapsed = findViewById(R.id.elapsedTime)
        total = findViewById(R.id.totalTime)
        progress = findViewById(R.id.progressBar)
        play = findViewById(R.id.playPauseButton)
        artwork = findViewById(R.id.albumArtwork)
        previousArt = findViewById(R.id.previousArtwork)
        nextArt = findViewById(R.id.nextArtwork)
        playerPage = findViewById(R.id.playerPage)
        playlistsPage = findViewById(R.id.playlistsPage)
        settingsPage = findViewById(R.id.settingsPage)
        playlistCount = findViewById(R.id.playlistCount)
        playlistEmptyState = findViewById(R.id.playlistEmptyState)
        playlistSongs = findViewById(R.id.playlistSongs)
        playlistSongs.clipChildren = false
        navIndicator = findViewById(R.id.navActiveIndicator)
        navTabStrip = findViewById(R.id.navTabStrip)
        navIcons = listOf(
            findViewById(R.id.playerNavIcon),
            findViewById(R.id.importNavIcon),
            findViewById(R.id.playlistsNavIcon),
            findViewById(R.id.settingsNavIcon)
        )
        navLabels = listOf(
            findViewById(R.id.playerNavLabel),
            findViewById(R.id.importNavLabel),
            findViewById(R.id.playlistsNavLabel),
            findViewById(R.id.settingsNavLabel)
        )
    }

    /** A touch on empty space wakes the nav bar; touches on controls leave it as-is. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val isControl = isTouchOnInteractiveControl(mainView, ev.rawX, ev.rawY)
            if (!isControl) {
                showNavigationBar()
            }
            scheduleNavAutoHide()
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Recursively checks if raw screen touch coordinates land on an interactive control. */
    private fun isTouchOnInteractiveControl(view: View, rawX: Float, rawY: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val left = location[0]
        val top = location[1]
        val right = left + view.width
        val bottom = top + view.height

        if (rawX < left || rawX > right || rawY < top || rawY > bottom) return false

        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (isTouchOnInteractiveControl(child, rawX, rawY)) return true
            }
        }
        return (view.isClickable || view.isLongClickable || view is SeekBar) &&
                view !== playerPage && view !== mainView && view !== playlistsPage && view !== settingsPage
    }

    private fun showNavigationBar() {
        navigationBar.animate().cancel()
        navigationBar.apply {
            visibility = View.VISIBLE
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Idle time gently fades the bar away. */
    private fun fadeOutNavigationBar() {
        if (navigationBar.visibility != View.VISIBLE) return
        navigationBar.animate().cancel()
        navigationBar.animate()
            .alpha(0f)
            .translationY(dp(20).toFloat())
            .setDuration(280L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { navigationBar.visibility = View.INVISIBLE }
            .start()
    }

    private fun scheduleNavAutoHide() {
        handler.removeCallbacks(hideNavRunnable)
        handler.postDelayed(hideNavRunnable, 4000L)
    }

    private fun bindActions() {
        findViewById<View>(R.id.importTab).setOnClickListener {
            pickAudio.launch(arrayOf("audio/*"))
        }
        findViewById<View>(R.id.playerTab).setOnClickListener { showPage(AppPage.PLAYER) }
        findViewById<View>(R.id.playlistsTab).setOnClickListener { showPage(AppPage.PLAYLISTS) }
        findViewById<View>(R.id.allSongsPlay).setOnClickListener {
            if (tracks.isEmpty()) {
                Snackbar.make(findViewById(R.id.main), "Import music to start listening", Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            musicService?.selectTrack(0)
            index = 0
            if (!playing) musicService?.togglePlayback()
            showPage(AppPage.PLAYER)
        }
        findViewById<View>(R.id.settingsTab).setOnClickListener { showPage(AppPage.SETTINGS) }
        findViewById<View>(R.id.previousButton).setOnClickListener { move(-1) }
        findViewById<View>(R.id.nextButton).setOnClickListener { move(1) }
        findViewById<View>(R.id.volumeUpButton).setOnClickListener { adjustVolume(1) }
        findViewById<View>(R.id.volumeDownButton).setOnClickListener { adjustVolume(-1) }
        play.setOnClickListener { togglePlayback() }
        progress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser && tracks.isNotEmpty()) {
                    seconds = tracks[index].durationSeconds * value / 100
                    musicService?.seekTo(seconds)
                    updateProgress()
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    private fun adjustVolume(delta: Int) {
        if (musicService != null) {
            musicService?.adjustVolume(delta)
        } else {
            val direction = if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        }
    }

    private fun showPage(target: AppPage) {
        if (target == activePage) {
            updateNavigation(target.navIndex, true)
            return
        }
        val outgoing = pageFor(activePage)
        val incoming = pageFor(target)
        outgoing.animate().cancel()
        incoming.animate().cancel()
        incoming.apply {
            alpha = 0f
            translationY = 18f
            visibility = View.VISIBLE
            animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(250L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        outgoing.animate()
            .alpha(0f)
            .translationY(-8f)
            .setDuration(160L)
            .withEndAction {
                if (activePage == target) {
                    outgoing.visibility = View.GONE
                    outgoing.alpha = 1f
                    outgoing.translationY = 0f
                }
            }
            .start()
        activePage = target
        updateNavigation(target.navIndex, true)
    }

    private fun pageFor(page: AppPage): View = when (page) {
        AppPage.PLAYER -> playerPage
        AppPage.PLAYLISTS -> playlistsPage
        AppPage.SETTINGS -> settingsPage
    }

    private fun updateNavigation(selectedIndex: Int, animate: Boolean) {
        val tabWidth = navTabStrip.width / 4
        if (tabWidth > 0) {
            val params = navIndicator.layoutParams as FrameLayout.LayoutParams
            params.width = tabWidth - dp(8)
            params.height = dp(60)
            params.gravity = Gravity.CENTER_VERTICAL
            params.leftMargin = dp(4)
            navIndicator.layoutParams = params
            val targetX = (tabWidth * selectedIndex).toFloat()
            navIndicator.animate().cancel()
            if (animate) {
                navIndicator.animate()
                    .translationX(targetX)
                    .setDuration(330L)
                    .setInterpolator(OvershootInterpolator(.65f))
                    .start()
            } else {
                navIndicator.translationX = targetX
            }
        }
        val activeColor = ContextCompat.getColor(this, R.color.accent)
        val inactiveColor = ContextCompat.getColor(this, R.color.muted)
        navIcons.forEachIndexed { itemIndex, icon ->
            val isActive = itemIndex == selectedIndex
            animateNavColor(
                from = icon.imageTintList?.defaultColor ?: inactiveColor,
                to = if (isActive) activeColor else inactiveColor,
                animate = animate,
                animators = navIconColorAnimators,
                index = itemIndex
            ) { color -> icon.imageTintList = ColorStateList.valueOf(color) }
            icon.animate().cancel()
            icon.animate()
                .translationY(if (isActive) -dp(2).toFloat() else 0f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        navLabels.forEachIndexed { itemIndex, label ->
            animateNavColor(
                from = label.currentTextColor,
                to = if (itemIndex == selectedIndex) activeColor else inactiveColor,
                animate = animate,
                animators = navLabelColorAnimators,
                index = itemIndex
            ) { color -> label.setTextColor(color) }
        }
    }

    private fun animateNavColor(
        from: Int,
        to: Int,
        animate: Boolean,
        animators: MutableList<ValueAnimator?>,
        index: Int,
        apply: (Int) -> Unit
    ) {
        animators[index]?.cancel()
        if (animate && from != to) {
            ValueAnimator.ofObject(ArgbEvaluator(), from, to).apply {
                duration = 220L
                addUpdateListener { apply(it.animatedValue as Int) }
                start()
            }.also { animators[index] = it }
        } else {
            apply(to)
        }
    }

    private fun togglePlayback() {
        if (tracks.isEmpty()) {
            Snackbar.make(findViewById(R.id.main), "Import music to start listening", Snackbar.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        MusicService.start(this)
        musicService?.togglePlayback()
    }

    private fun move(delta: Int) {
        if (tracks.isEmpty()) return
        musicService?.move(delta)
    }

    private fun selectTrack(trackIndex: Int) {
        if (trackIndex !in tracks.indices) return
        musicService?.selectTrack(trackIndex)
        showPage(AppPage.PLAYER)
    }

    private fun removeTrack(track: Track) {
        val removedIndex = tracks.indexOf(track)
        if (removedIndex < 0) return

        val currentBefore = index
        tracks.removeAt(removedIndex)
        saveUris()

        if (tracks.isEmpty()) {
            musicService?.stopPlayback()
            musicService?.setTracks(tracks)
            index = 0
            playing = false
            render()
            Snackbar.make(findViewById(R.id.main), "Removed ${track.title}", Snackbar.LENGTH_SHORT).show()
            return
        }

        val newIndex = when {
            removedIndex < currentBefore -> currentBefore - 1
            removedIndex == currentBefore -> Math.min(currentBefore, tracks.lastIndex)
            else -> currentBefore
        }.coerceIn(0, tracks.lastIndex)

        musicService?.setTracks(tracks)
        if (removedIndex <= currentBefore) musicService?.selectTrack(newIndex)
        index = newIndex
        render()
        Snackbar.make(findViewById(R.id.main), "Removed ${track.title}", Snackbar.LENGTH_SHORT).show()
    }

    private fun handleRowTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (dragView != null) return false
                dragView = view
                dragStartRawY = event.rawY
                dragActive = false
                handler.postDelayed(dragStartRunnable, 180L)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragView !== view) return false
                if (!dragActive) {
                    if (Math.abs(event.rawY - dragStartRawY) > dragTouchSlop) {
                        handler.removeCallbacks(dragStartRunnable)
                        dragView = null
                    }
                    return false
                }
                moveDraggedRow(view, event.rawY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragView !== view) return false
                handler.removeCallbacks(dragStartRunnable)
                view.parent?.requestDisallowInterceptTouchEvent(false)
                if (dragActive) {
                    finishDrag(view)
                    dragActive = false
                    dragView = null
                    return true
                }
                dragView = null
                return false
            }
        }
        return false
    }

    private fun moveDraggedRow(view: View, rawY: Float) {
        val offsetY = rawY - dragStartRawY
        view.translationY = offsetY

        val itemShift = (view.height + dp(10)).toFloat()
        val draggedVisualCenter = view.top + offsetY + view.height / 2f

        for (i in 0 until playlistSongs.childCount) {
            val child = playlistSongs.getChildAt(i)
            if (child === view) continue

            val otherCenter = child.top + child.height / 2f
            val targetShift = if (i > dragOriginalIndex) {
                if (draggedVisualCenter > otherCenter) -itemShift else 0f
            } else {
                if (draggedVisualCenter < otherCenter) itemShift else 0f
            }

            val currentShift = dragShiftMap[child] ?: 0f
            if (currentShift != targetShift) {
                dragShiftMap[child] = targetShift
                child.animate()
                    .translationY(targetShift)
                    .setDuration(150L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    private fun finishDrag(view: View) {
        val count = playlistSongs.childCount
        if (count <= 1 || dragOriginalIndex !in 0 until count) {
            resetDragState(view)
            return
        }

        val offsetY = view.translationY
        val draggedVisualCenter = view.top + offsetY + view.height / 2f

        var newIndex = 0
        for (i in 0 until count) {
            if (i == dragOriginalIndex) continue
            val child = playlistSongs.getChildAt(i)
            val otherCenter = child.top + child.height / 2f
            if (draggedVisualCenter > otherCenter) {
                newIndex++
            }
        }

        val slots = (0 until count).map { playlistSongs.getChildAt(it).top }.sorted()
        val targetTop = slots.getOrElse(newIndex) { view.top }
        val finalTranslationY = (targetTop - view.top).toFloat()

        view.animate()
            .translationY(finalTranslationY)
            .translationZ(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(150L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                applyNewTrackOrder(dragOriginalIndex, newIndex)
            }
            .start()
    }

    private fun applyNewTrackOrder(oldIndex: Int, newIndex: Int) {
        dragShiftMap.clear()

        if (oldIndex in 0 until tracks.size && newIndex in 0 until tracks.size && oldIndex != newIndex) {
            val activeTrack = tracks.getOrNull(index)
            val movedTrack = tracks.removeAt(oldIndex)
            tracks.add(newIndex, movedTrack)

            if (activeTrack != null) {
                index = tracks.indexOf(activeTrack).coerceAtLeast(0)
            }

            saveUris()
            musicService?.setTracks(tracks)
        }

        renderPlaylist()
    }

    private fun resetDragState(view: View) {
        view.animate()
            .translationY(0f)
            .translationZ(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(150L)
            .start()
        for (i in 0 until playlistSongs.childCount) {
            val child = playlistSongs.getChildAt(i)
            child.animate().cancel()
            child.translationY = 0f
            child.translationZ = 0f
        }
        dragShiftMap.clear()
    }

    /**
     * The side cover slides into the centre: the right cover on "next",
     * the left cover on "previous". The old centre moves out to the side.
     */
    private fun animateCarousel(direction: Int) {
        if (tracks.size < 2) {
            renderArtwork()
            applyCarouselPositions()
            return
        }
        val incoming = if (direction > 0) nextArt else previousArt
        val outgoing = artwork
        val farSide = if (direction > 0) previousArt else nextArt
        val fromX = if (direction > 0) cardSpacing else -cardSpacing
        val toX = if (direction > 0) -cardSpacing else cardSpacing
        val farToX = if (direction > 0) -cardSpacing * 1.5f else cardSpacing * 1.5f
        val inRotation = if (direction > 0) -10f else 10f

        listOf(artwork, previousArt, nextArt).forEach { it.animate().cancel() }

        incoming.apply {
            translationX = fromX
            scaleX = sideScaleX
            scaleY = sideScaleY
            alpha = sideAlpha
            rotationY = inRotation
            translationZ = dp(2).toFloat()
        }
        incoming.animate()
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .rotationY(0f)
            .translationZ(dp(10).toFloat())
            .setDuration(460L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        outgoing.apply {
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            rotationY = 0f
            translationZ = dp(10).toFloat()
        }
        outgoing.animate()
            .translationX(toX)
            .scaleX(sideScaleX)
            .scaleY(sideScaleY)
            .alpha(sideAlpha)
            .rotationY(-inRotation)
            .translationZ(dp(2).toFloat())
            .setDuration(460L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        farSide.animate()
            .translationX(farToX)
            .alpha(0f)
            .setDuration(200L)
            .start()

        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            renderArtwork()
            applyCarouselPositions()
        }, 470L)
    }

    private fun applyCarouselPositions() {
        val density = resources.displayMetrics.density
        listOf(artwork, previousArt, nextArt).forEach { it.cameraDistance = 1200f * density }
        artwork.apply {
            animate().cancel()
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            rotationY = 0f
            translationZ = dp(10).toFloat()
        }
        previousArt.apply {
            animate().cancel()
            translationX = -cardSpacing
            scaleX = sideScaleX
            scaleY = sideScaleY
            alpha = sideAlpha
            rotationY = 0f
            translationZ = dp(2).toFloat()
        }
        nextArt.apply {
            animate().cancel()
            translationX = cardSpacing
            scaleX = sideScaleX
            scaleY = sideScaleY
            alpha = sideAlpha
            rotationY = 0f
            translationZ = dp(2).toFloat()
        }
    }

    private fun render() {
        renderText()
        renderArtwork()
        applyCarouselPositions()
    }

    private fun renderText() {
        val empty = tracks.isEmpty()
        val current = tracks.getOrNull(index)
        title.text = if (empty) getString(R.string.app_name) else current?.title
        artist.text = if (empty) "Your music, your way" else current?.artist
        total.text = if (empty) "" else formatTime(current?.durationSeconds ?: 0)
        progress.visibility = if (empty) View.GONE else View.VISIBLE
        progress.isEnabled = !empty
        updateProgress()
        updatePlay()
        renderPlaylist()
    }

    private fun renderArtwork() {
        val empty = tracks.isEmpty()
        val current = tracks.getOrNull(index)
        setArtwork(artwork, current, empty)
        val showSides = !empty && tracks.size > 1
        previousArt.visibility = if (showSides) View.VISIBLE else View.GONE
        nextArt.visibility = previousArt.visibility
        if (showSides) {
            setArtwork(previousArt, tracks[(index - 1 + tracks.size) % tracks.size], false)
            setArtwork(nextArt, tracks[(index + 1) % tracks.size], false)
        }
    }

    private fun renderPlaylist() {
        val songCount = tracks.size
        playlistCount.text = if (songCount == 1) "1 song" else "$songCount songs"
        playlistEmptyState.visibility = if (songCount == 0) View.VISIBLE else View.GONE

        // Optimize: If child count matches tracks count, rebind in-place to avoid View allocations
        if (playlistSongs.childCount == songCount && songCount > 0) {
            tracks.forEachIndexed { trackIndex, track ->
                val row = playlistSongs.getChildAt(trackIndex) as? LinearLayout ?: return@forEachIndexed
                row.tag = track
                row.setOnClickListener { selectTrack(trackIndex) }

                val cover = row.getChildAt(0) as? ImageView
                val metadata = row.getChildAt(1) as? LinearLayout
                val duration = row.getChildAt(2) as? TextView
                val remove = row.getChildAt(3) as? ImageView

                cover?.let { setArtwork(it, track, false) }
                metadata?.let {
                    (it.getChildAt(0) as? TextView)?.text = track.title
                    (it.getChildAt(1) as? TextView)?.text = track.artist
                }
                duration?.text = formatTime(track.durationSeconds)
                remove?.setOnClickListener { removeTrack(track) }
            }
            return
        }

        playlistSongs.removeAllViews()
        tracks.forEachIndexed { trackIndex, track ->
            val row = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(76)
                ).apply { bottomMargin = dp(10) }
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.queue_item_background)
                setPadding(dp(12), dp(10), dp(14), dp(10))
                contentDescription = "Play ${track.title}"
                tag = track
                setOnTouchListener { view, event -> handleRowTouch(view, event) }
                setOnClickListener { selectTrack(trackIndex) }
            }
            val cover = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.artwork_background)
                clipToOutline = true
                scaleType = ImageView.ScaleType.CENTER_CROP
                setArtwork(this, track, false)
            }
            val metadata = LinearLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(14)
                }
                orientation = LinearLayout.VERTICAL
            }
            val name = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                text = track.title
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 16f
                typeface = sansSerifMedium
            }
            val byline = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(2)
                }
                text = track.artist
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
                textSize = 13f
            }
            val duration = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                text = formatTime(track.durationSeconds)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.muted))
                textSize = 13f
            }
            metadata.addView(name)
            metadata.addView(byline)
            row.addView(cover)
            row.addView(metadata)
            row.addView(duration)
            val remove = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) }
                setImageResource(R.drawable.ic_delete)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = "Remove ${track.title}"
                isClickable = true
                setOnClickListener { removeTrack(track) }
            }
            row.addView(remove)
            playlistSongs.addView(row)
        }
    }

    private fun setArtwork(view: ImageView, track: Track?, emptyState: Boolean) {
        if (track?.cachedBitmap != null) {
            view.setImageBitmap(track.cachedBitmap)
        } else if (track?.artwork != null) {
            val bitmap = BitmapFactory.decodeByteArray(track.artwork, 0, track.artwork.size)
            track.cachedBitmap = bitmap
            view.setImageBitmap(bitmap)
        } else {
            view.setImageResource(if (emptyState) R.drawable.app_icon else R.drawable.fallback_artwork)
        }
    }

    private fun updatePlay() {
        play.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        play.contentDescription = if (playing) "Pause" else "Play"
    }

    private fun updateProgress() {
        val duration = tracks.getOrNull(index)?.durationSeconds ?: 0
        progress.progress = if (duration == 0) 0 else (seconds * 100 / duration).coerceIn(0, 100)
        if (tracks.isNotEmpty()) elapsed.text = formatTime(seconds)
    }

    private fun readTrack(uri: Uri): Track? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val name = queryFileName(uri) ?: "Imported song"
            val trackTitle = cleanTitle(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name)
            val trackArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()
                .orEmpty()
                .ifBlank { "Unknown artist" }
            val duration = ((retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000)
                .toInt()
                .coerceAtLeast(1)

            val artworkBytes = retriever.embeddedPicture
            val cachedBitmap = artworkBytes?.let { bytes ->
                try {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    options.inSampleSize = calculateInSampleSize(options, 512, 512)
                    options.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                } catch (_: Exception) {
                    null
                }
            }

            Track(trackTitle, trackArtist, duration, uri, artworkBytes, cachedBitmap)
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun cleanTitle(value: String): String = value
        .substringBeforeLast('.', value)
        .replace('_', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { "Untitled" }

    private fun queryFileName(uri: Uri): String? = contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

    private fun saveUris() {
        prefs.edit().putStringSet("uris", tracks.mapNotNull { it.uri?.toString() }.toSet()).apply()
    }

    private fun formatTime(value: Int): String = "%d:%02d".format(value / 60, value % 60)

    @Suppress("DEPRECATION")
    private fun appVersionName(): String = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Adaptively sizes carousel and click wheel based on available screen space. */
    private fun applyResponsivePlayerUi() {
        val dm = resources.displayMetrics
        val density = dm.density
        val screenWidthDp = dm.widthPixels / density
        val screenHeightDp = dm.heightPixels / density

        val availablePlayerHeightDp = (screenHeightDp - 150f).coerceAtLeast(400f)

        // Increase current playing song artwork size by 10% (max 308dp)
        val maxCardFromWidth = screenWidthDp * 0.84f
        val maxCardFromHeight = availablePlayerHeightDp * 0.44f
        val cardSizeDp = maxCardFromWidth.coerceAtMost(maxCardFromHeight).coerceIn(230f, 308f)

        val maxWheelFromWidth = screenWidthDp * 0.64f
        val maxWheelFromHeight = availablePlayerHeightDp * 0.35f
        val wheelSizeDp = maxWheelFromWidth.coerceAtMost(maxWheelFromHeight).coerceIn(180f, 236f)

        val carouselHeightDp = cardSizeDp + 10f
        val topMarginDp = if (screenHeightDp >= 800) 14f else if (screenHeightDp >= 700) 10f else 4f

        fun px(dpVal: Float): Int = (dpVal * density).toInt()

        val carousel = findViewById<View>(R.id.artworkCarousel)
        carousel.layoutParams.height = px(carouselHeightDp)
        (carousel.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            it.topMargin = px(topMarginDp)
            carousel.layoutParams = it
        }

        val cardPx = px(cardSizeDp)
        listOf(artwork, previousArt, nextArt).forEach { view ->
            val lp = view.layoutParams
            lp.width = cardPx
            lp.height = cardPx
            view.layoutParams = lp
        }

        val wheel = findViewById<View>(R.id.clickWheel)
        val wheelPx = px(wheelSizeDp)
        wheel.layoutParams.apply {
            width = wheelPx
            height = wheelPx
        }
        wheel.layoutParams = wheel.layoutParams

        val wheelScale = wheelSizeDp / 236f

        val volWidth = px(68f * wheelScale)
        val volHeight = px(58f * wheelScale)
        val volPadding = px(16f * wheelScale)
        listOf(R.id.volumeUpButton, R.id.volumeDownButton).forEach { id ->
            val view = findViewById<View>(id)
            view.layoutParams.width = volWidth
            view.layoutParams.height = volHeight
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.topMargin = px(6f * wheelScale)
                lp.bottomMargin = px(6f * wheelScale)
                view.layoutParams = lp
            }
            view.setPadding(volPadding, volPadding, volPadding, volPadding)
        }
        findViewById<View>(R.id.volumeDownButton).translationX = px(2f * wheelScale).toFloat()

        val btnSize = px(68f * wheelScale)
        val btnPadding = px(18f * wheelScale)
        listOf(R.id.previousButton, R.id.nextButton).forEach { id ->
            val view = findViewById<View>(id)
            view.layoutParams.width = btnSize
            view.layoutParams.height = btnSize
            view.setPadding(btnPadding, btnPadding, btnPadding, btnPadding)
        }

        val centerSize = px(88f * wheelScale)
        findViewById<View>(R.id.playPauseButton).apply {
            layoutParams.width = centerSize
            layoutParams.height = centerSize
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(hideNavRunnable)
        navIconColorAnimators.forEach { it?.cancel() }
        navLabelColorAnimators.forEach { it?.cancel() }
        musicService?.setListener(null)
        if (bound) unbindService(connection)
        metadataExecutor.shutdownNow()
        super.onDestroy()
    }
}
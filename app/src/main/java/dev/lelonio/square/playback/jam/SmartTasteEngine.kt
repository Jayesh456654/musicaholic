package dev.lelonio.square.playback.jam

import android.content.Context
import android.content.SharedPreferences
import dev.lelonio.square.data.CatalogTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * On-device contextual taste, language-region filter, and vibe ranker for **musicaholic**.
 *
 * - Stores the user's first-launch music language choices (e.g. Hindi, English,
 *   Punjabi, Tamil, Telugu, Marathi...) and their 5+ picked artists.
 * - Filters out unselected regional noise (such as Bhojpuri tracks when Bhojpuri
 *   is not chosen).
 * - Learns from real plays, queue adds, and quick skips (< 20s) to rank both
 *   Home dashboard Smart Mix and Group Jam suggestions.
 */
object SmartTasteEngine {
    private const val PREFS_NAME = "musicaholic_taste"
    private const val KEY_ARTISTS = "artist_weights_json"
    private const val KEY_TIME_ARTISTS = "time_artist_weights_json"
    private const val KEY_TASTE_DONE = "taste_onboarding_done"
    private const val KEY_LANGUAGES = "selected_languages_json"
    private const val KEY_PICKED_ARTISTS = "picked_artists_json"
    private const val QUICK_SKIP_MS = 20_000L
    private const val MAX_STORED_ARTISTS = 140

    private val BHOJPURI_KEYWORDS = listOf(
        "bhojpuri", "pawan singh", "khesari", "nirahua", "shilpi raj",
        "neelkamal singh", "ankush raja", "ritesh pandey", "arvind akela",
        "pramod premi", "amrapali", "akanksha dubey", "gunjan singh",
        "samar singh", "dinesh lal", "kallu", "antima singh", "tuntun yadav",
        "golu gold", "chandan chanchal", "khesari lal",
    )

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _tasteCompleted = MutableStateFlow(false)
    val tasteCompleted: StateFlow<Boolean> = _tasteCompleted.asStateFlow()

    private val _selectedLanguages = MutableStateFlow<List<String>>(emptyList())
    val selectedLanguages: StateFlow<List<String>> = _selectedLanguages.asStateFlow()

    private val _pickedArtists = MutableStateFlow<List<String>>(emptyList())
    val pickedArtists: StateFlow<List<String>> = _pickedArtists.asStateFlow()

    private val artistWeights = ConcurrentHashMap<String, Double>()
    private val timeArtistWeights = ConcurrentHashMap<String, Double>()
    private val sessionSkips = ConcurrentHashMap<String, Int>()
    private val recentPlayedUris = LinkedHashSet<String>()
    private val lock = Any()

    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        loadFromPrefs(store)
    }

    fun saveOnboardingTaste(languages: List<String>, artists: List<String>) {
        val cleanLangs = languages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanArtists = artists.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        _selectedLanguages.value = cleanLangs
        _pickedArtists.value = cleanArtists
        _tasteCompleted.value = true

        cleanArtists.forEach { artist ->
            normalizeArtists(artist).forEach { norm ->
                artistWeights[norm] = maxOf(artistWeights[norm] ?: 0.0, 6.0)
            }
        }

        prefs?.edit()
            ?.putBoolean(KEY_TASTE_DONE, true)
            ?.putString(KEY_LANGUAGES, JSONArray(cleanLangs).toString())
            ?.putString(KEY_PICKED_ARTISTS, JSONArray(cleanArtists).toString())
            ?.apply()
        persistToPrefs()
    }

    fun resetOnboardingTaste() {
        _tasteCompleted.value = false
        prefs?.edit()?.putBoolean(KEY_TASTE_DONE, false)?.apply()
    }

    /**
     * Returns false for tracks belonging to unselected regional categories
     * (e.g. Bhojpuri tracks when the user did not select Bhojpuri).
     */
    fun isTrackAllowed(title: String, artist: String, album: String = ""): Boolean {
        val langs = _selectedLanguages.value
        if (langs.isEmpty()) return true
        val wantsBhojpuri = langs.any { it.equals("Bhojpuri", ignoreCase = true) }
        if (!wantsBhojpuri) {
            val haystack = "$title $artist $album".lowercase()
            if (BHOJPURI_KEYWORDS.any { haystack.contains(it) }) {
                return false
            }
        }
        return true
    }

    fun currentTimeBucket(hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String =
        when (hourOfDay) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..21 -> "evening"
            else -> "night"
        }

    fun timeBucketGreeting(hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String =
        when (currentTimeBucket(hourOfDay)) {
            "morning" -> "Morning Mix"
            "afternoon" -> "Afternoon Flow"
            "evening" -> "Evening Mix"
            else -> "Late Night Vibe"
        }

    fun recordPlay(title: String, artist: String, uri: String, hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        if (uri.isBlank()) return
        synchronized(lock) {
            recentPlayedUris.remove(uri)
            recentPlayedUris.add(uri)
            while (recentPlayedUris.size > 30) {
                val oldest = recentPlayedUris.firstOrNull() ?: break
                recentPlayedUris.remove(oldest)
            }
        }
        adjustArtistWeight(artist, delta = 1.0, hourOfDay = hourOfDay)
    }

    fun recordQueue(artist: String, hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        adjustArtistWeight(artist, delta = 1.5, hourOfDay = hourOfDay)
    }

    fun recordSkip(
        artist: String,
        uri: String,
        elapsedMs: Long,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ) {
        if (elapsedMs in 1 until QUICK_SKIP_MS) {
            if (uri.isNotBlank()) {
                sessionSkips[uri] = (sessionSkips[uri] ?: 0) + 1
            }
            adjustArtistWeight(artist, delta = -0.8, hourOfDay = hourOfDay)
        }
    }

    fun rankCatalogTracks(
        candidates: List<CatalogTrack>,
        seedTrack: CatalogTrack? = null,
        limit: Int = 16,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): List<CatalogTrack> {
        if (candidates.isEmpty()) return emptyList()
        val bucket = currentTimeBucket(hourOfDay)
        val seedUri = seedTrack?.uri
        val seedArtists = normalizeArtists(seedTrack?.artist.orEmpty())
        val seenKeys = HashSet<String>()

        return candidates
            .asSequence()
            .filter {
                it.uri.isNotBlank() &&
                    it.name.isNotBlank() &&
                    it.uri != seedUri &&
                    isTrackAllowed(it.name, it.artist, it.album)
            }
            .filter { seenKeys.add(dedupeKey(it.name, it.artist)) }
            .sortedByDescending { track ->
                scoreTrack(
                    uri = track.uri,
                    title = track.name,
                    artist = track.artist,
                    bucket = bucket,
                    seedArtists = seedArtists,
                )
            }
            .take(limit)
            .toList()
    }

    fun rankJamTracks(
        candidates: List<JamTrack>,
        seedTrack: JamTrack? = null,
        excludedUris: Set<String> = emptySet(),
        limit: Int = 12,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    ): List<JamTrack> {
        if (candidates.isEmpty()) return emptyList()
        val bucket = currentTimeBucket(hourOfDay)
        val seedUri = seedTrack?.uri
        val seedArtists = normalizeArtists(seedTrack?.artist.orEmpty())
        val seenKeys = HashSet<String>()

        return candidates
            .asSequence()
            .filter {
                it.uri.isNotBlank() &&
                    it.title.isNotBlank() &&
                    it.uri != seedUri &&
                    it.uri !in excludedUris &&
                    isTrackAllowed(it.title, it.artist, it.album)
            }
            .filter { seenKeys.add(dedupeKey(it.title, it.artist)) }
            .sortedByDescending { track ->
                scoreTrack(
                    uri = track.uri,
                    title = track.title,
                    artist = track.artist,
                    bucket = bucket,
                    seedArtists = seedArtists,
                )
            }
            .take(limit)
            .toList()
    }

    internal fun resetForTest() {
        artistWeights.clear()
        timeArtistWeights.clear()
        sessionSkips.clear()
        _selectedLanguages.value = emptyList()
        _pickedArtists.value = emptyList()
        _tasteCompleted.value = false
        synchronized(lock) { recentPlayedUris.clear() }
    }

    private fun scoreTrack(
        uri: String,
        title: String,
        artist: String,
        bucket: String,
        seedArtists: Set<String>,
    ): Double {
        val artists = normalizeArtists(artist)
        var score = 0.0

        artists.forEach { a ->
            score += (artistWeights[a] ?: 0.0) * 1.2
            score += (timeArtistWeights["$bucket|$a"] ?: 0.0) * 1.6
            if (a in seedArtists) score += 3.5
        }

        // Boost songs matching picked languages mentioned in title/artist
        val lowerMeta = "$title $artist".lowercase()
        _selectedLanguages.value.forEach { lang ->
            if (lowerMeta.contains(lang.lowercase())) score += 1.5
        }

        val skipCount = sessionSkips[uri] ?: 0
        if (skipCount > 0) score -= skipCount * 4.0

        val recentlyPlayed = synchronized(lock) { uri in recentPlayedUris }
        if (recentlyPlayed) score -= 2.5

        return score
    }

    private fun adjustArtistWeight(artist: String, delta: Double, hourOfDay: Int) {
        val normalized = normalizeArtists(artist)
        if (normalized.isEmpty()) return
        val bucket = currentTimeBucket(hourOfDay)
        normalized.forEach { a ->
            val next = ((artistWeights[a] ?: 0.0) + delta).coerceIn(-5.0, 25.0)
            artistWeights[a] = next
            val tKey = "$bucket|$a"
            val tNext = ((timeArtistWeights[tKey] ?: 0.0) + delta).coerceIn(-5.0, 25.0)
            timeArtistWeights[tKey] = tNext
        }
        persistToPrefs()
    }

    private fun normalizeArtists(raw: String): Set<String> =
        raw.split(',', '&', '•', '/')
            .map { it.trim().lowercase() }
            .filter { it.length >= 2 }
            .toSet()

    private fun dedupeKey(title: String, artist: String): String =
        "${title.trim().lowercase()}::${artist.trim().lowercase()}"

    private fun loadFromPrefs(store: SharedPreferences) {
        runCatching {
            _tasteCompleted.value = store.getBoolean(KEY_TASTE_DONE, false)
            store.getString(KEY_LANGUAGES, null)?.let { raw ->
                val arr = JSONArray(raw)
                _selectedLanguages.value = (0 until arr.length()).map { arr.getString(it) }
            }
            store.getString(KEY_PICKED_ARTISTS, null)?.let { raw ->
                val arr = JSONArray(raw)
                _pickedArtists.value = (0 until arr.length()).map { arr.getString(it) }
            }
            store.getString(KEY_ARTISTS, null)?.let { raw ->
                val obj = JSONObject(raw)
                obj.keys().forEach { k -> artistWeights[k] = obj.optDouble(k, 0.0) }
            }
            store.getString(KEY_TIME_ARTISTS, null)?.let { raw ->
                val obj = JSONObject(raw)
                obj.keys().forEach { k -> timeArtistWeights[k] = obj.optDouble(k, 0.0) }
            }
        }
    }

    private fun persistToPrefs() {
        val store = prefs ?: return
        val topArtists = artistWeights.entries
            .sortedByDescending { kotlin.math.abs(it.value) }
            .take(MAX_STORED_ARTISTS)
        val topTime = timeArtistWeights.entries
            .sortedByDescending { kotlin.math.abs(it.value) }
            .take(MAX_STORED_ARTISTS * 2)

        val aJson = JSONObject().apply { topArtists.forEach { put(it.key, it.value) } }
        val tJson = JSONObject().apply { topTime.forEach { put(it.key, it.value) } }
        store.edit()
            .putString(KEY_ARTISTS, aJson.toString())
            .putString(KEY_TIME_ARTISTS, tJson.toString())
            .apply()
    }
}

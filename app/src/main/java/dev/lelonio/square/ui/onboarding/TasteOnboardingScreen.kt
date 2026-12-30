package dev.lelonio.square.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.Check
import com.adamglin.phosphoricons.regular.MagnifyingGlass
import com.adamglin.phosphoricons.regular.Plus
import dev.lelonio.square.playback.jam.SmartTasteEngine
import dev.lelonio.square.ui.components.AppGlyph
import dev.lelonio.square.ui.glass.LiquidButton
import dev.lelonio.square.ui.glass.backdrop.backdrops.rememberLayerBackdrop
import dev.lelonio.square.ui.theme.Accent
import dev.lelonio.square.ui.theme.Ink
import dev.lelonio.square.ui.theme.InkDim
import dev.lelonio.square.ui.theme.pageGround

private val INDIA_LANGUAGES = listOf(
    "Hindi", "English", "Punjabi", "Tamil", "Telugu",
    "Marathi", "Kannada", "Malayalam", "Bengali", "Gujarati",
    "Haryanvi", "Rajasthani", "Bhojpuri", "K-Pop", "Spanish",
)

private val ARTISTS_BY_LANGUAGE = mapOf(
    "Hindi" to listOf(
        "Arijit Singh", "Pritam", "Shreya Ghoshal", "A.R. Rahman", "Atif Aslam",
        "Jubin Nautiyal", "Vishal-Shekhar", "Badshah", "Armaan Malik", "Darshan Raval",
        "Sonu Nigam", "Sunidhi Chauhan", "KK", "Neha Kakkar", "Anuv Jain",
    ),
    "English" to listOf(
        "The Weeknd", "Taylor Swift", "Drake", "Billie Eilish", "Coldplay",
        "Dua Lipa", "Ed Sheeran", "Justin Bieber", "Bruno Mars", "Ariana Grande",
        "Post Malone", "Imagine Dragons", "Lana Del Rey", "Travis Scott",
    ),
    "Punjabi" to listOf(
        "Diljit Dosanjh", "AP Dhillon", "Karan Aujla", "Sidhu Moose Wala",
        "Shubh", "Guru Randhawa", "Harrdy Sandhu", "B Praak", "Talwiinder",
    ),
    "Tamil" to listOf(
        "Anirudh Ravichander", "A.R. Rahman", "Sid Sriram", "Yuvan Shankar Raja",
        "G.V. Prakash Kumar", "Dhanush", "Ilaiyaraaja",
    ),
    "Telugu" to listOf(
        "Devi Sri Prasad", "Thaman S", "Sid Sriram", "Anirudh Ravichander",
        "M.M. Keeravani", "Armaan Malik",
    ),
    "Marathi" to listOf(
        "Ajay-Atul", "Avadhoot Gupte", "Bela Shende", "Shreya Ghoshal", "Swapnil Bandodkar",
    ),
    "Kannada" to listOf("Sanjith Hegde", "Vijay Prakash", "Raghu Dixit", "Arjun Janya"),
    "Malayalam" to listOf("Sushin Shyam", "K.S. Chithra", "Vineeth Sreenivasan", "Gopi Sundar"),
    "Bengali" to listOf("Arijit Singh", "Anupam Roy", "Shreya Ghoshal", "Nachiketa"),
    "Gujarati" to listOf("Jigardan Gadhavi", "Aditya Gadhvi", "Kinjal Dave", "Sachin-Jigar"),
    "Haryanvi" to listOf("Masoom Sharma", "Dhanda Nyoliwala", "Sapna Choudhary", "Renuka Panwar"),
    "Rajasthani" to listOf("Mame Khan", "Swaroop Khan", "Ila Arun"),
    "Bhojpuri" to listOf("Pawan Singh", "Khesari Lal Yadav", "Shilpi Raj", "Neelkamal Singh"),
    "K-Pop" to listOf("BTS", "BLACKPINK", "NewJeans", "Stray Kids", "Jungkook"),
    "Spanish" to listOf("Bad Bunny", "Shakira", "Karol G", "Rosalia"),
)

/**
 * First-launch Spotify-style taste picker:
 * Step 1: Select music languages (India region + global).
 * Step 2: Pick 5 or more favorite artists so Home & Jam filter out irrelevant songs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasteOnboardingScreen(onDone: () -> Unit) {
    val backdrop = rememberLayerBackdrop()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var chosenLanguages by rememberSaveable { mutableStateOf(listOf("Hindi", "English")) }
    var chosenArtists by rememberSaveable { mutableStateOf(listOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }

    val availableArtists = remember(chosenLanguages, query) {
        val pool = chosenLanguages
            .flatMap { ARTISTS_BY_LANGUAGE[it].orEmpty() }
            .ifEmpty { ARTISTS_BY_LANGUAGE["Hindi"].orEmpty() + ARTISTS_BY_LANGUAGE["English"].orEmpty() }
            .distinct()
        val q = query.trim()
        if (q.isEmpty()) pool else pool.filter { it.contains(q, ignoreCase = true) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(pageGround())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppGlyph(32.dp)
                Text(
                    if (step == 0) "What music do you listen to?" else "Choose 5 or more artists",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (step == 0) {
                    "Pick your preferred music languages in India & globally. Other regional songs stay out of your feed."
                } else {
                    "Picked ${chosenArtists.size} / 5 artists — your Home & Jam suggestions will match your taste."
                },
                style = MaterialTheme.typography.bodySmall,
                color = InkDim,
            )
            Spacer(Modifier.height(16.dp))

            if (step == 1) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Ink.copy(alpha = 0.08f))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(PhosphorIcons.Regular.MagnifyingGlass, null, tint = InkDim, modifier = Modifier.size(18.dp))
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Ink, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                        cursorBrush = SolidColor(Accent),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) Text("Search or add any artist…", color = InkDim, style = MaterialTheme.typography.bodyMedium)
                            inner()
                        },
                    )
                    if (query.trim().length >= 2 && chosenArtists.none { it.equals(query.trim(), ignoreCase = true) }) {
                        Icon(
                            PhosphorIcons.Regular.Plus,
                            contentDescription = "Add artist",
                            tint = Accent,
                            modifier = Modifier
                                .size(22.dp)
                                .clickable {
                                    val custom = query.trim()
                                    chosenArtists = chosenArtists + custom
                                    query = ""
                                },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (step == 0) {
                        INDIA_LANGUAGES.forEach { lang ->
                            val selected = lang in chosenLanguages
                            TasteChip(
                                label = lang,
                                selected = selected,
                                onClick = {
                                    chosenLanguages = if (selected && chosenLanguages.size > 1) {
                                        chosenLanguages - lang
                                    } else if (!selected) {
                                        chosenLanguages + lang
                                    } else {
                                        chosenLanguages
                                    }
                                },
                            )
                        }
                    } else {
                        (chosenArtists + availableArtists).distinct().forEach { artist ->
                            val selected = artist in chosenArtists
                            TasteChip(
                                label = artist,
                                selected = selected,
                                onClick = {
                                    chosenArtists = if (selected) chosenArtists - artist else chosenArtists + artist
                                },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (step == 1) {
                    LiquidButton(
                        onClick = { step = 0 },
                        backdrop = backdrop,
                        surfaceColor = Ink.copy(alpha = 0.10f),
                        contentHeight = 48.dp,
                        modifier = Modifier.weight(0.35f),
                    ) {
                        Text("Back", color = Ink, fontWeight = FontWeight.SemiBold)
                    }
                }
                LiquidButton(
                    onClick = {
                        if (step == 0) {
                            step = 1
                        } else {
                            SmartTasteEngine.saveOnboardingTaste(chosenLanguages, chosenArtists)
                            onDone()
                        }
                    },
                    backdrop = backdrop,
                    enabled = if (step == 0) chosenLanguages.isNotEmpty() else chosenArtists.size >= 5,
                    tint = Accent,
                    contentHeight = 48.dp,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (step == 0) "Next · Pick 5 Artists"
                        else if (chosenArtists.size < 5) "Pick ${5 - chosenArtists.size} more"
                        else "Done · Start Listening",
                        color = Ink,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun TasteChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) Accent.copy(alpha = 0.28f) else Ink.copy(alpha = 0.08f)
    val borderColor = if (selected) Accent else Ink.copy(alpha = 0.16f)
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (selected) {
            Icon(PhosphorIcons.Regular.Check, null, tint = Ink, modifier = Modifier.size(15.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = Ink,
        )
    }
}

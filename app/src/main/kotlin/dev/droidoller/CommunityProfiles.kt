package dev.droidoller

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.droidoller.core.Configuration
import dev.droidoller.core.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

private const val PROJECT_NAME = "Droidoller"
private const val REPOSITORY = "github-activity/$PROJECT_NAME"
internal const val PROJECT_GITHUB = "https://github.com/$REPOSITORY"
private const val FOLDER = "community-profiles"
internal const val COMMUNITY_BROWSE = "$PROJECT_GITHUB/tree/main/$FOLDER"
private const val COMMUNITY_FORK = "$PROJECT_GITHUB/fork"

internal fun communityEditorUrl(profileName: String, existing: Boolean): String {
    val filename = profileFilename(profileName)
    return if (existing) "$PROJECT_GITHUB/edit/main/$FOLDER/$filename"
    else "$PROJECT_GITHUB/new/main/$FOLDER?filename=$filename"
}

private suspend fun communityFileExists(filename: String): Result<Boolean> = withContext(Dispatchers.IO) {
    runCatching {
        val url = URL("https://raw.githubusercontent.com/$REPOSITORY/main/$FOLDER/$filename")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "HEAD"
            connection.useCaches = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> true
                HttpURLConnection.HTTP_NOT_FOUND -> false
                else -> error("GitHub returned HTTP $status")
            }
        } finally {
            connection.disconnect()
        }
    }
}

internal fun openGitHubPage(activity: MainActivity, page: String, toast: String? = null): Boolean =
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
        if (toast != null) Toast.makeText(activity, toast, Toast.LENGTH_LONG).show()
        true
    } catch (_: ActivityNotFoundException) {
        activity.inform("A browser is needed to open GitHub.")
        false
    }

@Composable
internal fun NewProfileDialog(activity: MainActivity, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var base by remember { mutableStateOf<Profile?>(null) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New profile") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("Profile name") })
                Choice("Start from", base, listOf(null) + activity.profiles, { it?.name ?: "Scratch" }) { base = it }
            }
        },
        confirmButton = {
            Button(onClick = {
                activity.addProfile(Configuration.createProfile(name.trim(), base))
                onDismiss()
                activity.show(Screen.EDITOR)
            }, enabled = name.isNotBlank() && name.none { it.isISOControl() }, shape = ActionCorner) {
                Text("Create and edit")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun SubmitProfileDialog(activity: MainActivity, profile: Profile, onDismiss: () -> Unit) {
    var author by rememberSaveable(profile.id) { mutableStateOf(profile.author) }
    var forkOpened by rememberSaveable { mutableStateOf(false) }
    var forkConfirmed by remember { mutableStateOf(activity.storage.communityForkConfirmed) }
    val filename = profileFilename(profile.name)
    var lookup by remember(filename) { mutableStateOf<Result<Boolean>?>(null) }
    var attempt by remember(filename) { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME, lifecycleOwner = activity) {
        if (lookup != null) attempt++
    }
    LaunchedEffect(forkConfirmed, filename, attempt) {
        if (forkConfirmed) {
            lookup = null
            lookup = communityFileExists(filename)
        }
    }
    val existing = lookup?.getOrNull()
    fun openFork() {
        if (openGitHubPage(activity, COMMUNITY_FORK, "Create your fork, then return to Droidoller.")) {
            forkOpened = true
        }
    }
    fun confirmFork() {
        activity.storage.communityForkConfirmed = true
        forkConfirmed = true
    }
    AppDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val wide = maxWidth.coerceAtMost(680.dp) >= 550.dp * LocalDensity.current.fontScale
            Surface(
                Modifier.widthIn(max = if (forkConfirmed) 680.dp else 480.dp).fillMaxWidth(),
                shape = RoundedCornerShape(20.dp), color = Panel, border = BorderStroke(1.dp, Line),
            ) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Submit to community", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = onDismiss) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "Close")
                        }
                    }
                    HorizontalDivider(color = Line)
                    key(forkConfirmed) {
                        val scroll = rememberScrollState()
                        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                    .verticalScroll(scroll).padding(vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (forkConfirmed) {
                                    SubmissionSteps(wide, existing == true)
                                    OutlinedTextField(
                                        author, { author = it.take(Configuration.MAX_AUTHOR) },
                                        Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                                        singleLine = true, label = { Text("Author name (optional)") },
                                    )
                                    when {
                                        lookup == null -> Hint("Checking GitHub for $filename…")
                                        lookup?.isFailure == true ->
                                            Hint("Couldn’t check the filename on GitHub. Tap Retry check.")
                                        existing == true -> Hint("Updating $filename after the pull request is merged.")
                                        else -> Hint("Your profile appears in Community after the pull request is merged.")
                                    }
                                } else {
                                    SectionTitle("Set up your GitHub fork")
                                    Text(
                                        if (forkOpened) "Once GitHub creates your fork, return here and tap My fork is ready."
                                        else "Open GitHub, sign in, and select Create fork. Then come back to Droidoller to share your layout.",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                            ScrollIndicator(scroll, 16.dp)
                        }
                    }
                    HorizontalDivider(color = Line)
                    FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        if (forkConfirmed) {
                            TextButton(onClick = ::openFork) { Text("Open fork setup") }
                            if (lookup?.isFailure == true) {
                                Button(onClick = { attempt++ }, shape = ActionCorner) { Text("Retry check") }
                            } else {
                                Button(onClick = {
                                    val edit = existing ?: return@Button
                                    val submission = profile.copy(author = author.trim())
                                    activity.copy(Configuration.export(submission), "Profile JSON")
                                    if (submission.author != profile.author) activity.updateProfile(submission)
                                    openGitHubPage(
                                        activity, communityEditorUrl(submission.name, edit),
                                        if (edit) "JSON copied. Replace the existing file contents on GitHub."
                                        else "JSON copied. Paste into the new file, then propose changes.",
                                    )
                                }, enabled = existing != null && author.none { it.isISOControl() }, shape = ActionCorner) {
                                    Text(if (existing == true) "Copy JSON & edit on GitHub" else "Copy JSON & open GitHub")
                                }
                            }
                        } else if (forkOpened) {
                            TextButton(onClick = ::openFork) { Text("Reopen GitHub fork page") }
                            Button(onClick = ::confirmFork, shape = ActionCorner) { Text("My fork is ready") }
                        } else {
                            TextButton(onClick = ::confirmFork) { Text("I already have a fork") }
                            Button(onClick = ::openFork, shape = ActionCorner) { Text("Fork Droidoller") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmissionSteps(wide: Boolean, existing: Boolean) {
    val pasteStep = if (existing)
        "Replace your profile" to "Replace the existing JSON in GitHub’s editor with the copied profile."
    else "Paste your profile" to "Paste the copied JSON into GitHub’s editor. The filename is filled in."
    val steps = listOf(
        pasteStep,
        "Propose changes" to "Tap Commit changes…, then Propose changes in the pop-up.",
        "Open a pull request" to "Tap Create pull request and submit it.",
    )
    if (wide) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEachIndexed { index, (title, instructions) ->
                SubmissionStep(index + 1, title, instructions, Modifier.weight(1f).fillMaxHeight())
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEachIndexed { index, (title, instructions) ->
                SubmissionStep(index + 1, title, instructions, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SubmissionStep(number: Int, title: String, instructions: String, modifier: Modifier) {
    Surface(modifier, shape = ActionCorner, color = PanelAlt, border = BorderStroke(1.dp, Line)) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.size(22.dp), shape = CircleShape, color = AccentContainer, contentColor = Accent) {
                Box(contentAlignment = Alignment.Center) {
                    Text(number.toString(), style = MaterialTheme.typography.labelMedium)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionTitle(title)
                Hint(instructions)
            }
        }
    }
}

internal data class CommunityEntry(
    val filename: String,
    val name: String? = null,
    val description: String = "",
    val author: String = "",
) {
    val title get() = name ?: filename.substringBeforeLast('.').replace('-', ' ').replace('_', ' ')
}

internal suspend fun loadCommunityEntries(): Result<List<CommunityEntry>> =
    withContext(Dispatchers.IO) { runCatching { readCommunityEntries() } }

internal suspend fun loadCommunityProfile(entry: CommunityEntry): Result<Profile> = withContext(Dispatchers.IO) {
    runCatching {
        val url = "https://raw.githubusercontent.com/$REPOSITORY/main/$FOLDER/${Uri.encode(entry.filename)}"
        Configuration.import(download(url, Configuration.MAX_BYTES))
    }
}

internal suspend fun loadCommunityDescriptions(entries: List<CommunityEntry>, onLoaded: (CommunityEntry) -> Unit) {
    for (batch in entries.chunked(4)) {
        coroutineScope {
            batch.map { entry ->
                async {
                    loadCommunityProfile(entry).getOrNull()?.let {
                        onLoaded(entry.copy(name = it.name, description = it.description.orEmpty(), author = it.author))
                    }
                }
            }.awaitAll()
        }
    }
}

private fun readCommunityEntries(): List<CommunityEntry> {
    val json = JSONArray(download("https://api.github.com/repos/$REPOSITORY/contents/$FOLDER?ref=main", 1024 * 1024))
    return (0 until json.length()).mapNotNull { index ->
        val file = json.getJSONObject(index)
        val name = file.optString("name")
        if (file.optString("type") == "file" && name.endsWith(".json", ignoreCase = true) &&
            '/' !in name && '\\' !in name && file.optLong("size") in 1L..Configuration.MAX_BYTES.toLong()) {
            CommunityEntry(name)
        } else null
    }.sortedBy { it.title.lowercase() }
}

private fun download(url: String, maxBytes: Int): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "Droidoller")
        return connection.inputStream.use { it.readBoundedText(maxBytes) }
    } finally {
        connection.disconnect()
    }
}

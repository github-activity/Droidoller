package dev.droidoller

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.droidoller.core.Configuration
import dev.droidoller.core.Presets
import dev.droidoller.core.Profile

@Composable
internal fun Profiles(activity: MainActivity, wide: Boolean) {
    var rename by rememberSaveable { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    val profile = activity.profile
    val documents = rememberProfileDocuments(activity)
    var creating by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var community by remember { mutableStateOf<Result<List<CommunityEntry>>?>(null) }
    val communityMetadata = remember { mutableStateMapOf<String, CommunityEntry>() }
    var communitySelection by remember { mutableStateOf<String?>(null) }
    var loadingDescriptions by remember { mutableStateOf(false) }
    var catalogRequest by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    val closeSearch = {
        focusManager.clearFocus()
        searching = false
        query = ""
    }
    BackHandler(searching, onBack = closeSearch)
    LaunchedEffect(catalogRequest) {
        community = null
        communityMetadata.clear()
        val catalog = loadCommunityEntries()
        val entries = catalog.getOrNull().orEmpty()
        loadingDescriptions = entries.isNotEmpty()
        community = catalog
        loadCommunityDescriptions(entries) { communityMetadata[it.filename] = it }
        loadingDescriptions = false
    }
    var submitting by rememberSaveable { mutableStateOf(false) }
    val hasRoom = activity.profiles.size < Configuration.MAX_PROFILES
    if (creating) NewProfileDialog(activity, onDismiss = { creating = false })
    if (submitting) SubmitProfileDialog(activity, profile, onDismiss = { submitting = false })
    if (rename) {
        var name by rememberSaveable(profile.id) { mutableStateOf(profile.name) }
        var description by rememberSaveable(profile.id) { mutableStateOf(profile.displayDescription()) }
        AppAlertDialog(onDismissRequest = { rename = false }, title = { Text("Profile details") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(),
                        label = { Text("Name") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                    OutlinedTextField(description, { value ->
                        description = value.replace('\r', ' ').replace('\n', ' ').filterNot { it.isISOControl() }
                            .take(Configuration.MAX_PROFILE_DESCRIPTION)
                    }, Modifier.fillMaxWidth(), label = { Text("Description (optional)") }, minLines = 2, maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    activity.updateProfile(profile.copy(name = name.trim(), description = description.trim()))
                    rename = false
                }, enabled = name.isNotBlank() && name.none { it.isISOControl() }) { Text("Save") }
            }, dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } })
    }
    if (delete || reset) {
        AppAlertDialog(onDismissRequest = { delete = false; reset = false },
            title = { Text(if (delete) "Delete profile?" else "Reset profile?") },
            text = { Text(if (delete) "This removes ${profile.name} from this phone." else
                "This restores the original controls and mappings for ${profile.name}.") },
            confirmButton = {
                TextButton(onClick = {
                    if (delete) activity.removeProfile(profile.id) else {
                        activity.updateProfile(Configuration.reset(profile))
                        activity.motion.reset()
                    }
                    delete = false
                    reset = false
                }) { Text(if (delete) "Delete" else "Reset") }
            }, dismissButton = { TextButton(onClick = { delete = false; reset = false }) { Text("Cancel") } })
    }
    @Composable fun Actions(modifier: Modifier, previewHeight: Dp) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelGroup(header = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileIdentity(profile, MaterialTheme.typography.titleMedium, Modifier.weight(1f))
                    Row(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClickLabel = "Submit to community") { submitting = true }
                            .heightIn(min = 32.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_upload), null, Modifier.size(15.dp), tint = Accent)
                        Text("Submit", color = Accent, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }) {
                profile.description?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                ProfileLayoutPreview(profile, previewHeight)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ProfileAction("Edit layout") { activity.show(Screen.EDITOR) }
                    ProfileAction("Duplicate", enabled = hasRoom) {
                        activity.addProfile(profile.copy(id = Configuration.newId(), name = profile.name.take(34) + " copy"))
                    }
                    ProfileAction("Rename") { rename = true }
                    ProfileAction("Reset") { reset = true }
                    ProfileAction("Delete", enabled = activity.profiles.size > 1) { delete = true }
                }
            }
            PanelGroup("Profile files") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    TextButton(onClick = documents.import) { Text("Import JSON") }
                    TextButton(onClick = { documents.export(profile) }) { Text("Export JSON") }
                    TextButton(onClick = { submitting = true }) { Text("Submit to community") }
                    TextButton(onClick = activity::restorePresets) { Text("Restore missing presets") }
                }
            }
        }
    }
    val filter = query.trim()
    val stockOrder = remember { Presets.profiles.map { it.id } }
    val stockIds = remember(stockOrder) { stockOrder.toSet() }
    val localProfiles = activity.profiles
    val (stock, personal) = remember(localProfiles, stockOrder, stockIds) {
        val byId = localProfiles.associateBy { it.id }
        stockOrder.mapNotNull(byId::get) to localProfiles.filterNot { it.id in stockIds }
    }
    val stockResults = stock.rankedProfileMatches { it.matchRank(filter) }
    val personalResults = personal.rankedProfileMatches { it.matchRank(filter) }
    val entries = community?.getOrNull().orEmpty().map { communityMetadata[it.filename] ?: it }
    val communityResults = entries.rankedProfileMatches {
        profileMatchRank(filter, it.title, it.description, it.author)
    }
    val preview = communityResults.firstOrNull { it.filename == communitySelection }
    val importCommunity: (Profile) -> Unit = {
        activity.addProfile(it)
        communitySelection = null
        closeSearch()
    }

    val libraryScroll = rememberLazyListState()
    @Composable fun Library(modifier: Modifier, narrowPreviewHeight: Dp = 170.dp) {
        val searchFocus = remember { FocusRequester() }
        Column(modifier) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Controller profiles", Modifier.weight(1f).semantics { heading() },
                    color = TextBright, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { creating = true }, enabled = hasRoom,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = Accent)) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = "New profile", Modifier.size(22.dp))
                }
                IconButton(onClick = { if (searching) closeSearch() else searching = true },
                    colors = IconButtonDefaults.iconButtonColors(contentColor = if (searching) Accent else TextMuted)) {
                    Icon(painterResource(if (searching) R.drawable.ic_close else R.drawable.ic_search),
                        contentDescription = if (searching) "Close search" else "Search profiles", Modifier.size(22.dp))
                }
            }
            if (searching) {
                LaunchedEffect(searchFocus) { searchFocus.requestFocus() }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(searchFocus),
                    singleLine = true, placeholder = { Text("Search profiles") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }))
                Spacer(Modifier.height(4.dp))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = libraryScroll,
                contentPadding = PaddingValues(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(stockResults, key = { "local:${it.id}" }) { item ->
                    LocalProfileRow(item, active = item.id == profile.id) {
                        focusManager.clearFocus()
                        communitySelection = null
                        activity.choose(item.id)
                    }
                }
                item("personal-heading") { LibraryHeading("Your profiles") }
                if (personalResults.isEmpty()) item("personal-empty") {
                    Hint(if (filter.isBlank()) "Profiles you create or import appear here." else "No matching saved profiles.")
                }
                items(personalResults, key = { "local:${it.id}" }) { item ->
                    LocalProfileRow(item, active = item.id == profile.id) {
                        focusManager.clearFocus()
                        communitySelection = null
                        activity.choose(item.id)
                    }
                }
                if (!wide && preview == null && profile.matchRank(filter) != null) {
                    item("local-actions") { Actions(Modifier.fillMaxWidth().padding(top = 4.dp), narrowPreviewHeight) }
                }
                item("community-heading") {
                    Row(
                        Modifier.padding(top = 4.dp).clip(ActionCorner)
                            .clickable(role = Role.Button, onClickLabel = "Open community profiles on GitHub") {
                                openGitHubPage(activity, COMMUNITY_BROWSE)
                            }
                            .heightIn(min = 32.dp).padding(end = 7.dp).semantics { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Community", color = Accent, style = MaterialTheme.typography.labelLarge)
                        Icon(painterResource(R.drawable.ic_open_external), null, Modifier.size(13.dp), tint = Accent)
                    }
                }
                when {
                    community == null -> item("community-loading") { Hint("Loading community profiles…") }
                    community?.isFailure == true -> item("community-error") {
                        Column {
                            Hint("Couldn't load community profiles.")
                            FlowRow {
                                TextButton(onClick = { catalogRequest++ }) { Text("Retry") }
                                TextButton(onClick = { openGitHubPage(activity, COMMUNITY_BROWSE) }) { Text("Open on GitHub") }
                            }
                        }
                    }
                    communityResults.isEmpty() && filter.isNotBlank() && loadingDescriptions ->
                        item("community-searching") { Hint("Checking community descriptions…") }
                    communityResults.isEmpty() -> item("community-empty") {
                        Hint(if (entries.isEmpty()) "No community profiles yet." else "No matching community profiles.")
                    }
                    else -> items(communityResults, key = { "community:${it.filename}" }) { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val selected = entry.filename == preview?.filename
                            Row(Modifier.profileRow(selected).clickable(role = Role.Button) {
                                focusManager.clearFocus()
                                communitySelection = if (selected) null else entry.filename
                            }.semantics { this.selected = selected }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text(entry.title, color = TextBright, style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    ProfileDescription(entry.description, maxLines = 2)
                                }
                            }
                            if (selected && !wide) {
                                CommunityProfilePreview(entry, hasRoom, narrowPreviewHeight, importCommunity)
                            }
                        }
                    }
                }
            }
        }
    }

    val gutter = 14.dp
    if (wide) {
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
            Row(Modifier.fillMaxSize().padding(horizontal = gutter),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Library(Modifier.weight(.40f).fillMaxHeight())
                BoxWithConstraints(Modifier.weight(.60f).fillMaxHeight()) {
                    val height = minOf(maxHeight * .64f, maxWidth * .56f).coerceAtLeast(162.dp)
                    val details = Modifier.fillMaxSize().verticalScroll(scroll)
                    if (preview == null) Actions(details, height)
                    else Column(details) { CommunityProfilePreview(preview, hasRoom, height, importCommunity) }
                }
            }
            ScrollIndicator(scroll, gutter)
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val height = ((maxWidth - gutter * 2) * .52f).coerceIn(162.dp, 260.dp)
            Library(Modifier.fillMaxSize().padding(horizontal = gutter), height)
            ScrollIndicator(libraryScroll, gutter)
        }
    }
}

private fun Profile.matchRank(query: String) = profileMatchRank(query, name, displayDescription(), author)

internal fun profileMatchRank(query: String, name: String, description: String, author: String): Int? = when {
    name.contains(query, ignoreCase = true) -> 0
    description.contains(query, ignoreCase = true) -> 1
    author.contains(query, ignoreCase = true) -> 2
    else -> null
}

internal fun <T> List<T>.rankedProfileMatches(rank: (T) -> Int?): List<T> =
    mapNotNull { item -> rank(item)?.let { it to item } }.sortedBy { it.first }.map { it.second }

private fun Profile.displayDescription(): String = description ?: when (id) {
    "standard" -> "Independent sticks and full controls"
    "racing" -> "Steering stick, face buttons and item hold"
    "combined" -> "One stick for steering and throttle"
    "tilt" -> "Tilt steering with accelerate and brake buttons"
    else -> ""
}

@Composable
private fun LibraryHeading(title: String) {
    Text(title, Modifier.padding(top = 7.dp).semantics { heading() }, color = TextMuted,
        style = MaterialTheme.typography.labelLarge)
}

private fun Modifier.profileRow(active: Boolean) = fillMaxWidth()
    .background(if (active) PanelAlt else Panel, Corner)
    .border(1.dp, if (active) Accent.copy(alpha = .55f) else Line, Corner)
    .clip(Corner)

@Composable
private fun LocalProfileRow(item: Profile, active: Boolean, onClick: () -> Unit) {
    Row(Modifier.profileRow(active).selectable(active, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = active, onClick = null)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            ProfileIdentity(item, MaterialTheme.typography.bodyMedium)
            ProfileDescription(item.displayDescription(), maxLines = 1)
        }
    }
}

@Composable
private fun ProfileIdentity(profile: Profile, titleStyle: TextStyle, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val maxAuthorWidth = maxWidth * .5f
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(profile.name, Modifier.weight(1f, fill = false), color = TextBright, style = titleStyle,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (profile.author.isNotBlank()) {
                Surface(Modifier.widthIn(max = maxAuthorWidth), color = PanelAlt, contentColor = TextMuted,
                    shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, Line)) {
                    Text(
                        buildAnnotatedString {
                            append("by ")
                            withStyle(SpanStyle(color = Accent, fontWeight = FontWeight.Medium)) { append(profile.author) }
                        },
                        Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileDescription(description: String, maxLines: Int) {
    if (description.isNotBlank()) {
        Text(description, color = TextMuted, style = MaterialTheme.typography.bodySmall,
            maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ProfileAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        TextButton(onClick = onClick, enabled = enabled, shape = ActionCorner,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ProfileLayoutPreview(profile: Profile, height: Dp) {
    ControllerSurface(profile, Modifier.fillMaxWidth().height(height).background(Ink, RoundedCornerShape(8.dp)))
}

@Composable
private fun CommunityProfilePreview(entry: CommunityEntry, canImport: Boolean, height: Dp, onImport: (Profile) -> Unit) {
    var retry by remember(entry.filename) { mutableIntStateOf(0) }
    var result by remember(entry.filename) { mutableStateOf<Result<Profile>?>(null) }
    LaunchedEffect(entry.filename, retry) {
        result = null
        result = loadCommunityProfile(entry)
    }
    val profile = result?.getOrNull()
    PanelGroup(header = {
        if (profile == null) SectionTitle(entry.title)
        else ProfileIdentity(profile, MaterialTheme.typography.titleMedium)
    }) {
        when {
            profile != null -> {
                profile.description?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                ProfileLayoutPreview(profile, height)
                Button(onClick = { onImport(profile) }, enabled = canImport, shape = ActionCorner) { Text("Import profile") }
            }
            result == null -> Hint("Loading layout…")
            else -> {
                Hint("Couldn't open this profile.")
                TextButton(onClick = { retry++ }) { Text("Retry") }
            }
        }
    }
}

package com.vaultx.explorer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.vaultx.explorer.R
import com.vaultx.explorer.core.FileCategory
import com.vaultx.explorer.core.Outcome
import com.vaultx.explorer.core.Running
import com.vaultx.explorer.core.SOCIAL_APPS
import com.vaultx.explorer.data.AppContainer
import com.vaultx.explorer.data.label
import com.vaultx.explorer.data.progressText
import com.vaultx.explorer.ui.remote.Crumb
import com.vaultx.explorer.ui.remote.remoteScreens
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute
@Serializable data class BrowseRoute(val path: String)
/** At most one is set: where to search. Everywhere if none is. */
@Serializable data class SearchRoute(val path: String? = null, val category: String? = null, val social: String? = null)
@Serializable data class CategoryRoute(val category: String)
@Serializable data class SocialRoute(val app: String)
@Serializable data object TrashRoute
@Serializable data object VaultRoute
@Serializable data object DuplicatesRoute
@Serializable data object ConnectionsRoute
/** [id] is the connection to change, or null to add one. */
@Serializable data class ConnectionFormRoute(val kind: String, val id: String? = null)
/** [trail] is a list of [Crumb], from the first folder below the root to the one shown. */
@Serializable data class RemoteRoute(val id: String, val trail: String = "[]")
@Serializable data object ShareRoute
@Serializable data object ArchiveRoute
@Serializable data object ArchivedFilesRoute
@Serializable data object SettingsRoute
@Serializable data object PrivacyRoute
@Serializable data object LicensesRoute
@Serializable data class LicenseRoute(val index: Int)

@Composable
fun VaultXRoot(container: AppContainer) {
    VaultXTheme {
        Surface(Modifier.fillMaxSize()) {
            var allowed by remember { mutableStateOf(container.hasFileAccess()) }
            LifecycleResumeEffect(Unit) {
                allowed = container.hasFileAccess()
                // Files may have changed while another app was in front.
                container.runner.filesChanged()
                onPauseOrDispose {}
            }
            if (allowed) {
                LaunchedEffect(Unit) {
                    container.purgeTrash()
                    container.archive.catchUp()
                }
                Explorer(container)
            } else {
                AccessScreen()
            }
        }
    }
}

@Composable
private fun AccessScreen() {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        DialBadge(R.drawable.ic_folder, Modifier.appear())
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.access_title), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.access_body), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.access_privacy), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(32.dp))
        Text(
            stringResource(R.string.access_steps),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { openFileAccess(context) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(stringResource(R.string.access_button)) }
    }
}

/** Android's own switch for file access. */
internal fun openFileAccess(context: Context) {
    val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", context.packageName, null))
    try {
        context.startActivity(own)
    } catch (_: ActivityNotFoundException) {
        // Some phones only have the list of all apps.
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

@Composable
private fun Explorer(container: AppContainer) {
    val context = LocalContext.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbars = remember { SnackbarHostState() }
    val actions = remember { FileActions(context, container, scope, snackbars) { nav.openFolder(it) } }
    val running by container.runner.running.collectAsStateWithLifecycle()

    val undoLabel = stringResource(R.string.undo)
    val showLabel = stringResource(R.string.show)
    LaunchedEffect(Unit) {
        container.runner.outcomes.collect { outcome ->
            if (outcome is Outcome.ReadyToOpen) {
                actions.openReadOnly(outcome.copy)
                return@collect
            }
            launch {
                snackbars.currentSnackbarData?.dismiss()
                val undo = (outcome as? Outcome.Trashed)?.entries.orEmpty()
                val archived = (outcome as? Outcome.Archived)?.run?.stored.orEmpty()
                val place = when (outcome) {
                    is Outcome.Compressed -> outcome.zip.parentFile
                    is Outcome.Downloaded -> outcome.files.firstOrNull()?.parentFile
                    is Outcome.Extracted -> outcome.result.takeIf { it.isDirectory } ?: outcome.result.parentFile
                    else -> null
                }
                val result = snackbars.showSnackbar(
                    outcomeMessage(context, outcome),
                    actionLabel = if (undo.isNotEmpty() || archived.isNotEmpty()) undoLabel else if (place != null) showLabel else null,
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    when {
                        place != null -> nav.openFolder(place)
                        archived.isNotEmpty() -> actions.undoArchive(archived)
                        else -> actions.restore(undo)
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val busy = rememberSlow(running)
        val bar = updateTransition(busy != null, label = "job bar")
        Box(Modifier.weight(1f).then(if (bar.currentState || bar.targetState) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
            CompositionLocalProvider(LocalSnackbars provides snackbars) { Screens(nav, container, actions) }
        }
        var last by remember { mutableStateOf(busy) }
        if (busy != null) last = busy
        bar.AnimatedVisibility(
            { it },
            enter = expandVertically(tween(Motion.STANDARD, easing = Motion.Arrive), Alignment.Top) + fadeIn(tween(Motion.QUICK)),
            exit = shrinkVertically(tween(Motion.QUICK, easing = Motion.Leave), Alignment.Top) + fadeOut(tween(Motion.QUICK)),
        ) { Box(Modifier.ignoreTouches(busy == null)) { last?.let { JobBar(it, container.runner::cancel) } } }
    }
    actions.Dialogs()
}

/** Null until a job has taken long enough to be worth showing. */
@Composable
private fun rememberSlow(running: Running?): Running? {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(running != null) {
        slow = false
        if (running != null) {
            delay(400)
            slow = true
        }
    }
    return running.takeIf { slow }
}

@Composable
private fun JobBar(running: Running, onCancel: () -> Unit) {
    val progress = running.progress
    BottomPanel {
        Column {
            if (progress != null && progress.totalBytes > 0) {
                val done by animateFloatAsState(progress.bytesDone.toFloat() / progress.totalBytes, tween(Motion.STANDARD), label = "job")
                LinearProgressIndicator({ done }, Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val amount = progressText(LocalContext.current, running)
                    val label = stringResource(running.kind.label)
                    Text(
                        if (amount == null) label else stringResource(R.string.count_and_size, label, amount),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        progress?.currentName.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

/** Goes back to the folder if it is already open further up, so Back never retraces the same folders. */
private fun NavHostController.openFolder(folder: File) {
    val route = BrowseRoute(folder.path)
    if (!popBackStack(route, inclusive = false)) navigate(route)
}

private fun socialApp(id: String) = SOCIAL_APPS.first { it.id == id }

private val SearchRoute.scope: SearchScope
    get() = when {
        path != null -> SearchScope.Folder(File(path))
        category != null -> SearchScope.Category(FileCategory.valueOf(category))
        social != null -> SearchScope.Social(socialApp(social))
        else -> SearchScope.Everywhere
    }

@Composable
private fun Screens(nav: NavHostController, container: AppContainer, actions: FileActions) {
    val back: () -> Unit = { nav.popBackStack() }
    val pickDestination = { container.volumes.roots().firstOrNull()?.let { nav.openFolder(it) } ?: Unit }
    val direction = LocalLayoutDirection.current
    val motion = remember(direction) { ScreenMotion(rightToLeft = direction == LayoutDirection.Rtl) }
    val home = remember { KeptScreen() }
    Box {
        KeptScreenHost(home, motion) {
            HomeScreen(
                container,
                onSocial = { nav.navigate(SocialRoute(it.id)) },
                onCategory = { nav.navigate(CategoryRoute(it.name)) },
                onVolume = { nav.openFolder(it.root) },
                onRemote = { nav.navigate(ConnectionsRoute) },
                onVault = { nav.navigate(VaultRoute) },
                onDuplicates = { nav.navigate(DuplicatesRoute) },
                onArchive = { nav.navigate(ArchiveRoute) },
                onShare = { nav.navigate(ShareRoute) },
                onTrash = { nav.navigate(TrashRoute) },
                onSearch = { nav.navigate(SearchRoute()) },
                onSettings = { nav.navigate(SettingsRoute) },
            )
        }
        NavHost(
            nav,
            startDestination = HomeRoute,
            enterTransition = { motion.enter },
            exitTransition = { motion.exit },
            popEnterTransition = { motion.popEnter },
            popExitTransition = { motion.popExit },
            predictivePopEnterTransition = { motion.swipeEnter },
            predictivePopExitTransition = { edge -> motion.swipeExit(edge) },
        ) {
            composable<HomeRoute> { KeptScreenSlot(home, motion) }
            screens(nav, container, actions, back, pickDestination)
        }
    }
}

private fun NavGraphBuilder.screens(nav: NavHostController, container: AppContainer, actions: FileActions, back: () -> Unit, pickDestination: () -> Unit) {
    screen<BrowseRoute> {
        BrowseScreen(container, actions, File(it.toRoute<BrowseRoute>().path), nav::openFolder, { folder -> nav.navigate(SearchRoute(folder.path)) }, back)
    }
    screen<SearchRoute> {
        SearchScreen(container, actions, it.toRoute<SearchRoute>().scope, pickDestination, back)
    }
    screen<CategoryRoute> {
        val name = it.toRoute<CategoryRoute>().category
        CategoryScreen(container, actions, FileCategory.valueOf(name), { nav.navigate(SearchRoute(category = name)) }, pickDestination, back)
    }
    screen<SocialRoute> { entry ->
        val id = entry.toRoute<SocialRoute>().app
        SocialScreen(container, actions, socialApp(id), { nav.navigate(SearchRoute(social = id)) }, pickDestination, back)
    }
    screen<TrashRoute> { TrashScreen(container, actions, back) }
    screen<VaultRoute> { VaultScreen(container, actions, back) }
    screen<DuplicatesRoute> { DuplicatesScreen(container, actions, back) }
    remoteScreens(nav, container, actions, back, pickDestination)
    screen<ShareRoute> { ShareScreen(container.share, back) }
    screen<ArchiveRoute> { ArchiveScreen(container, actions, { nav.navigate(ArchivedFilesRoute) }, back) }
    screen<ArchivedFilesRoute> { ArchivedFilesScreen(container, actions, back) }
    screen<SettingsRoute> { SettingsScreen(container, { nav.navigate(PrivacyRoute) }, { nav.navigate(LicensesRoute) }, back) }
    screen<PrivacyRoute> { PrivacyScreen(cloud = container.remote.hasCloud, back) }
    screen<LicensesRoute> { LicensesScreen({ nav.navigate(LicenseRoute(it)) }, back) }
    screen<LicenseRoute> { LicenseScreen(LICENSED[it.toRoute<LicenseRoute>().index], back) }
}

internal inline fun <reified T : Any> NavGraphBuilder.screen(crossinline content: @Composable (NavBackStackEntry) -> Unit) =
    composable<T> { entry -> CompositionLocalProvider(LocalScreen provides this) { MovingScreen { content(entry) } } }

package com.example.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.ai.TalkingPhotoAiService
import com.example.auth.authStateFlow
import com.example.data.firebase.ProjectRepository
import com.example.media.VoiceSynthesisEngine
import com.example.ui.account.AccountScreen
import com.example.ui.auth.AuthScreen
import com.example.ui.studio.StudioScreen
import com.example.ui.studio.StudioViewModel
import com.example.ui.theme.CoralPrimary
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface
import com.example.ui.videos.MyVideosScreen
import com.example.ui.videos.VideoPlayerDialog
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File

private enum class StudioTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    STUDIO("studio", "Studio", Icons.Filled.MovieCreation, Icons.Outlined.MovieCreation, "tab_studio"),
    VIDEOS("videos", "My Videos", Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary, "tab_videos"),
    ACCOUNT("account", "Account", Icons.Filled.Person, Icons.Outlined.Person, "tab_account")
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        androidx.compose.runtime.key(user.uid) {
            AuthenticatedStudioShell(currentUserId = user.uid, user = user)
        }
    }
}

@Composable
private fun AuthenticatedStudioShell(
    currentUserId: String,
    user: FirebaseUser
) {
    val viewModel: StudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                StudioViewModel(
                    projectRepository = ProjectRepository(db),
                    aiService = TalkingPhotoAiService(),
                    voiceEngine = VoiceSynthesisEngine(app.applicationContext),
                    appContext = app.applicationContext,
                    currentUserId = currentUserId
                )
            }
        }
    )

    LaunchedEffect(currentUserId) {
        viewModel.syncUserProfile(user)
    }

    var activeTab by remember { mutableStateOf(StudioTab.STUDIO) }
    var playingVideo by remember { mutableStateOf<Pair<File, String>?>(null) }
    val context = LocalContext.current

    if (activeTab != StudioTab.STUDIO) {
        BackHandler {
            activeTab = StudioTab.STUDIO
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = StudioObsidian,
            contentWindowInsets = WindowInsets.statusBars,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = StudioSurface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CoralPrimary,
                                    selectedTextColor = CoralPrimary,
                                    indicatorColor = CoralPrimary.copy(alpha = 0.16f)
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = StudioSurface
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { activeTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = CoralPrimary,
                                    selectedTextColor = CoralPrimary,
                                    indicatorColor = CoralPrimary.copy(alpha = 0.16f)
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                when (activeTab) {
                    StudioTab.STUDIO -> StudioScreen(
                        viewModel = viewModel,
                        onPlayExportedVideo = { file, title ->
                            playingVideo = file to title
                        }
                    )
                    StudioTab.VIDEOS -> MyVideosScreen(
                        viewModel = viewModel,
                        onOpenInStudio = { project ->
                            viewModel.loadProjectIntoStudio(project)
                            activeTab = StudioTab.STUDIO
                        },
                        onPlayExportedVideo = { file, title ->
                            playingVideo = file to title
                        },
                        onGoCreate = {
                            activeTab = StudioTab.STUDIO
                        }
                    )
                    StudioTab.ACCOUNT -> AccountScreen(
                        user = user,
                        viewModel = viewModel
                    )
                }
            }
        }
    }

    playingVideo?.let { (file, title) ->
        VideoPlayerDialog(
            videoFile = file,
            title = title,
            onShare = {
                val shareIntent = viewModel.createShareVideoIntent(file)
                context.startActivity(Intent.createChooser(shareIntent, "Share Talking Video"))
            },
            onDismiss = { playingVideo = null }
        )
    }
}

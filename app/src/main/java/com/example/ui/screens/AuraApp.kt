package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.core.signOutUser
import com.example.data.AgentProfile
import com.example.data.AuraAiService
import com.example.data.AuraRepository
import com.example.data.DataState
import com.example.ui.components.AuraAvatarOrb
import com.example.viewmodel.AuraViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private enum class AuraTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    AGENT(R.string.nav_agent, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "tab_agent"),
    TASKS(R.string.nav_tasks, Icons.Rounded.CheckCircle, Icons.Outlined.CheckCircle, "tab_tasks"),
    MEMORY(R.string.nav_memory, Icons.Rounded.Psychology, Icons.Outlined.Psychology, "tab_memory"),
    PERSONA(R.string.nav_persona, Icons.Rounded.Person, Icons.Outlined.Person, "tab_persona"),
}

@Composable
fun AuraApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose {
            Firebase.auth.removeAuthStateListener(listener)
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = { currentUser = Firebase.auth.currentUser })
    } else {
        key(user.uid) {
            AuthenticatedAuraShell(user = user)
        }
    }
}

@Composable
private fun AuthenticatedAuraShell(user: FirebaseUser) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: AuraViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                AuraViewModel(
                    repository = AuraRepository(db),
                    aiService = AuraAiService(),
                    currentUserId = user.uid,
                )
            }
        }
    )

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val tasksState by viewModel.tasksState.collectAsStateWithLifecycle()
    val memoriesState by viewModel.memoriesState.collectAsStateWithLifecycle()
    val activeConversationId by viewModel.activeConversationId.collectAsStateWithLifecycle()
    val isGenerating by viewModel.isGenerating.collectAsStateWithLifecycle()
    val streamingReply by viewModel.streamingReply.collectAsStateWithLifecycle()
    val isParsingQuickTask by viewModel.isParsingQuickTask.collectAsStateWithLifecycle()
    val aiError by viewModel.aiError.collectAsStateWithLifecycle()

    val agentProfile = (profileState as? DataState.Success)?.data
        ?: AgentProfile(userId = user.uid)
    val openTaskCount = (tasksState as? DataState.Success)?.data?.count { !it.completed } ?: 0
    val memoryCount = (memoriesState as? DataState.Success)?.data?.size ?: 0

    var currentTab by remember { mutableStateOf(AuraTab.AGENT) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        tonalElevation = 2.dp,
                    ) {
                        AuraTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = selected,
                                        openTaskCount = openTaskCount,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        header = {
                            AuraAvatarOrb(
                                resId = R.drawable.img_aura_orb,
                                size = 40.dp,
                                modifier = Modifier
                                    .statusBarsPadding()
                                    .padding(vertical = 8.dp),
                            )
                        },
                    ) {
                        Spacer(Modifier.size(8.dp))
                        AuraTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    TabIconWithBadge(
                                        tab = tab,
                                        selected = selected,
                                        openTaskCount = openTaskCount,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    Crossfade(targetState = currentTab, label = "aura_tab_transition") { tab ->
                        when (tab) {
                            AuraTab.AGENT -> AgentChatScreen(
                                agentProfile = agentProfile,
                                memoryCount = memoryCount,
                                openTaskCount = openTaskCount,
                                activeConversationId = activeConversationId,
                                conversationsState = conversationsState,
                                messagesState = messagesState,
                                isGenerating = isGenerating,
                                streamingReply = streamingReply,
                                aiError = aiError,
                                onDismissError = viewModel::dismissAiError,
                                onSendMessage = viewModel::sendMessage,
                                onSelectConversation = viewModel::selectConversation,
                                onNewConversation = viewModel::startNewConversation,
                                onDeleteConversation = viewModel::deleteConversation,
                                onAcceptTask = viewModel::acceptSuggestedTask,
                                onAcceptMemory = viewModel::acceptSuggestedMemory,
                            )

                            AuraTab.TASKS -> TasksScreen(
                                tasksState = tasksState,
                                isParsingQuickTask = isParsingQuickTask,
                                onMagicAdd = viewModel::magicAddTask,
                                onAddTask = viewModel::addTask,
                                onUpdateTask = viewModel::updateTask,
                                onToggleTask = viewModel::toggleTask,
                                onDeleteTask = viewModel::deleteTask,
                                onBackToAgent = { currentTab = AuraTab.AGENT },
                            )

                            AuraTab.MEMORY -> MemoryScreen(
                                memoriesState = memoriesState,
                                onAddMemory = viewModel::addMemory,
                                onUpdateMemory = viewModel::updateMemory,
                                onTogglePin = viewModel::toggleMemoryPin,
                                onDeleteMemory = viewModel::deleteMemory,
                                onBackToAgent = { currentTab = AuraTab.AGENT },
                            )

                            AuraTab.PERSONA -> PersonaScreen(
                                userDisplayName = user.displayName,
                                userEmail = user.email,
                                userPhotoUrl = user.photoUrl?.toString(),
                                agentProfile = agentProfile,
                                onSavePreferences = viewModel::savePreferences,
                                onSignOut = {
                                    signOutUser(
                                        credentialManager = credentialManager,
                                        scope = scope,
                                    )
                                },
                                onBackToAgent = { currentTab = AuraTab.AGENT },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: AuraTab,
    selected: Boolean,
    openTaskCount: Int,
) {
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    if (tab == AuraTab.TASKS && openTaskCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                ) {
                    Text(if (openTaskCount > 99) "99+" else openTaskCount.toString())
                }
            },
        ) {
            Icon(imageVector = icon, contentDescription = stringResource(tab.labelRes))
        }
    } else {
        Icon(imageVector = icon, contentDescription = stringResource(tab.labelRes))
    }
}

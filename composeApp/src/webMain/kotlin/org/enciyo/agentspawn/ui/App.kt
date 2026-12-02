package org.enciyo.agentspawn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.coroutines.launch
import org.enciyo.agentspawn.data.SessionStore
import org.enciyo.agentspawn.ui.design.AgentSpawnWrappedTheme
import org.enciyo.agentspawn.ui.features.chat.ChatRoute
import org.enciyo.agentspawn.ui.features.chat.chatIdFromUrl
import org.enciyo.agentspawn.ui.features.login.LoginRoute
import org.enciyo.agentspawn.ui.features.onboarding.OnboardingRoute
import org.enciyo.agentspawn.ui.features.splash.StartupRoute
import org.koin.compose.koinInject

@Composable
fun App(
    onNavControllerReady: suspend (NavController) -> Unit = {},
) {
    val navController = rememberNavController()
    AgentSpawnWrappedTheme {
        AppContent(navController = navController)
    }
    LaunchedEffect(navController) {
        onNavControllerReady(navController)
    }
}

@Composable
private fun AppContent(navController: NavHostController) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val sessionStore = koinInject<SessionStore>()
    val token by sessionStore.token.collectAsState()
    val currentEntry by navController.currentBackStackEntryAsState()
    // Chat id of the address the page was opened with; used once, after startup and login
    var linkedChatId by remember { mutableStateOf(chatIdFromUrl()) }

    // Without a token every screen except Login goes back to Login: logout, a 401 anywhere,
    // or a reload on a deep link such as #chat
    LaunchedEffect(token, currentEntry) {
        if (token == null && currentEntry != null) navController.navigateToLogin()
    }

    // Both chat routes show the same screen; the detail route also opens the chat named in the URL
    val chatDestination: @Composable (String?) -> Unit = { chatId ->
        ChatRoute(
            initialChatId = chatId,
            onSnackMessage = { message ->
                // Requests that fail because the session just ended would cover the Login screen
                if (sessionStore.token.value != null) {
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }
            },
            onHome = {
                navController.navigate(StartScreen) {
                    popUpTo(StartScreen) { inclusive = true }
                }
            }
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = StartScreen,
                ) {
                    composable<LoginScreen> {
                        LoginRoute(
                            onLoggedIn = {
                                navController.navigate(StartScreen) {
                                    popUpTo(LoginScreen) { inclusive = true }
                                }
                            }
                        )
                    }
                    composable<StartScreen> {
                        StartupRoute(
                            onGetStarted = { navController.navigate(OnboardingScreen) },
                            onNavigateLogin = { navController.navigateToLogin() },
                            onNavigateChat = {
                                // The start screen would otherwise replace a #chat/<id> link with plain #chat
                                val linkedId = linkedChatId
                                linkedChatId = null
                                val destination: Any = linkedId?.let(::ChatDetailScreen) ?: ChatScreen
                                navController.navigate(destination) {
                                    popUpTo(StartScreen) { inclusive = true }
                                }
                            }
                        )
                    }
                    composable<OnboardingScreen> {
                        OnboardingRoute(
                            onNavigateChat = {
                                navController.navigate(ChatScreen) {
                                    popUpTo(OnboardingScreen) { inclusive = true }
                                }
                            }
                        )
                    }
                    composable<ChatScreen> {
                        chatDestination(null)
                    }
                    composable<ChatDetailScreen> { entry ->
                        chatDestination(entry.toRoute<ChatDetailScreen>().chatId)
                    }
                }
            }
        }
    }
}

/** Clears the back stack so Back can't return to a screen of the previous session. */
private fun NavHostController.navigateToLogin() {
    if (currentDestination?.hasRoute<LoginScreen>() == true) return
    navigate(LoginScreen) {
        popUpTo(graph.id) { inclusive = true }
    }
}

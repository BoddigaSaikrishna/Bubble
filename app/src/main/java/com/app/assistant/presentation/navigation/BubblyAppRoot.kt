package com.app.assistant.presentation.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.app.assistant.presentation.screens.AboutBubblyScreen
import com.app.assistant.presentation.screens.AiProviderConfigScreen
import com.app.assistant.presentation.screens.AssistantSettingsScreen
import com.app.assistant.presentation.screens.BubblyOnboardingScreen
import com.app.assistant.presentation.screens.BubblySplashScreen
import com.app.assistant.presentation.screens.ConversationHistoryScreen
import com.app.assistant.presentation.screens.MainAssistantScreen
import com.app.assistant.presentation.screens.MemoryVaultScreen
import com.app.assistant.presentation.screens.PermissionsIntegrationsScreen
import com.app.assistant.presentation.screens.SecuritySettingsScreen
import com.app.assistant.presentation.screens.VoiceEnrollmentScreen
import com.app.assistant.presentation.theme.BubblyTheme
import com.app.assistant.viewmodel.MainViewModel
import com.app.assistant.viewmodel.MemoryViewModel
import com.app.assistant.viewmodel.SettingsViewModel
import com.app.assistant.viewmodel.VoiceEnrollmentViewModel

/**
 * Root Jetpack Compose navigation host connecting all BUBBLY screens.
 */
@Composable
fun BubblyAppRoot(
    mainViewModel: MainViewModel,
    settingsViewModel: SettingsViewModel,
    voiceEnrollmentViewModel: VoiceEnrollmentViewModel,
    memoryViewModel: MemoryViewModel,
    onToggleVisionMode: () -> Unit,
    onToggleScreenMode: () -> Unit,
    navController: NavHostController = rememberNavController()
) {
    BubblyTheme {
        val isOnboardingCompleted by settingsViewModel.isOnboardingCompleted.collectAsState()
        val ownerName by settingsViewModel.ownerDisplayName.collectAsState()
        val securityPolicy by settingsViewModel.securityPolicy.collectAsState()
        val sharePreferencesWithAi by settingsViewModel.sharePreferencesWithAi.collectAsState()
        val isVoiceProfileEnrolled by settingsViewModel.isVoiceProfileEnrolled.collectAsState()
        val lockoutRemainingSeconds by settingsViewModel.lockoutRemainingSeconds.collectAsState()
        val securityAuditEntries by settingsViewModel.securityAuditEntries.collectAsState()
        val isDefaultAssistant by settingsViewModel.isDefaultAssistant.collectAsState()
        val groups by mainViewModel.groupList.collectAsState(initial = emptyList())
        val isDeletingChat by mainViewModel.isDeletingChat.collectAsState()

        NavHost(
            navController = navController,
            startDestination = BubblyRoutes.SPLASH,
            enterTransition = {
                fadeIn(animationSpec = tween(240)) +
                    slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(240))
            },
            exitTransition = {
                fadeOut(animationSpec = tween(200))
            },
            popEnterTransition = {
                fadeIn(animationSpec = tween(240)) +
                    slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(240))
            },
            popExitTransition = {
                fadeOut(animationSpec = tween(200))
            }
        ) {
            composable(BubblyRoutes.SPLASH) {
                BubblySplashScreen(
                    isOnboardingCompleted = isOnboardingCompleted,
                    isAssistQuickLaunch = mainViewModel.isAssistQuickLaunch,
                    onNavigateToOnboarding = {
                        navController.navigate(BubblyRoutes.ONBOARDING) {
                            popUpTo(BubblyRoutes.SPLASH) { inclusive = true }
                        }
                    },
                    onNavigateToMain = {
                        navController.navigate(BubblyRoutes.MAIN_ASSISTANT) {
                            popUpTo(BubblyRoutes.SPLASH) { inclusive = true }
                        }
                    }
                )
            }

            composable(BubblyRoutes.ONBOARDING) {
                BubblyOnboardingScreen(
                    onEnrollVoice = {
                        settingsViewModel.completeOnboarding()
                        navController.navigate(BubblyRoutes.MAIN_ASSISTANT) {
                            popUpTo(BubblyRoutes.ONBOARDING) { inclusive = true }
                        }
                        navController.navigate(BubblyRoutes.VOICE_ENROLLMENT)
                    },
                    onContinueToAssistant = {
                        settingsViewModel.completeOnboarding()
                        navController.navigate(BubblyRoutes.MAIN_ASSISTANT) {
                            popUpTo(BubblyRoutes.ONBOARDING) { inclusive = true }
                        }
                    }
                )
            }

            composable(BubblyRoutes.MAIN_ASSISTANT) {
                MainAssistantScreen(
                    mainViewModel = mainViewModel,
                    settingsViewModel = settingsViewModel,
                    onToggleVisionMode = onToggleVisionMode,
                    onToggleScreenMode = onToggleScreenMode,
                    onOpenSettings = { navController.navigate(BubblyRoutes.ASSISTANT_SETTINGS) },
                    onOpenSecurity = { navController.navigate(BubblyRoutes.SECURITY_SETTINGS) },
                    onOpenVoiceEnrollment = { navController.navigate(BubblyRoutes.VOICE_ENROLLMENT) },
                    onOpenHistory = { navController.navigate(BubblyRoutes.CONVERSATION_HISTORY) },
                    onOpenAiProviderConfig = { navController.navigate(BubblyRoutes.AI_PROVIDER_CONFIG) },
                    onOpenPermissions = { navController.navigate(BubblyRoutes.PERMISSIONS_INTEGRATIONS) }
                )
            }

            composable(BubblyRoutes.VOICE_ENROLLMENT) {
                VoiceEnrollmentScreen(
                    ownerDisplayName = ownerName,
                    voiceEnrollmentViewModel = voiceEnrollmentViewModel,
                    onProfileStateChanged = { settingsViewModel.refreshSecurityState() },
                    onOpenSecuritySettings = { navController.navigate(BubblyRoutes.SECURITY_SETTINGS) },
                    onBack = {
                        settingsViewModel.refreshSecurityState()
                        navController.popBackStack()
                    }
                )
            }

            composable(BubblyRoutes.CONVERSATION_HISTORY) {
                ConversationHistoryScreen(
                    groups = groups,
                    isDeleting = isDeletingChat,
                    onSelectGroup = { groupId ->
                        mainViewModel.loadMessagesFromGroup(groupId)
                        navController.popBackStack(BubblyRoutes.MAIN_ASSISTANT, inclusive = false)
                    },
                    onDeleteGroup = { groupId -> mainViewModel.deleteGroup(groupId) },
                    onStartNewChat = {
                        mainViewModel.newChat()
                        navController.popBackStack(BubblyRoutes.MAIN_ASSISTANT, inclusive = false)
                    },
                    onClearCurrentChat = { mainViewModel.clearBoxes() },
                    onSearchBodies = { query -> mainViewModel.searchGroupIdsByQuery(query) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.MEMORY_VAULT) {
                MemoryVaultScreen(
                    memoryViewModel = memoryViewModel,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.ASSISTANT_SETTINGS) {
                AssistantSettingsScreen(
                    settingsViewModel = settingsViewModel,
                    onOpenSecuritySettings = { navController.navigate(BubblyRoutes.SECURITY_SETTINGS) },
                    onOpenVoiceEnrollment = { navController.navigate(BubblyRoutes.VOICE_ENROLLMENT) },
                    onOpenAiProviderConfig = { navController.navigate(BubblyRoutes.AI_PROVIDER_CONFIG) },
                    onOpenPermissionsIntegrations = { navController.navigate(BubblyRoutes.PERMISSIONS_INTEGRATIONS) },
                    onOpenConversationHistory = { navController.navigate(BubblyRoutes.CONVERSATION_HISTORY) },
                    onOpenMemoryVault = { navController.navigate(BubblyRoutes.MEMORY_VAULT) },
                    onOpenAboutBubbly = { navController.navigate(BubblyRoutes.ABOUT_BUBBLY) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.SECURITY_SETTINGS) {
                SecuritySettingsScreen(
                    policy = securityPolicy,
                    isVoiceProfileEnrolled = isVoiceProfileEnrolled,
                    lockoutRemainingSeconds = lockoutRemainingSeconds,
                    auditEntries = securityAuditEntries,
                    sharePreferencesWithAi = sharePreferencesWithAi,
                    neuralPadBackendAvailable = settingsViewModel.isNeuralPadBackendAvailable,
                    onUpdatePolicy = { settingsViewModel.updateSecurityPolicy(it) },
                    onUpdateSharePreferencesWithAi = { settingsViewModel.updateSharePreferencesWithAi(it) },
                    onOpenVoiceEnrollment = { navController.navigate(BubblyRoutes.VOICE_ENROLLMENT) },
                    onClearVoiceProfile = { settingsViewModel.clearVoiceProfile() },
                    onClearAuditLog = { settingsViewModel.clearSecurityAuditLog() },
                    onWipeAllLocalData = { includeModels, onDone ->
                        settingsViewModel.wipeAllLocalData(includeModels, onDone)
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.AI_PROVIDER_CONFIG) {
                AiProviderConfigScreen(
                    settingsViewModel = settingsViewModel,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.PERMISSIONS_INTEGRATIONS) {
                PermissionsIntegrationsScreen(
                    settingsViewModel = settingsViewModel,
                    isDefaultAssistant = isDefaultAssistant,
                    onBack = { navController.popBackStack() }
                )
            }

            composable(BubblyRoutes.ABOUT_BUBBLY) {
                AboutBubblyScreen(
                    onBack = { navController.popBackStack() }
                )
            }
        }
    }
}

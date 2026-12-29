package com.app.assistant.viewmodel

import android.content.Intent
import android.app.Application
import androidx.lifecycle.viewModelScope
import com.app.assistant.domain.PendingActionRequest
import com.app.assistant.domain.SupportedActionType
import com.app.assistant.model.Conversation
import com.app.assistant.model.DeviceAction
import com.app.assistant.util.Category
import com.app.assistant.util.LockState
import com.app.assistant.util.Constants.MAIN_CONTEXT
import kotlinx.coroutines.launch
import java.net.URI

// Call Contact UseCase Delegate (Authorize -> Lookup Contact -> Explicit Confirm -> Execute)
fun MainViewModel.callContact(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    if (chatList.isNotEmpty()) {
        val prompt = chatList.find { it.id == itemId }?.text ?: return
        val request = PendingActionRequest(
            id = newSecurityRequestId(),
            actionType = SupportedActionType.CALL,
            title = "Outgoing Phone Call",
            description = "Verify owner identity before looking up contacts and placing a phone call.",
            targetLabel = "Phone call request"
        )
        executeWithAuthorization(
            request = request,
            loadingItemId = loadingItemId,
            speak = speak,
            category = category,
            deferConfirmationUntilResolved = true
        ) { authSource ->
            var pendingAction: DeviceAction? = null
            callContactUseCase.execute(
                prompt = prompt,
                onPermissionRequest = { permissions ->
                    _uiEvent.send(UIEvent.RequestPermissions(permissions, 102))
                    processResponse(getRandomResponse(ResponseStrings.permissionContactsCall(getApplication())), loadingItemId, speak, Category.OTHER)
                },
                onIntentTriggered = { action ->
                    // Capture instead of launching immediately so explicit confirmation runs with resolved details.
                    pendingAction = action
                },
                onSuccess = { name, dialUri ->
                    val action = pendingAction
                    if (action == null) {
                        processResponse("Unable to prepare outgoing call.", loadingItemId, speak, Category.OTHER)
                        return@execute
                    }
                    val policy = settingsRepository.getSecurityPolicy()
                    if (securityRuntime.authorizationEngine.requiresExplicitConfirmation(SupportedActionType.CALL, policy)) {
                        requestExplicitConfirmation(
                            request = PendingActionRequest(
                                id = newSecurityRequestId(),
                                actionType = SupportedActionType.CALL,
                                title = "Outgoing Phone Call",
                                description = "Confirm to place this phone call now.",
                                targetLabel = name,
                                secondaryPayload = dialUri.schemeSpecificPart,
                                requiresBiometricOrVoiceAuth = false,
                                requiresExplicitConfirmation = true,
                                isAuthorized = true,
                                authorizationSource = authSource
                            ),
                            loadingItemId = loadingItemId,
                            speak = speak,
                            category = category
                        ) {
                            _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                            processResponse(
                                name,
                                loadingItemId,
                                false,
                                category,
                                navigationURI = dialUri
                            )
                        }
                    } else {
                        _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                        processResponse(
                            name,
                            loadingItemId,
                            false,
                            category,
                            navigationURI = dialUri
                        )
                    }
                },
                onFailure = { errorMsg ->
                    processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
                }
            )
        }
    }
}

// Play Song UseCase Delegate
fun MainViewModel.playSong(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    viewModelScope.launch {
        playSongUseCase.execute(
            prompt = prompt,
            onIntentTriggered = { action ->
                _uiEvent.send(UIEvent.StartIntent(action.toIntent(getApplication())))
            },
            onSuccess = { songName, videoId, thumbnailUrl, videoUri ->
                processResponse(
                    getApplication<Application>().getString(com.app.assistant.R.string.playing_song, songName),
                    loadingItemId,
                    speak,
                    category,
                    thumbnailUrl,
                    videoUri
                )
            },
            onMissingApiKey = { searchQuery ->
                processResponse(getApplication<Application>().getString(com.app.assistant.R.string.youtube_key_missing), loadingItemId, speak, Category.OTHER)
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

// Navigate UseCase Delegate (gated by independent authorization policy)
fun MainViewModel.navigate(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    val request = PendingActionRequest(
        id = newSecurityRequestId(),
        actionType = SupportedActionType.NAVIGATE,
        title = "Maps Navigation",
        description = "Authorize launching turn-by-turn navigation.",
        targetLabel = prompt.take(80)
    )
    executeWithAuthorization(request, loadingItemId, speak, category) {
        navigateUseCase.execute(
            prompt = prompt,
            onIntentTriggered = { action ->
                _uiEvent.send(UIEvent.StartIntent(action.toIntent(getApplication())))
            },
            onSuccess = { location, navigationUri ->
                processResponse(
                    getApplication<Application>().getString(com.app.assistant.R.string.navigating_to, location),
                    loadingItemId,
                    speak,
                    category,
                    navigationURI = navigationUri
                )
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

// Weather UseCase Delegate
fun MainViewModel.fetchWeather(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    viewModelScope.launch {
        getWeatherUseCase.execute(
            prompt = prompt,
            onPermissionRequest = { permissions ->
                _uiEvent.send(UIEvent.RequestPermissions(permissions, 103))
                processResponse(getRandomResponse(ResponseStrings.permissionLocation(getApplication())), loadingItemId, speak, Category.OTHER)
            },
            onLocationRequest = {
                _uiEvent.send(
                    UIEvent.GetLocationForWeather(
                        itemId,
                        loadingItemId,
                        speak,
                        category.name,
                        prompt
                    )
                )
            },
            onSuccess = { response, location ->
                processResponse(
                    response,
                    loadingItemId,
                    speak,
                    category,
                    navigationURI = URI("https://www.google.com/search?q=weather+$location")
                )
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

fun MainViewModel.onLocationReceived(
    lat: Double,
    long: Double,
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    categoryName: String,
    prompt: String,
) {
    viewModelScope.launch {
        getWeatherUseCase.processLocationWeather(
            lat = lat,
            long = long,
            prompt = prompt,
            onSuccess = { response, city ->
                processResponse(
                    response,
                    loadingItemId,
                    speak,
                    Category.valueOf(categoryName),
                    navigationURI = URI("https://www.google.com/search?q=weather+${
                        java.net.URLEncoder.encode(city, java.nio.charset.StandardCharsets.UTF_8.toString())
                    }")
                )
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

fun MainViewModel.onLocationFailed(
    loadingItemId: Long,
    speak: Boolean,
    errorType: String,
) {
    viewModelScope.launch {
        val responseText = when (errorType) {
            "GPS_OFF" -> getRandomResponse(ResponseStrings.locationServiceOff(getApplication()))
            "UNAVAILABLE" -> getRandomResponse(ResponseStrings.weatherReportUnavailable(getApplication()))
            else -> getRandomResponse(ResponseStrings.locationUnknownSuggestCity(getApplication()))
        }
        processResponse(responseText, loadingItemId, speak, Category.OTHER)
    }
}

// Set Alarm UseCase Delegate (gated by independent authorization policy)
fun MainViewModel.setAlarm(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    val request = PendingActionRequest(
        id = newSecurityRequestId(),
        actionType = SupportedActionType.SET_ALARM,
        title = "Set Alarm",
        description = "Authorize creating an alarm on this device.",
        targetLabel = prompt.take(80)
    )
    executeWithAuthorization(request, loadingItemId, speak, category) {
        setAlarmUseCase.execute(
            prompt = prompt,
            onPromptForTime = { dayMatch ->
                lockState = LockState.LockAlarm(day = dayMatch)
                processResponse(
                    getRandomResponse(ResponseStrings.promptForTime(getApplication())),
                    loadingItemId,
                    speak,
                    Category.OTHER
                )
            },
            onSuccess = { action ->
                _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                processResponse(
                    getRandomResponse(ResponseStrings.alarmSetSuccess(getApplication())),
                    loadingItemId,
                    speak,
                    category
                )
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

fun MainViewModel.handleAlarmLockState(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    state: LockState.LockAlarm,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    val request = PendingActionRequest(
        id = newSecurityRequestId(),
        actionType = SupportedActionType.SET_ALARM,
        title = "Set Alarm",
        description = "Authorize finalizing this alarm.",
        targetLabel = prompt.take(80)
    )
    executeWithAuthorization(request, loadingItemId, speak, Category.ALARM) {
        setAlarmUseCase.execute(
            prompt = prompt,
            dayOverride = state.day,
            onPromptForTime = {
                processResponse(getRandomResponse(ResponseStrings.invalidTime(getApplication())), loadingItemId, speak, Category.OTHER)
            },
            onSuccess = { action ->
                lockState = LockState.None
                _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                processResponse(getRandomResponse(ResponseStrings.alarmSetSuccess(getApplication())), loadingItemId, speak, Category.ALARM)
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

// Set Reminder UseCase Delegate (gated by independent authorization policy)
fun MainViewModel.setReminder(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    val request = PendingActionRequest(
        id = newSecurityRequestId(),
        actionType = SupportedActionType.SET_REMINDER,
        title = "Set Reminder",
        description = "Authorize creating a reminder on this device.",
        targetLabel = prompt.take(80)
    )
    executeWithAuthorization(request, loadingItemId, speak, category) {
        setReminderUseCase.execute(
            prompt = prompt,
            onPromptForTime = { dayMatch, context ->
                lockState = LockState.LockReminder(day = dayMatch, context = context)
                processResponse(getRandomResponse(ResponseStrings.promptForTime(getApplication())), loadingItemId, speak, Category.OTHER)
            },
            onSuccess = { action ->
                _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                try {
                    localMemoryRepository.saveReminder(
                        title = prompt.take(120),
                        displayTime = "Scheduled via Android Clock"
                    )
                } catch (_: Exception) {
                }
                processResponse(getRandomResponse(ResponseStrings.reminderSetSuccess(getApplication())), loadingItemId, speak, category)
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

fun MainViewModel.handleReminderLockState(
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean,
    state: LockState.LockReminder,
) {
    val prompt = chatList.find { it.id == itemId }?.text ?: return
    val request = PendingActionRequest(
        id = newSecurityRequestId(),
        actionType = SupportedActionType.SET_REMINDER,
        title = "Set Reminder",
        description = "Authorize finalizing this reminder.",
        targetLabel = prompt.take(80)
    )
    executeWithAuthorization(request, loadingItemId, speak, Category.ALARM) {
        setReminderUseCase.execute(
            prompt = prompt,
            dayOverride = state.day,
            contextOverride = state.context,
            onPromptForTime = { _, _ ->
                processResponse(getRandomResponse(ResponseStrings.invalidTime(getApplication())), loadingItemId, speak, Category.OTHER)
            },
            onSuccess = { action ->
                lockState = LockState.None
                _uiEvent.send(UIEvent.StartIntent(action.toIntent()))
                try {
                    localMemoryRepository.saveReminder(
                        title = state.context?.takeIf { it.isNotBlank() } ?: prompt.take(120),
                        displayTime = prompt.take(60)
                    )
                } catch (_: Exception) {
                }
                processResponse(getRandomResponse(ResponseStrings.reminderSetSuccess(getApplication())), loadingItemId, speak, Category.ALARM)
            },
            onFailure = { errorMsg ->
                processResponse(errorMsg, loadingItemId, speak, Category.OTHER)
            }
        )
    }
}

fun MainViewModel.callAI(
    loadingItemId: Long,
    speak: Boolean,
    category: Category,
) {
    this.callAI(loadingItemId, speak, category)
}

/**
 * Routes a validated [com.app.assistant.domain.StructuredIntent] through existing device use cases
 * (always enforcing Phase 5 authorization + confirmation for sensitive actions).
 * Actions whose Android executors arrive in Phases 7–8 remain honestly disclosed instead of faking success.
 */
fun MainViewModel.dispatchStructuredIntent(
    intent: com.app.assistant.domain.StructuredIntent,
    itemId: Long,
    loadingItemId: Long,
    speak: Boolean
) {
    if (intent.actionType != SupportedActionType.GENERAL_CHAT) {
        viewModelScope.launch {
            try {
                localMemoryRepository.recordCommandUsage(intent.actionType.name)
            } catch (_: Exception) {
            }
        }
    }
    when (intent.actionType) {
        SupportedActionType.CALL -> callContact(itemId, loadingItemId, speak, Category.CALL)
        SupportedActionType.NAVIGATE -> navigate(itemId, loadingItemId, speak, Category.NAVIGATION)
        SupportedActionType.SET_ALARM -> setAlarm(itemId, loadingItemId, speak, Category.ALARM)
        SupportedActionType.SET_REMINDER -> setReminder(itemId, loadingItemId, speak, Category.REMINDER)
        SupportedActionType.PLAY_MUSIC -> playSong(itemId, loadingItemId, speak, Category.SONGS)
        SupportedActionType.GET_WEATHER -> fetchWeather(itemId, loadingItemId, speak, Category.WEATHER)
        SupportedActionType.SEND_SMS -> {
            val recipientQuery = intent.slots["recipient"].orEmpty().trim()
            val body = intent.slots["body"].orEmpty().trim()
            val req = PendingActionRequest(
                id = newSecurityRequestId(),
                actionType = SupportedActionType.SEND_SMS,
                title = "Send SMS Message",
                description = "Verify owner identity before looking up the recipient and preparing SMS.",
                targetLabel = recipientQuery.ifBlank { "SMS recipient" },
                secondaryPayload = body.ifBlank { null }
            )
            executeWithAuthorization(
                request = req,
                loadingItemId = loadingItemId,
                speak = speak,
                category = Category.OTHER,
                deferConfirmationUntilResolved = true
            ) { authSource ->
                val app = getApplication<Application>()
                val directNumber = com.app.assistant.integrations.SmsActionService.validatePhoneNumber(recipientQuery)
                val (resolvedName, resolvedNumber) = if (directNumber != null) {
                    recipientQuery to directNumber
                } else {
                    val hasContactsPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                        app, android.Manifest.permission.READ_CONTACTS
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (!hasContactsPerm) {
                        _uiEvent.send(UIEvent.RequestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 105))
                        processResponse(
                            "Grant Contacts permission so I can look up $recipientQuery before sending an SMS.",
                            loadingItemId,
                            speak,
                            Category.OTHER
                        )
                        return@executeWithAuthorization
                    }
                    val contact = contactsRepository.findContactByName(recipientQuery)
                    if (contact == null) {
                        processResponse(
                            "I couldn't find a contact matching \"$recipientQuery\" for SMS.",
                            loadingItemId,
                            speak,
                            Category.OTHER
                        )
                        return@executeWithAuthorization
                    }
                    contact.name to contact.phoneNumber
                }

                val hasSendPerm = com.app.assistant.integrations.SmsActionService.hasSendSmsPermission(app)
                val executeSms: suspend () -> Unit = {
                    if (body.isNotBlank() && hasSendPerm) {
                        when (val sendRes = com.app.assistant.integrations.SmsActionService.sendDirectSms(app, resolvedNumber, body)) {
                            is com.app.assistant.common.AppResult.Success -> {
                                processResponse("SMS sent to $resolvedName.", loadingItemId, speak, Category.OTHER)
                            }
                            is com.app.assistant.common.AppResult.Failure -> {
                                _uiEvent.send(
                                    UIEvent.StartIntent(
                                        com.app.assistant.integrations.SmsActionService.buildComposeSmsIntent(resolvedNumber, body)
                                    )
                                )
                                processResponse(
                                    "${sendRes.message} Review and tap Send in Messages.",
                                    loadingItemId,
                                    speak,
                                    Category.OTHER
                                )
                            }
                        }
                    } else {
                        _uiEvent.send(
                            UIEvent.StartIntent(
                                com.app.assistant.integrations.SmsActionService.buildComposeSmsIntent(resolvedNumber, body)
                            )
                        )
                        val guide = if (body.isBlank()) {
                            "Opened Messages composer for $resolvedName so you can type and send your message."
                        } else {
                            "SEND_SMS permission is not granted. Opened Messages composer for $resolvedName with your draft ready."
                        }
                        processResponse(guide, loadingItemId, speak, Category.OTHER)
                    }
                }

                val policy = settingsRepository.getSecurityPolicy()
                if (securityRuntime.authorizationEngine.requiresExplicitConfirmation(SupportedActionType.SEND_SMS, policy)) {
                    requestExplicitConfirmation(
                        request = PendingActionRequest(
                            id = newSecurityRequestId(),
                            actionType = SupportedActionType.SEND_SMS,
                            title = if (hasSendPerm && body.isNotBlank()) "Send SMS Message" else "Compose SMS Message",
                            description = if (hasSendPerm && body.isNotBlank()) {
                                "Confirm to send this SMS message now."
                            } else {
                                "Confirm to open Messages with this draft."
                            },
                            targetLabel = "$resolvedName ($resolvedNumber)",
                            secondaryPayload = body.ifBlank { "(compose message in Messages app)" },
                            requiresBiometricOrVoiceAuth = false,
                            requiresExplicitConfirmation = true,
                            isAuthorized = true,
                            authorizationSource = authSource
                        ),
                        loadingItemId = loadingItemId,
                        speak = speak,
                        category = Category.OTHER,
                        onConfirmed = executeSms
                    )
                } else {
                    executeSms()
                }
            }
        }
        SupportedActionType.OPEN_APP -> {
            val appName = intent.slots["app_name"].orEmpty().ifBlank { "requested app" }
            val req = PendingActionRequest(
                id = newSecurityRequestId(),
                actionType = SupportedActionType.OPEN_APP,
                title = "Open App",
                description = "Verify owner identity before launching $appName.",
                targetLabel = appName
            )
            executeWithAuthorization(req, loadingItemId, speak, Category.OTHER) {
                when (val result = com.app.assistant.integrations.AppLauncherService.launchApp(getApplication(), appName)) {
                    is com.app.assistant.common.AppResult.Success -> {
                        processResponse("Opening ${result.data.label}.", loadingItemId, speak, Category.OTHER)
                    }
                    is com.app.assistant.common.AppResult.Failure -> {
                        processResponse(result.message, loadingItemId, speak, Category.OTHER)
                    }
                }
            }
        }
        SupportedActionType.READ_NOTIFICATIONS -> {
            val filter = intent.slots["app_filter"]
            val req = PendingActionRequest(
                id = newSecurityRequestId(),
                actionType = SupportedActionType.READ_NOTIFICATIONS,
                title = "Read Notifications",
                description = "Verify owner identity before reading recent notifications.",
                targetLabel = filter ?: "All recent notifications"
            )
            executeWithAuthorization(req, loadingItemId, speak, Category.OTHER) {
                val app = getApplication<Application>()
                if (!com.app.assistant.integrations.NotificationSummaryStore.isListenerEnabled(app)) {
                    val settingsIntent = android.content.Intent(
                        android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    _uiEvent.send(UIEvent.StartIntent(settingsIntent))
                    processResponse(
                        "Notification Access is turned off. I opened Android Settings — enable BUBBLY Notification Reader to let me read recent notifications locally.",
                        loadingItemId,
                        speak,
                        Category.OTHER
                    )
                } else {
                    val items = com.app.assistant.integrations.NotificationSummaryStore.getRecent(appFilter = filter, limit = 5)
                    val summary = com.app.assistant.integrations.NotificationSummaryStore.formatSummary(items, filter)
                    processResponse(summary, loadingItemId, speak, Category.OTHER)
                }
            }
        }
        SupportedActionType.SAVE_MEMORY -> {
            val note = intent.slots["note"].orEmpty().trim()
            val key = intent.slots["key"].orEmpty().trim().ifBlank { "Preference" }
            val category = intent.slots["category"].orEmpty().trim()
                .ifBlank { com.app.assistant.repository.LocalMemoryRepository.CATEGORY_PREFERENCE }
            val req = PendingActionRequest(
                id = newSecurityRequestId(),
                actionType = SupportedActionType.SAVE_MEMORY,
                title = "Save Local Memory",
                description = "Verify owner identity before saving an encrypted local preference.",
                targetLabel = note.take(80).ifBlank { "Preference note" }
            )
            executeWithAuthorization(req, loadingItemId, speak, Category.OTHER) {
                if (note.isBlank()) {
                    processResponse("What would you like me to remember?", loadingItemId, speak, Category.OTHER)
                } else {
                    try {
                        localMemoryRepository.saveMemory(key = key, value = note, category = category)
                        processResponse(
                            "Saved encrypted locally in Memory & Reminders: \"$note\".",
                            loadingItemId,
                            speak,
                            Category.OTHER
                        )
                    } catch (e: Exception) {
                        processResponse(
                            "Unable to encrypt and save memory: ${e.message ?: "Keystore unavailable"}",
                            loadingItemId,
                            speak,
                            Category.OTHER
                        )
                    }
                }
            }
        }
        SupportedActionType.ADD_CALENDAR_EVENT -> {
            val title = intent.slots["title"].orEmpty().trim()
            val location = intent.slots["location"].orEmpty().trim()
            val timeHint = listOfNotNull(
                intent.slots["day"]?.takeIf { it.isNotBlank() },
                intent.slots["time_expression"]?.takeIf { it.isNotBlank() }
            ).joinToString(" ")
            val req = PendingActionRequest(
                id = newSecurityRequestId(),
                actionType = SupportedActionType.ADD_CALENDAR_EVENT,
                title = "Add Calendar Event",
                description = "Verify and confirm before opening a pre-filled Calendar event draft.",
                targetLabel = title.ifBlank { "New event" },
                secondaryPayload = listOfNotNull(timeHint.ifBlank { null }, location.ifBlank { null }).joinToString(" · ").ifBlank { null }
            )
            executeWithAuthorization(req, loadingItemId, speak, Category.OTHER) {
                val app = getApplication<Application>()
                when (val res = com.app.assistant.integrations.DeviceIntegrationHelper.openCalendarEventDraft(
                    context = app,
                    title = title,
                    location = location
                )) {
                    is com.app.assistant.common.AppResult.Success -> {
                        val note = if (timeHint.isNotBlank()) " (Suggested time: $timeHint)" else ""
                        processResponse("${res.data}$note", loadingItemId, speak, Category.OTHER)
                    }
                    is com.app.assistant.common.AppResult.Failure -> {
                        processResponse(res.message, loadingItemId, speak, Category.OTHER)
                    }
                }
            }
        }
        SupportedActionType.OPEN_SETTING -> {
            val settingName = intent.slots["setting"].orEmpty().ifBlank { "system" }
            viewModelScope.launch {
                when (val res = com.app.assistant.integrations.DeviceIntegrationHelper.openSystemSetting(getApplication(), settingName)) {
                    is com.app.assistant.common.AppResult.Success -> {
                        processResponse("Opened ${res.data}.", loadingItemId, speak, Category.OTHER)
                    }
                    is com.app.assistant.common.AppResult.Failure -> {
                        processResponse(res.message, loadingItemId, speak, Category.OTHER)
                    }
                }
            }
        }
        SupportedActionType.MEDIA_CONTROL -> {
            val control = intent.slots["control"].orEmpty()
            viewModelScope.launch {
                when (val res = com.app.assistant.integrations.DeviceIntegrationHelper.dispatchMediaControl(getApplication(), control)) {
                    is com.app.assistant.common.AppResult.Success -> {
                        processResponse(res.data, loadingItemId, speak, Category.OTHER)
                    }
                    is com.app.assistant.common.AppResult.Failure -> {
                        processResponse(res.message, loadingItemId, speak, Category.OTHER)
                    }
                }
            }
        }
        SupportedActionType.GENERAL_CHAT -> callAI(loadingItemId, speak, Category.OTHER)
    }
}

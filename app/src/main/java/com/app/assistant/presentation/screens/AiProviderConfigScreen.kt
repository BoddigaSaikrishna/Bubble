package com.app.assistant.presentation.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.app.assistant.R
import com.app.assistant.llm.CustomServerPreset
import com.app.assistant.llm.LlmProvider
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.ui.screen.QrScannerDialog
import com.app.assistant.ui.screen.VerifySection
import com.app.assistant.viewmodel.SettingsViewModel
import org.json.JSONObject

/**
 * Multi-provider AI intelligence configuration screen supporting Gemini, Groq, OpenAI,
 * Anthropic, OpenRouter, DeepSeek, local Ollama, and custom endpoints.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiProviderConfigScreen(
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    val initialProvider = remember { settingsViewModel.loadLlmProvider() }
    val initialChatKey = remember { settingsViewModel.loadChatKey(initialProvider) }
    val initialModel = remember { settingsViewModel.loadLlmModel() }
    val initialCustomUrl = remember { settingsViewModel.loadLlmCustomUrl() }
    val initialCustomHeaders = remember { settingsViewModel.loadLlmCustomHeaders() }
    val initialCustomResponsePath = remember { settingsViewModel.loadLlmCustomResponsePath() }
    val initialCustomRequestTemplate = remember { settingsViewModel.loadLlmCustomRequestTemplate() }
    val initialCustomMessageFormat = remember { settingsViewModel.loadLlmCustomMessageFormat() }
    val initialCustomSystemRole = remember { settingsViewModel.loadLlmCustomSystemRole() }
    val initialCustomUserRole = remember { settingsViewModel.loadLlmCustomUserRole() }
    val initialCustomAssistantRole = remember { settingsViewModel.loadLlmCustomAssistantRole() }

    var provider by rememberSaveable { mutableStateOf(initialProvider) }
    var apiKey by rememberSaveable { mutableStateOf(initialChatKey) }
    var model by rememberSaveable { mutableStateOf(initialModel) }
    var customUrl by rememberSaveable { mutableStateOf(initialCustomUrl) }
    var customHeaders by rememberSaveable { mutableStateOf(initialCustomHeaders) }
    var customResponsePath by rememberSaveable { mutableStateOf(initialCustomResponsePath) }
    var customRequestTemplate by rememberSaveable { mutableStateOf(initialCustomRequestTemplate) }
    var customMessageFormat by rememberSaveable { mutableStateOf(initialCustomMessageFormat) }
    var customSystemRole by rememberSaveable { mutableStateOf(initialCustomSystemRole) }
    var customUserRole by rememberSaveable { mutableStateOf(initialCustomUserRole) }
    var customAssistantRole by rememberSaveable { mutableStateOf(initialCustomAssistantRole) }

    var selectedPreset by rememberSaveable { mutableStateOf(CustomServerPreset.OPENAI_COMPATIBLE) }
    var presetMenuExpanded by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var showAdvancedCustom by rememberSaveable { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }

    val verificationState by settingsViewModel.verificationState.collectAsState()
    val fetchedModelsMap by settingsViewModel.fetchedModels.collectAsState()
    val isFetchingModels by settingsViewModel.isFetchingModels.collectAsState()
    val modelFetchError by settingsViewModel.modelFetchError.collectAsState()
    val isAutoDetecting by settingsViewModel.isAutoDetecting.collectAsState()
    val autoDetectStatus by settingsViewModel.autoDetectStatus.collectAsState()
    val autoDetectSuccess by settingsViewModel.autoDetectSuccess.collectAsState()
    val ollamaUrl by settingsViewModel.ollamaUrl.collectAsState()
    val isAutoFailoverEnabled by settingsViewModel.isAutoFailoverEnabled.collectAsState()
    val allowLocalToCloudFailover by settingsViewModel.allowLocalToCloudFailover.collectAsState()
    val configuredProviders = remember(provider, apiKey, model, ollamaUrl, customUrl) {
        settingsViewModel.getConfiguredAiProviders()
    }

    LaunchedEffect(Unit) {
        settingsViewModel.resetVerificationState()
        if (initialChatKey.isNotBlank() || initialProvider == LlmProvider.OLLAMA || initialProvider == LlmProvider.OPEN_ROUTER) {
            settingsViewModel.fetchModelsForProvider(initialProvider, initialChatKey, initialCustomUrl, initialCustomHeaders)
        }
    }

    fun selectProvider(p: LlmProvider) {
        if (provider == p) return
        provider = p
        settingsViewModel.updateLlmProvider(p)
        settingsViewModel.resetVerificationState()
        val loadedKey = settingsViewModel.loadChatKey(p)
        apiKey = loadedKey
        if (p != LlmProvider.CUSTOM) {
            if (loadedKey.isBlank() && p != LlmProvider.OLLAMA) {
                model = ""
                settingsViewModel.updateLlmModel("")
            } else {
                model = p.defaultModel
                settingsViewModel.updateLlmModel(p.defaultModel)
                settingsViewModel.fetchModelsForProvider(p, loadedKey, "", "")
            }
        } else {
            model = p.defaultModel
            settingsViewModel.updateLlmModel(p.defaultModel)
        }
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "AI Provider Config",
                subtitle = "Active: ${provider.displayName}",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                BubblyGlassCard(accentColor = BubblyColors.EmeraldSuccess) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Offline Local Fallback Active",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextPrimary
                            )
                            Text(
                                text = "Alarms, reminders, calls, and navigation work locally even when cloud providers are offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        BubblyStatusPill(
                            text = "TFLite Ready",
                            color = BubblyColors.EmeraldSuccess,
                            icon = Icons.Default.OfflineBolt
                        )
                    }
                }

                // Provider Selector
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Select AI Provider",
                        subtitle = "Choose cloud or local LLM backend",
                        icon = Icons.Default.AutoAwesome
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LlmProvider.entries.forEach { p ->
                            FilterChip(
                                selected = provider == p,
                                onClick = { selectProvider(p) },
                                label = { Text(p.displayName) },
                                leadingIcon = if (provider == p) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BubblyColors.ElectricBlue.copy(alpha = 0.25f),
                                    selectedLabelColor = BubblyColors.NeonCyan,
                                    selectedLeadingIconColor = BubblyColors.NeonCyan
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it
                            settingsViewModel.updateChatApiKey(it, provider)
                            settingsViewModel.resetVerificationState()
                            if (it.isNotBlank()) {
                                if (model.isBlank()) {
                                    model = provider.defaultModel
                                    settingsViewModel.updateLlmModel(provider.defaultModel)
                                }
                                settingsViewModel.fetchModelsForProvider(provider, it, customUrl, customHeaders)
                            }
                        },
                        label = {
                            Text(
                                if (provider == LlmProvider.OLLAMA || provider == LlmProvider.CUSTOM) {
                                    "API Key (Optional for local servers)"
                                } else {
                                    "${provider.displayName} API Key"
                                }
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showQrScanner = true }) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = "Scan API Key QR",
                                    tint = BubblyColors.NeonCyan
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BubblyColors.NeonCyan,
                            unfocusedBorderColor = BubblyColors.GlassBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    val modelsList = fetchedModelsMap[provider] ?: provider.suggestedModels
                    val isKeyMissing = apiKey.isBlank() && provider != LlmProvider.OLLAMA && provider != LlmProvider.CUSTOM

                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = model,
                            onValueChange = {
                                model = it
                                settingsViewModel.updateLlmModel(it)
                                settingsViewModel.resetVerificationState()
                            },
                            label = { Text("Model Identifier") },
                            placeholder = if (isKeyMissing) {
                                { Text("Enter API key to fetch or select model") }
                            } else null,
                            supportingText = when {
                                isKeyMissing -> {
                                    { Text("Enter ${provider.displayName} API key first", color = BubblyColors.AmberWarning) }
                                }
                                !modelFetchError.isNullOrBlank() -> {
                                    { Text(modelFetchError!!, color = BubblyColors.CrimsonAlert) }
                                }
                                else -> null
                            },
                            trailingIcon = {
                                IconButton(onClick = { modelMenuExpanded = !modelMenuExpanded }) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_arrow_drop_down),
                                        contentDescription = "Select model"
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BubblyColors.NeonCyan,
                                unfocusedBorderColor = BubblyColors.GlassBorder
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false }
                        ) {
                            if (isFetchingModels) {
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text("Fetching models...")
                                        }
                                    },
                                    onClick = {}
                                )
                            } else {
                                if (provider != LlmProvider.CUSTOM || customUrl.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text("Fetch latest models from API")
                                            }
                                        },
                                        onClick = {
                                            settingsViewModel.fetchModelsForProvider(provider, apiKey, customUrl, customHeaders)
                                        }
                                    )
                                    if (modelsList.isNotEmpty()) {
                                        HorizontalDivider()
                                    }
                                }
                                modelsList.forEach { suggested ->
                                    DropdownMenuItem(
                                        text = { Text(suggested) },
                                        onClick = {
                                            model = suggested
                                            settingsViewModel.updateLlmModel(suggested)
                                            settingsViewModel.resetVerificationState()
                                            modelMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    VerifySection(
                        verificationState = verificationState,
                        onVerify = {
                            settingsViewModel.verifyModelAndSaveCapabilities(
                                provider = provider,
                                model = model,
                                apiKey = apiKey,
                                customUrl = customUrl,
                                customHeaders = customHeaders,
                                customResponsePath = customResponsePath,
                                customRequestTemplate = customRequestTemplate,
                                customMessageFormat = customMessageFormat,
                                customSystemRole = customSystemRole,
                                customUserRole = customUserRole,
                                customAssistantRole = customAssistantRole
                            )
                        }
                    )
                }

                // Custom / Local Endpoint Details
                if (provider == LlmProvider.OLLAMA) {
                    BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                        BubblySectionHeader(
                            title = "Ollama Server Endpoint",
                            subtitle = "Required before Ollama is marked configured",
                            icon = Icons.Default.SettingsEthernet
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = ollamaUrl,
                            onValueChange = {
                                settingsViewModel.updateOllamaUrl(it)
                                settingsViewModel.resetVerificationState()
                            },
                            label = { Text("Ollama Chat Endpoint URL") },
                            placeholder = { Text("e.g. http://10.0.2.2:11434/api/chat") },
                            supportingText = {
                                val ok = com.app.assistant.ai.ProviderConfigEvaluator.isOllamaConfigured(ollamaUrl, model)
                                Text(
                                    text = if (ok) "Configured" else "Not configured — enter a valid server URL and model",
                                    color = if (ok) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        BubblySecondaryButton(
                            text = "Use Emulator Default (10.0.2.2:11434)",
                            onClick = {
                                settingsViewModel.updateOllamaUrl(LlmProvider.OLLAMA.defaultUrl)
                                if (model.isBlank()) {
                                    model = LlmProvider.OLLAMA.defaultModel
                                    settingsViewModel.updateLlmModel(model)
                                }
                                settingsViewModel.resetVerificationState()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Multi-Provider Failover Safety Card
                BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                    BubblySectionHeader(
                        title = "Safe Multi-Provider Failover",
                        subtitle = "Uses only providers you have explicitly configured",
                        icon = Icons.Default.CloudDone
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (configuredProviders.isEmpty()) {
                            "Configured providers: None"
                        } else {
                            "Configured providers: ${configuredProviders.joinToString(", ") { it.displayName }}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = BubblyColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-failover on outage/rate limit", style = MaterialTheme.typography.bodyMedium, color = BubblyColors.TextPrimary)
                            Text("Switches only on timeout, network, HTTP 429, or 5xx before output starts.", style = MaterialTheme.typography.bodySmall, color = BubblyColors.TextSecondary)
                        }
                        androidx.compose.material3.Switch(
                            checked = isAutoFailoverEnabled,
                            onCheckedChange = { settingsViewModel.updateAutoProviderFailoverEnabled(it) }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Allow local Ollama to fall back to cloud", style = MaterialTheme.typography.bodyMedium, color = BubblyColors.TextPrimary)
                            Text("Off by default so local prompts never silently leave your device/LAN.", style = MaterialTheme.typography.bodySmall, color = BubblyColors.TextSecondary)
                        }
                        androidx.compose.material3.Switch(
                            checked = allowLocalToCloudFailover,
                            enabled = isAutoFailoverEnabled,
                            onCheckedChange = { settingsViewModel.updateAllowLocalToCloudFailoverEnabled(it) }
                        )
                    }
                }

                if (provider == LlmProvider.CUSTOM) {
                    BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                        BubblySectionHeader(
                            title = "Custom / Local LLM Endpoint",
                            subtitle = "Supports Ollama, LM Studio, llama.cpp, or OpenAI-compatible servers",
                            icon = Icons.Default.SettingsEthernet
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customUrl,
                            onValueChange = {
                                customUrl = it
                                settingsViewModel.updateLlmCustomUrl(it)
                                settingsViewModel.clearAutoDetectStatus()
                                settingsViewModel.resetVerificationState()
                            },
                            label = { Text("API Endpoint URL") },
                            placeholder = { Text("e.g. http://192.168.1.10:11434") },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        BubblyPrimaryButton(
                            text = if (isAutoDetecting) "Detecting Server..." else "Auto-Detect Server & Models",
                            icon = Icons.Default.CloudDone,
                            enabled = !isAutoDetecting && customUrl.isNotBlank(),
                            onClick = {
                                settingsViewModel.autoDetectAndApplyConfig(
                                    baseUrl = customUrl,
                                    apiKey = apiKey,
                                    onApplied = { detected ->
                                        customUrl = detected.completionUrl
                                        customResponsePath = detected.responsePath
                                        customRequestTemplate = detected.requestTemplate
                                        customMessageFormat = detected.messageFormat
                                        customSystemRole = detected.systemRole ?: ""
                                        customUserRole = detected.userRole
                                        customAssistantRole = detected.assistantRole
                                        if (detected.availableModels.isNotEmpty()) {
                                            model = detected.availableModels.first()
                                        }
                                    }
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (!autoDetectStatus.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            BubblyStatusPill(
                                text = autoDetectStatus!!,
                                color = if (autoDetectSuccess == true) BubblyColors.EmeraldSuccess else BubblyColors.AmberWarning
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = selectedPreset.displayName,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Server Compatibility Preset") },
                                trailingIcon = {
                                    IconButton(onClick = { presetMenuExpanded = true }) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_arrow_drop_down),
                                            contentDescription = "Select server compatibility preset"
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            DropdownMenu(
                                expanded = presetMenuExpanded,
                                onDismissRequest = { presetMenuExpanded = false }
                            ) {
                                CustomServerPreset.entries.forEach { preset ->
                                    DropdownMenuItem(
                                        text = { Text(preset.displayName) },
                                        onClick = {
                                            selectedPreset = preset
                                            presetMenuExpanded = false
                                            settingsViewModel.applyCustomPreset(
                                                preset = preset,
                                                currentUrl = customUrl,
                                                apiKey = apiKey,
                                                onApplied = { url, headers, respPath, template, format, sysRole, userRole, assRole ->
                                                    customUrl = url
                                                    customHeaders = headers
                                                    customResponsePath = respPath
                                                    customRequestTemplate = template
                                                    customMessageFormat = format
                                                    customSystemRole = sysRole
                                                    customUserRole = userRole
                                                    customAssistantRole = assRole
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BubblyColors.MidnightNavy,
                            border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvancedCustom = !showAdvancedCustom }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Advanced Payload & Role Mappings", style = MaterialTheme.typography.labelLarge)
                                Icon(
                                    imageVector = if (showAdvancedCustom) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (showAdvancedCustom) "Collapse advanced payload settings" else "Expand advanced payload settings"
                                )
                            }
                        }

                        AnimatedVisibility(visible = showAdvancedCustom) {
                            Column(
                                modifier = Modifier.padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = customHeaders,
                                    onValueChange = {
                                        customHeaders = it
                                        settingsViewModel.updateLlmCustomHeaders(it)
                                    },
                                    label = { Text("Custom Headers (JSON)") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customResponsePath,
                                    onValueChange = {
                                        customResponsePath = it
                                        settingsViewModel.updateLlmCustomResponsePath(it)
                                    },
                                    label = { Text("Response JSON Path") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customRequestTemplate,
                                    onValueChange = {
                                        customRequestTemplate = it
                                        settingsViewModel.updateLlmCustomRequestTemplate(it)
                                    },
                                    label = { Text("Request Body JSON Template") },
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 6
                                )
                                OutlinedTextField(
                                    value = customMessageFormat,
                                    onValueChange = {
                                        customMessageFormat = it
                                        settingsViewModel.updateLlmCustomMessageFormat(it)
                                    },
                                    label = { Text("Single Message JSON Format") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customSystemRole,
                                    onValueChange = {
                                        customSystemRole = it
                                        settingsViewModel.updateLlmCustomSystemRole(it)
                                    },
                                    label = { Text("System Role") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customUserRole,
                                    onValueChange = {
                                        customUserRole = it
                                        settingsViewModel.updateLlmCustomUserRole(it)
                                    },
                                    label = { Text("User Role") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = customAssistantRole,
                                    onValueChange = {
                                        customAssistantRole = it
                                        settingsViewModel.updateLlmCustomAssistantRole(it)
                                    },
                                    label = { Text("Assistant Role") },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onDismissRequest = { showQrScanner = false },
            onCodeScanned = { rawCode ->
                showQrScanner = false
                val trimmed = rawCode.trim()
                val extracted = try {
                    if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        val obj = JSONObject(trimmed)
                        listOf("chat_api_key", "chatApiKey", "gemini_api_key", "groq_api_key", "api_key", "apiKey")
                            .firstNotNullOfOrNull { k -> obj.optString(k).takeIf { it.isNotBlank() } }
                    } else {
                        trimmed.takeIf { it.isNotBlank() }
                    }
                } catch (_: Exception) {
                    null
                }
                if (!extracted.isNullOrBlank()) {
                    apiKey = extracted
                    settingsViewModel.updateChatApiKey(extracted, provider)
                    settingsViewModel.resetVerificationState()
                    if (model.isBlank()) {
                        model = provider.defaultModel
                        settingsViewModel.updateLlmModel(provider.defaultModel)
                    }
                    settingsViewModel.fetchModelsForProvider(provider, extracted, customUrl, customHeaders)
                    Toast.makeText(context, "Imported ${provider.displayName} API Key", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "No API key found in QR code", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

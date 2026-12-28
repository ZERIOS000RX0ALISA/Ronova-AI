package com.example.ui.screens.addmodel

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaUserSelection
import com.example.ui.components.RonovaLoadingIndicator
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CategoryAstra
import com.example.ui.theme.CategoryFlash
import com.example.ui.theme.CategorySystem
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald

private data class PresetOption(
    val label: String,
    val url: String,
    val category: String,
    val providerType: String,
    val modelId: String? = null
)

private data class ProviderOption(
    val label: String,
    val providerType: String
)

private data class RonovaHostPreset(
    val label: String,
    val url: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddModelScreen(
    viewModel: AddModelViewModel,
    onBack: () -> Unit,
    onProfileSaved: (EndpointProfile) -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()
    val context = LocalContext.current

    BackHandler(onBack = onBack)

    LaunchedEffect(state.ronovaPushError) {
        state.ronovaPushError?.let { err ->
            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        }
    }

    val providerOptions = listOf(
        ProviderOption("OpenAI / Local", ProviderType.OPENAI_COMPATIBLE),
        ProviderOption("Google Gemini", ProviderType.GEMINI),
        ProviderOption("Anthropic Claude", ProviderType.ANTHROPIC)
    )

    val cloudPresetOptions = when (state.providerType) {
        ProviderType.GEMINI -> listOf(
            PresetOption("Gemini 2.5 Flash", "https://generativelanguage.googleapis.com", ProfileCategory.FLASH, ProviderType.GEMINI, "gemini-2.5-flash"),
            PresetOption("Gemini 2.5 Pro", "https://generativelanguage.googleapis.com", ProfileCategory.SYSTEM, ProviderType.GEMINI, "gemini-2.5-pro"),
            PresetOption("Gemini 2.0 Flash", "https://generativelanguage.googleapis.com", ProfileCategory.FLASH, ProviderType.GEMINI, "gemini-2.0-flash")
        )
        ProviderType.ANTHROPIC -> listOf(
            PresetOption("Claude 3.7 Sonnet (Thinking)", "https://api.anthropic.com/v1", ProfileCategory.SYSTEM, ProviderType.ANTHROPIC, "claude-3-7-sonnet-20250219"),
            PresetOption("Claude 3.5 Sonnet", "https://api.anthropic.com/v1", ProfileCategory.SYSTEM, ProviderType.ANTHROPIC, "claude-3-5-sonnet-20241022"),
            PresetOption("Claude 3.5 Haiku", "https://api.anthropic.com/v1", ProfileCategory.FLASH, ProviderType.ANTHROPIC, "claude-3-5-haiku-20241022")
        )
        else -> listOf(
            PresetOption("OpenAI", "https://api.openai.com/v1", ProfileCategory.FLASH, ProviderType.OPENAI_COMPATIBLE, "gpt-4o"),
            PresetOption("Groq Cloud", "https://api.groq.com/openai/v1", ProfileCategory.FLASH, ProviderType.OPENAI_COMPATIBLE, "llama-3.3-70b-versatile"),
            PresetOption("DeepSeek", "https://api.deepseek.com/v1", ProfileCategory.SYSTEM, ProviderType.OPENAI_COMPATIBLE, "deepseek-chat"),
            PresetOption("OpenRouter", "https://openrouter.ai/api/v1", ProfileCategory.FLASH, ProviderType.OPENAI_COMPATIBLE)
        )
    }

    val isRonovaServerMode = state.providerType == ProviderType.OPENAI_COMPATIBLE &&
        state.connectionType == ConnectionType.LOCAL_CLOUD

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isRonovaServerMode) "Ronova Server & Models" else "Add Model Endpoint",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("add_model_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = PaleSilverIvory
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AbyssObsidian,
                    titleContentColor = PaleSilverIvory
                )
            )
        },
        containerColor = AbyssObsidian
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .verticalScroll(scrollState)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // 1. Provider & Connection Type
                Text(
                    text = "PROVIDER / PROTOCOL",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedAsh,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(providerOptions, key = { it.providerType }) { option ->
                        ProviderChip(
                            name = option.label,
                            isSelected = state.providerType == option.providerType,
                            onClick = { viewModel.setProviderType(option.providerType) }
                        )
                    }
                }

                if (state.providerType == ProviderType.OPENAI_COMPATIBLE) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ConnectionTypeCard(
                            title = "Local Cloud",
                            subtitle = "Ronova Server Remote Controller",
                            icon = Icons.Default.Dns,
                            isSelected = state.connectionType == ConnectionType.LOCAL_CLOUD,
                            onClick = { viewModel.setConnectionType(ConnectionType.LOCAL_CLOUD) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("connection_type_local_cloud")
                        )

                        ConnectionTypeCard(
                            title = "Cloud API",
                            subtitle = "OpenAI, Groq, DeepSeek",
                            icon = Icons.Default.Cloud,
                            isSelected = state.connectionType == ConnectionType.CLOUD_API,
                            onClick = { viewModel.setConnectionType(ConnectionType.CLOUD_API) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("connection_type_cloud_api")
                        )
                    }
                }

                if (isRonovaServerMode) {
                    RonovaServerControllerPanel(
                        state = state,
                        onServerUrlChange = { viewModel.updateRonovaServerUrl(it) },
                        onApplyPreset = { viewModel.applyRonovaServerPreset(it) },
                        onUsernameChange = { viewModel.updateRonovaUsername(it) },
                        onPinChange = { viewModel.updateRonovaPin(it) },
                        onTogglePinVisibility = { viewModel.toggleRonovaPinVisibility() },
                        onConnectAndSync = { viewModel.connectAndSyncRonovaServer() },
                        onSelectionChange = { transform -> viewModel.updateRonovaSelection(transform) },
                        onRetryPush = { viewModel.retryPushRonovaSelection() },
                        onUseInChat = {
                            viewModel.useRonovaServerInChat { profile ->
                                onProfileSaved(profile)
                            }
                        }
                    )
                } else {
                    // Quick Presets (Cloud API / Gemini / Anthropic)
                    Text(
                        text = "QUICK PRESETS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )

                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(cloudPresetOptions, key = { it.label }) { preset ->
                            PresetChip(
                                label = preset.label,
                                onClick = {
                                    if (preset.modelId != null) {
                                        viewModel.applyPreset(
                                            preset.label,
                                            preset.url,
                                            preset.category,
                                            preset.providerType,
                                            preset.modelId
                                        )
                                    } else {
                                        viewModel.applyPreset(
                                            preset.label,
                                            preset.url,
                                            preset.category,
                                            preset.providerType
                                        )
                                    }
                                }
                            )
                        }
                    }

                    // Profile Details
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "ENDPOINT CONFIGURATION",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh,
                            letterSpacing = 1.sp
                        )

                        OutlinedTextField(
                            value = state.name,
                            onValueChange = { viewModel.updateName(it) },
                            label = { Text("Display Name") },
                            placeholder = { Text("e.g. Flash GPT-4o, Claude Sonnet") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("model_name_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = textFieldColors()
                        )

                        OutlinedTextField(
                            value = state.baseUrl,
                            onValueChange = { viewModel.updateBaseUrl(it) },
                            label = { Text("Base URL") },
                            placeholder = { Text("https://api.openai.com/v1") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("base_url_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            supportingText = {
                                Text(
                                    when (state.providerType) {
                                        ProviderType.GEMINI -> "Official Google Generative AI REST endpoint (v1beta)"
                                        ProviderType.ANTHROPIC -> "Official Anthropic Claude API (v1/messages)"
                                        else -> "Must implement OpenAI-compatible /models and /chat/completions"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh
                                )
                            },
                            colors = textFieldColors()
                        )

                        OutlinedTextField(
                            value = state.apiKey,
                            onValueChange = { viewModel.updateApiKey(it) },
                            label = {
                                Text(
                                    when (state.providerType) {
                                        ProviderType.GEMINI -> "Gemini API Key"
                                        ProviderType.ANTHROPIC -> "Anthropic API Key"
                                        else -> "API Key"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    when (state.providerType) {
                                        ProviderType.GEMINI -> "AIzaSy..."
                                        ProviderType.ANTHROPIC -> "sk-ant-api..."
                                        else -> "sk-..."
                                    }
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("api_key_input"),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            visualTransformation = if (state.isApiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Key,
                                    contentDescription = null,
                                    tint = MutedAsh
                                )
                            },
                            trailingIcon = {
                                IconButton(onClick = { viewModel.toggleApiKeyVisibility() }) {
                                    Icon(
                                        imageVector = if (state.isApiKeyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (state.isApiKeyVisible) "Hide Key" else "Show Key",
                                        tint = MutedAsh
                                    )
                                }
                            },
                            supportingText = {
                                Text(
                                    "Stored securely in hardware-backed AndroidKeyStore. Never logged.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh
                                )
                            },
                            colors = textFieldColors()
                        )

                        // Test Connection Action
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                            border = BorderStroke(1.dp, CrimsonBorderSubtle),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Connection Verification",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = PaleSilverIvory
                                        )
                                        Text(
                                            text = "Must test connection before saving to discover models and verify reachability.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MutedAsh
                                        )
                                    }

                                    if (state.isTesting) {
                                        OutlinedButton(
                                            onClick = { viewModel.cancelTest() },
                                            border = BorderStroke(1.dp, RonovaCrimson),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = RonovaCrimson
                                            ),
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Cancel")
                                        }
                                    }
                                }

                                if (state.isTesting) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RonovaLoadingIndicator(
                                            size = 44.dp,
                                            modifier = Modifier.testTag("connection_test_indicator")
                                        )
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Text(
                                            text = "Testing endpoint & discovering models...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = PaleSilverIvory
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = { viewModel.testConnection() },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("test_connection_button"),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = RonovaCrimson,
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(
                                            text = if (state.hasTestedSuccessfully) "Re-test Connection" else "Test Connection",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = state.testError != null,
                                    enter = fadeIn(),
                                    exit = fadeOut()
                                ) {
                                    state.testError?.let { err ->
                                        ErrorBannerRow(message = err)
                                    }
                                }

                                AnimatedVisibility(
                                    visible = state.testSuccess != null,
                                    enter = fadeIn(),
                                    exit = fadeOut()
                                ) {
                                    state.testSuccess?.let { status ->
                                        SuccessBannerRow(message = status.message)
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = state.hasTestedSuccessfully) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "MODEL CONFIGURATION",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedAsh,
                                    letterSpacing = 1.sp
                                )

                                OutlinedTextField(
                                    value = state.selectedModel,
                                    onValueChange = { viewModel.selectModel(it) },
                                    label = { Text("Model Identifier") },
                                    placeholder = { Text("e.g. gpt-4o, gemini-2.5-flash") },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("model_identifier_input"),
                                    singleLine = true,
                                    colors = textFieldColors(),
                                    shape = RoundedCornerShape(12.dp),
                                    textStyle = RonovaMonospaceStyle.copy(fontSize = 14.sp),
                                    supportingText = {
                                        Text(
                                            text = if (state.discoveredModels.isNotEmpty()) "Select from discovered models below or customize the ID" else "Enter the target model ID for this endpoint",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MutedAsh
                                        )
                                    }
                                )

                                if (state.discoveredModels.isNotEmpty()) {
                                    Text(
                                        text = "DISCOVERED MODELS (${state.discoveredModels.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedAsh,
                                        letterSpacing = 1.sp
                                    )

                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                                        border = BorderStroke(1.dp, CrimsonBorderSubtle),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            state.discoveredModels.forEach { model ->
                                                val isSelectedModel = state.selectedModel == model.id
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 48.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(if (isSelectedModel) RonovaCrimson.copy(alpha = 0.14f) else Color.Transparent)
                                                        .clickable { viewModel.selectModel(model.id) }
                                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    RadioButton(
                                                        selected = isSelectedModel,
                                                        onClick = { viewModel.selectModel(model.id) },
                                                        colors = RadioButtonDefaults.colors(
                                                            selectedColor = RonovaCrimson,
                                                            unselectedColor = MutedAsh
                                                        )
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Column {
                                                        Text(
                                                            text = model.id,
                                                            style = RonovaMonospaceStyle.copy(fontSize = 13.sp),
                                                            fontWeight = if (isSelectedModel) FontWeight.Bold else FontWeight.Medium,
                                                            color = PaleSilverIvory
                                                        )
                                                        if (!model.ownedBy.isNullOrEmpty()) {
                                                            Text(
                                                                text = "by ${model.ownedBy}",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MutedAsh
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Category Selection (Flash / System / Astra)
                        Text(
                            text = "ASSIGN CATEGORY",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh,
                            letterSpacing = 1.sp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CategoryChoiceChip(
                                emoji = "⚡",
                                name = "Flash",
                                desc = "Fast & light",
                                accentColor = CategoryFlash,
                                isSelected = state.category == ProfileCategory.FLASH,
                                onClick = { viewModel.updateCategory(ProfileCategory.FLASH) },
                                modifier = Modifier.weight(1f)
                            )

                            CategoryChoiceChip(
                                emoji = "🧠",
                                name = "System",
                                desc = "Deep & capable",
                                accentColor = CategorySystem,
                                isSelected = state.category == ProfileCategory.SYSTEM,
                                onClick = { viewModel.updateCategory(ProfileCategory.SYSTEM) },
                                modifier = Modifier.weight(1f)
                            )

                            CategoryChoiceChip(
                                emoji = "☄️",
                                name = "Astra",
                                desc = "Local & custom",
                                accentColor = CategoryAstra,
                                isSelected = state.category == ProfileCategory.ASTRA,
                                onClick = { viewModel.updateCategory(ProfileCategory.ASTRA) },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        AnimatedVisibility(visible = state.saveError != null) {
                            state.saveError?.let { err ->
                                ErrorBannerRow(message = err)
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Button(
                            onClick = {
                                viewModel.saveProfile { saved ->
                                    onProfileSaved(saved)
                                }
                            },
                            enabled = state.hasTestedSuccessfully && state.selectedModel.isNotBlank() && !state.isSaving,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("save_model_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RonovaCrimson,
                                disabledContainerColor = SmokedCrimsonSlate,
                                contentColor = Color.White,
                                disabledContentColor = MutedAsh
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (state.isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Saving Endpoint...",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                Text(
                                    text = if (!state.hasTestedSuccessfully) {
                                        "Test Connection to Enable Saving"
                                    } else if (state.selectedModel.isBlank()) {
                                        "Enter Model Identifier to Save"
                                    } else {
                                        "Save Endpoint Profile"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RonovaServerControllerPanel(
    state: AddModelUiState,
    onServerUrlChange: (String) -> Unit,
    onApplyPreset: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onTogglePinVisibility: () -> Unit,
    onConnectAndSync: () -> Unit,
    onSelectionChange: ((RonovaUserSelection) -> RonovaUserSelection) -> Unit,
    onRetryPush: () -> Unit,
    onUseInChat: () -> Unit
) {
    val hostPresets = remember {
        listOf(
            RonovaHostPreset("LAN (192.168.1.10)", "http://192.168.1.10:1234"),
            RonovaHostPreset("Emulator (10.0.2.2)", "http://10.0.2.2:1234"),
            RonovaHostPreset("Localhost", "http://127.0.0.1:1234")
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "QUICK SERVER PRESETS",
            style = MaterialTheme.typography.labelSmall,
            color = MutedAsh,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 20.dp)
        )

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(hostPresets, key = { it.label }) { preset ->
                PresetChip(
                    label = preset.label,
                    onClick = { onApplyPreset(preset.url) }
                )
            }
        }

        // 1. Connection Header Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "RONOVA SERVER CONNECTION",
                style = MaterialTheme.typography.labelSmall,
                color = MutedAsh,
                letterSpacing = 1.sp
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = state.ronovaServerUrl,
                        onValueChange = onServerUrlChange,
                        label = { Text("Ronova Server URL") },
                        placeholder = { Text("http://192.168.1.X:1234") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ronova_server_url_input"),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        textStyle = RonovaMonospaceStyle.copy(fontSize = 14.sp),
                        supportingText = {
                            Text(
                                text = "Syncs catalog via /api/v1/setting.txt & routes chat via /v1/chat/completions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh
                            )
                        },
                        colors = textFieldColors()
                    )

                    if (state.isRonovaSyncing) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RonovaLoadingIndicator(
                                size = 40.dp,
                                modifier = Modifier.testTag("ronova_sync_indicator")
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Syncing with Ronova Server...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PaleSilverIvory
                            )
                        }
                    } else {
                        Button(
                            onClick = onConnectAndSync,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("ronova_connect_sync_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RonovaCrimson,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Connect & Sync",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Live status badge
                    val catalog = state.ronovaCatalog
                    if (state.isRonovaConnected && catalog != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(StatusSuccessEmerald.copy(alpha = 0.14f))
                                .border(1.dp, StatusSuccessEmerald.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("ronova_connected_badge"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(StatusSuccessEmerald)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Connected • Port Model: ${catalog.portModel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                                Text(
                                    text = "${catalog.llmModels.size} LLM • ${catalog.imageModels.size} Image • ${catalog.ttsModels.size + catalog.sttModels.size + catalog.musicModels.size} Audio",
                                    style = RonovaMonospaceStyle.copy(fontSize = 10.sp),
                                    color = MutedAsh
                                )
                            }
                        }
                    } else if (state.ronovaError != null) {
                        ErrorBannerRow(message = state.ronovaError)
                    }
                }
            }

            // Compact Local Identity (Memory Profile) Card
            Text(
                text = "LOCAL IDENTITY (MEMORY PROFILE)",
                style = MaterialTheme.typography.labelSmall,
                color = MutedAsh,
                letterSpacing = 1.sp
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Optional per-user headers (X-Ronova-User & X-Ronova-Pin) for server-side memory isolation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh
                    )
                    OutlinedTextField(
                        value = state.ronovaUsername,
                        onValueChange = onUsernameChange,
                        label = { Text("Username") },
                        placeholder = { Text("e.g. ronova_user") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = MutedAsh
                            )
                        },
                        supportingText = {
                            Text(
                                text = "Alphanumeric, _ and - only",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = textFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ronova_username_input")
                    )
                    OutlinedTextField(
                        value = state.ronovaPin,
                        onValueChange = onPinChange,
                        label = { Text("PIN / Passcode") },
                        placeholder = { Text("Enter server PIN") },
                        singleLine = true,
                        visualTransformation = if (state.isRonovaPinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MutedAsh
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = onTogglePinVisibility,
                                modifier = Modifier.testTag("ronova_pin_visibility_toggle")
                            ) {
                                Icon(
                                    imageVector = if (state.isRonovaPinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (state.isRonovaPinVisible) "Hide PIN" else "Show PIN",
                                    tint = MutedAsh
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = textFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ronova_pin_input")
                    )
                }
            }

            // Instant Live Sync confirmation / Offline retry notice
            AnimatedVisibility(
                visible = state.isPushingSelection || state.ronovaSyncStatusMessage != null || state.ronovaPushError != null
            ) {
                when {
                    state.isPushingSelection -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ElevatedCrimsonSlate)
                                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = HorizonFlare,
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Syncing selection to Ronova Server...",
                                style = MaterialTheme.typography.bodySmall,
                                color = PaleSilverIvory
                            )
                        }
                    }
                    state.ronovaPushError != null -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(StatusErrorCrimson.copy(alpha = 0.14f))
                                .border(1.dp, StatusErrorCrimson.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = StatusErrorCrimson,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = state.ronovaPushError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PaleSilverIvory
                                )
                            }
                            TextButton(
                                onClick = onRetryPush,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Retry Sync",
                                    tint = HorizonFlare,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Retry", color = HorizonFlare)
                            }
                        }
                    }
                    state.ronovaSyncStatusMessage != null -> {
                        SuccessBannerRow(
                            message = state.ronovaSyncStatusMessage,
                            modifier = Modifier.testTag("ronova_live_sync_banner")
                        )
                    }
                }
            }

            // 2. LLM Tier Classification + 3. Media & Audio Models (shown once synced)
            val catalog = state.ronovaCatalog
            if (catalog != null) {
                RonovaSyncedCatalogSections(
                    catalog = catalog,
                    selection = state.ronovaSelection,
                    onSelectionChange = onSelectionChange
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onUseInChat,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("use_ronova_server_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RonovaCrimson,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = "Use Ronova Server in Chat",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun RonovaSyncedCatalogSections(
    catalog: RonovaServerCatalog,
    selection: RonovaUserSelection,
    onSelectionChange: ((RonovaUserSelection) -> RonovaUserSelection) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // 2. LLM Tier Classification Section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "LLM TIER CLASSIFICATION",
                style = MaterialTheme.typography.labelSmall,
                color = MutedAsh,
                letterSpacing = 1.sp
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    RonovaCatalogDropdownRow(
                        label = "Flash",
                        subtitle = "Fast / Lightweight",
                        icon = Icons.Default.Bolt,
                        accentColor = CategoryFlash,
                        selectedValue = selection.flash,
                        entries = catalog.llmModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(flash = chosen) }
                        },
                        testTag = "ronova_tier_flash_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "Think",
                        subtitle = "Medium / Reasoning",
                        icon = Icons.Default.Psychology,
                        accentColor = CategorySystem,
                        selectedValue = selection.think,
                        entries = catalog.llmModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(think = chosen) }
                        },
                        testTag = "ronova_tier_think_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "Astra",
                        subtitle = "Heavy / Deep",
                        icon = Icons.Default.AutoAwesome,
                        accentColor = CategoryAstra,
                        selectedValue = selection.astra,
                        entries = catalog.llmModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(astra = chosen) }
                        },
                        testTag = "ronova_tier_astra_selector"
                    )
                }
            }
        }

        // 3. Media & Audio Models Section
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "MEDIA & AUDIO MODELS",
                style = MaterialTheme.typography.labelSmall,
                color = MutedAsh,
                letterSpacing = 1.sp
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    RonovaCatalogDropdownRow(
                        label = "Image Model",
                        subtitle = "Visual generation",
                        icon = Icons.Default.Image,
                        accentColor = HorizonFlare,
                        selectedValue = selection.image,
                        entries = catalog.imageModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(image = chosen) }
                        },
                        testTag = "ronova_media_image_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "LoRA",
                        subtitle = "Style & adapter weights",
                        icon = Icons.Default.Tune,
                        accentColor = GazeGold,
                        selectedValue = selection.lora,
                        entries = catalog.loraModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(lora = chosen) }
                        },
                        testTag = "ronova_media_lora_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "TTS",
                        subtitle = "Text-to-Speech voice",
                        icon = Icons.Default.RecordVoiceOver,
                        accentColor = CategoryFlash,
                        selectedValue = selection.tts,
                        entries = catalog.ttsModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(tts = chosen) }
                        },
                        testTag = "ronova_media_tts_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "STT",
                        subtitle = "Speech-to-Text recognition",
                        icon = Icons.Default.Mic,
                        accentColor = CategorySystem,
                        selectedValue = selection.stt,
                        entries = catalog.sttModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(stt = chosen) }
                        },
                        testTag = "ronova_media_stt_selector"
                    )
                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                    RonovaCatalogDropdownRow(
                        label = "Music",
                        subtitle = "Audio & music synthesis",
                        icon = Icons.Default.MusicNote,
                        accentColor = CategoryAstra,
                        selectedValue = selection.music,
                        entries = catalog.musicModels,
                        onSelect = { chosen ->
                            onSelectionChange { it.copy(music = chosen) }
                        },
                        testTag = "ronova_media_music_selector"
                    )
                }
            }
        }
    }
}

@Composable
private fun RonovaCatalogDropdownRow(
    label: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    selectedValue: String,
    entries: List<CatalogEntry>,
    onSelect: (String) -> Unit,
    testTag: String
) {
    var expanded by remember { mutableStateOf(false) }
    val displaySelected = selectedValue.ifBlank { RonovaUserSelection.AUTO }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clickable { expanded = true }
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag(testTag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = MutedAsh,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .widthIn(max = 180.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedCrimsonSlate)
                    .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displaySelected,
                    style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                    fontWeight = FontWeight.Medium,
                    color = if (displaySelected.equals(RonovaUserSelection.AUTO, ignoreCase = true)) {
                        MutedAsh
                    } else {
                        PaleSilverIvory
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Select $label",
                    tint = MutedAsh,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = ElevatedCrimsonSlate
        ) {
            val isAutoSelected = displaySelected.equals(RonovaUserSelection.AUTO, ignoreCase = true)
            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = RonovaUserSelection.AUTO,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isAutoSelected) FontWeight.Bold else FontWeight.Normal,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Server default",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh
                        )
                    }
                },
                trailingIcon = if (isAutoSelected) {
                    {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            tint = HorizonFlare,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else null,
                onClick = {
                    expanded = false
                    onSelect(RonovaUserSelection.AUTO)
                }
            )

            entries.forEach { entry ->
                val isEntrySelected = displaySelected == entry.name
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isEntrySelected) FontWeight.Bold else FontWeight.Normal,
                                color = PaleSilverIvory
                            )
                            if (entry.path.isNotBlank()) {
                                Text(
                                    text = entry.path,
                                    style = RonovaMonospaceStyle.copy(fontSize = 10.sp),
                                    color = MutedAsh,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    trailingIcon = if (isEntrySelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = HorizonFlare,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(entry.name)
                    }
                )
            }
        }
    }
}

@Composable
private fun ErrorBannerRow(
    message: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(StatusErrorCrimson.copy(alpha = 0.14f))
            .border(1.dp, StatusErrorCrimson.copy(alpha = 0.48f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = StatusErrorCrimson,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = PaleSilverIvory
        )
    }
}

@Composable
private fun SuccessBannerRow(
    message: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(StatusSuccessEmerald.copy(alpha = 0.14f))
            .border(1.dp, StatusSuccessEmerald.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = StatusSuccessEmerald,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = PaleSilverIvory,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ConnectionTypeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) ElevatedCrimsonSlate else SmokedCrimsonSlate
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) RonovaCrimson else CrimsonBorderSubtle
        ),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) RonovaCrimson else MutedAsh,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = PaleSilverIvory
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MutedAsh
            )
        }
    }
}

@Composable
private fun CategoryChoiceChip(
    emoji: String,
    name: String,
    desc: String,
    accentColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) accentColor.copy(alpha = 0.14f) else SmokedCrimsonSlate
        ),
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) accentColor else CrimsonBorderSubtle
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(text = emoji, fontSize = 18.sp)
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) accentColor else PaleSilverIvory
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MutedAsh
            )
        }
    }
}

@Composable
private fun PresetChip(
    label: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        modifier = Modifier.heightIn(min = 48.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = SmokedCrimsonSlate,
            labelColor = PaleSilverIvory
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = false,
            borderColor = CrimsonBorderSubtle
        )
    )
}

@Composable
private fun ProviderChip(
    name: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = {
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        },
        modifier = Modifier.heightIn(min = 48.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = RonovaCrimson.copy(alpha = 0.2f),
            selectedLabelColor = PaleSilverIvory,
            containerColor = SmokedCrimsonSlate,
            labelColor = MutedAsh
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = isSelected,
            borderColor = if (isSelected) RonovaCrimson else CrimsonBorderSubtle
        )
    )
}

@Composable
private fun textFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = RonovaCrimson,
    unfocusedBorderColor = CrimsonBorderSubtle,
    focusedContainerColor = SmokedCrimsonSlate,
    unfocusedContainerColor = SmokedCrimsonSlate,
    focusedLabelColor = RonovaCrimson,
    unfocusedLabelColor = MutedAsh,
    focusedTextColor = PaleSilverIvory,
    unfocusedTextColor = PaleSilverIvory,
    focusedPlaceholderColor = MutedAsh,
    unfocusedPlaceholderColor = MutedAsh
)

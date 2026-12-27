package link.aurelixes.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import link.aurelixes.android.R
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleInputParser
import link.aurelixes.android.core.shared.CustomRuleMatchMode
import link.aurelixes.android.core.shared.CustomRuleMatchType
import link.aurelixes.android.core.shared.CustomRuleParseError
import link.aurelixes.android.core.shared.CustomRuleParseResult
import link.aurelixes.android.ui.i18n.localizedLabel
import link.aurelixes.android.ui.i18n.localizedMessage
import link.aurelixes.android.ui.theme.AurelixMetrics
import link.aurelixes.android.ui.theme.AurelixTheme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RulesScreen(
    rules: List<CustomRule>,
    activeNotice: AppNotice?,
    onAddRule: (CustomRuleMatchType, String, CustomRuleAction) -> Unit,
    onToggleRule: (String) -> Unit,
    onUpdateRuleAction: (String, CustomRuleAction) -> Unit,
    onDeleteRule: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val keyboard = LocalSoftwareKeyboardController.current

    var rawInput by rememberSaveable { mutableStateOf("") }
    var selectedMode by rememberSaveable { mutableStateOf(CustomRuleMatchMode.AUTO) }
    var selectedAction by rememberSaveable { mutableStateOf(CustomRuleAction.DIRECT) }
    var showValidationError by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    val parseResult = remember(rawInput, selectedMode) {
        CustomRuleInputParser.parse(rawInput, selectedMode)
    }

    val submitRule: () -> Unit = {
        when (parseResult) {
            is CustomRuleParseResult.Success -> {
                onAddRule(parseResult.matchType, parseResult.value, selectedAction)
                rawInput = ""
                showValidationError = false
                keyboard?.hide()
            }
            is CustomRuleParseResult.Failure -> {
                showValidationError = true
            }
        }
    }

    val directLabel = CustomRuleAction.DIRECT.localizedLabel()
    val proxyLabel = CustomRuleAction.PROXY.localizedLabel()
    val rejectLabel = CustomRuleAction.REJECT.localizedLabel()

    val filteredRules = remember(rules, searchQuery, directLabel, proxyLabel, rejectLabel) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            rules
        } else {
            rules.filter { rule ->
                val actionText = when (rule.action) {
                    CustomRuleAction.DIRECT -> directLabel
                    CustomRuleAction.PROXY -> proxyLabel
                    CustomRuleAction.REJECT -> rejectLabel
                }.lowercase(Locale.ROOT)
                rule.value.lowercase(Locale.ROOT).contains(q) ||
                    rule.matchType.wireLabel.lowercase(Locale.ROOT).contains(q) ||
                    rule.action.name.lowercase(Locale.ROOT).contains(q) ||
                    actionText.contains(q)
            }
        }
    }

    val enabledCount = remember(rules) { rules.count { it.isEnabled } }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = colors.surfaceElevated,
            titleContentColor = colors.ink,
            textContentColor = colors.inkSecondary,
            title = { Text(stringResource(R.string.rules_clear_confirm_title)) },
            text = { Text(stringResource(R.string.rules_clear_confirm_message, rules.size)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClearAll()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.rules_clear_confirm_cta),
                        color = colors.danger,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(
                        text = stringResource(R.string.dialog_cancel),
                        color = colors.inkSecondary,
                    )
                }
            },
        )
    }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.rules_title),
                            color = colors.ink,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.canvas),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (activeNotice != null) {
                item(key = "notice") {
                    RulesNoticeBanner(
                        notice = activeNotice,
                        onDismiss = onDismissNotice,
                    )
                }
            }

            // Quick-add panel
            item(key = "quick_add") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(AurelixMetrics.panelRadius))
                        .background(colors.surface)
                        .border(
                            width = AurelixMetrics.hairline,
                            color = colors.rule,
                            shape = RoundedCornerShape(AurelixMetrics.panelRadius),
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = rawInput,
                        onValueChange = {
                            rawInput = it
                            if (showValidationError) showValidationError = false
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.rules_input_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            if (rawInput.isNotEmpty()) {
                                IconButton(onClick = {
                                    rawInput = ""
                                    showValidationError = false
                                }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_dismiss),
                                        tint = colors.inkMuted,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        isError = showValidationError && parseResult is CustomRuleParseResult.Failure,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            color = colors.ink,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitRule() }),
                        shape = RoundedCornerShape(AurelixMetrics.inputRadius),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.ruleStrong,
                            errorBorderColor = colors.danger,
                            focusedContainerColor = colors.surfaceControl,
                            unfocusedContainerColor = colors.surfaceControl,
                            cursorColor = colors.accent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Match type horizontal chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CustomRuleMatchMode.entries.forEach { mode ->
                            val selected = selectedMode == mode
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) colors.accent.copy(alpha = 0.18f) else colors.surfaceControl,
                                    )
                                    .border(
                                        width = AurelixMetrics.hairline,
                                        color = if (selected) colors.accent else colors.rule,
                                        shape = CircleShape,
                                    )
                                    .clickable { selectedMode = mode }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = mode.localizedLabel(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.accentText else colors.inkSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    // 3-way action segmented control: Direct / Proxy / Reject
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceControl)
                            .border(
                                width = AurelixMetrics.hairline,
                                color = colors.rule,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        CustomRuleAction.entries.forEach { action ->
                            val selected = selectedAction == action
                            val (activeBg, activeText) = actionSelectedColors(action)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) activeBg else Color.Transparent)
                                    .clickable { selectedAction = action },
                            ) {
                                Text(
                                    text = action.localizedLabel(),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) activeText else colors.inkSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    // Live rule preview or validation error
                    when (parseResult) {
                        is CustomRuleParseResult.Success -> {
                            val previewText = stringResource(
                                R.string.rules_preview_format,
                                parseResult.matchType.wireLabel,
                                parseResult.value,
                                selectedAction.localizedLabel(),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.surfaceElevated)
                                    .border(AurelixMetrics.hairline, colors.rule, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = previewText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = colors.accentText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        is CustomRuleParseResult.Failure -> {
                            val shouldDisplayError = showValidationError ||
                                (rawInput.isNotBlank() && parseResult.error != CustomRuleParseError.EMPTY)
                            if (shouldDisplayError) {
                                Text(
                                    text = parseResult.error.localizedMessage(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.danger,
                                )
                            }
                        }
                    }

                    Button(
                        onClick = submitRule,
                        enabled = parseResult is CustomRuleParseResult.Success,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.accentInk,
                            disabledContainerColor = colors.surfaceControl,
                            disabledContentColor = colors.inkMuted,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AurelixMetrics.minTouchTarget),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.rules_add_cta),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Search & management bar (shown when there is at least 1 rule)
            if (rules.isNotEmpty()) {
                item(key = "manage_bar") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.rules_search_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = colors.inkMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_dismiss),
                                            tint = colors.inkMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(AurelixMetrics.inputRadius),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.rule,
                                focusedContainerColor = colors.surface,
                                unfocusedContainerColor = colors.surface,
                                cursorColor = colors.accent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.rules_count_summary, enabledCount, rules.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.inkMuted,
                            )
                            TextButton(
                                onClick = { showClearDialog = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.heightIn(min = 34.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.rules_clear_all),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.danger,
                                )
                            }
                        }
                    }
                }
            }

            if (rules.isEmpty()) {
                item(key = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(AurelixMetrics.panelRadius))
                            .background(colors.surface)
                            .border(AurelixMetrics.hairline, colors.rule, RoundedCornerShape(AurelixMetrics.panelRadius))
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.rules_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.ink,
                        )
                        Text(
                            text = stringResource(R.string.rules_empty_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted,
                        )
                    }
                }
            } else if (filteredRules.isEmpty()) {
                item(key = "search_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.rules_search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.inkMuted,
                        )
                    }
                }
            } else {
                items(items = filteredRules, key = { it.id }) { rule ->
                    CustomRuleRow(
                        rule = rule,
                        onToggle = { onToggleRule(rule.id) },
                        onUpdateAction = { newAction -> onUpdateRuleAction(rule.id, newAction) },
                        onDelete = { onDeleteRule(rule.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomRuleRow(
    rule: CustomRule,
    onToggle: () -> Unit,
    onUpdateAction: (CustomRuleAction) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = AurelixTheme.colors
    var actionMenuExpanded by remember { mutableStateOf(false) }
    val (actionTint, actionBg) = actionPillColors(rule.action)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(colors.surface)
            .border(
                width = AurelixMetrics.hairline,
                color = if (rule.isEnabled) colors.ruleStrong else colors.rule,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Switch(
            checked = rule.isEnabled,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.accentInk,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.inkMuted,
                uncheckedTrackColor = colors.surfaceControl,
                uncheckedBorderColor = colors.ruleStrong,
            ),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (rule.isEnabled) 1f else 0.5f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = rule.value,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceControl)
                    .border(AurelixMetrics.hairline, colors.rule, CircleShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = rule.matchType.wireLabel,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = colors.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Box {
            Row(
                modifier = Modifier
                    .heightIn(min = 34.dp)
                    .clip(CircleShape)
                    .background(actionBg)
                    .border(AurelixMetrics.hairline, actionTint.copy(alpha = 0.5f), CircleShape)
                    .clickable { actionMenuExpanded = true }
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rule.action.localizedLabel(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = actionTint,
                    maxLines = 1,
                    softWrap = false,
                )
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = actionTint,
                    modifier = Modifier.size(16.dp),
                )
            }

            DropdownMenu(
                expanded = actionMenuExpanded,
                onDismissRequest = { actionMenuExpanded = false },
                containerColor = colors.surfaceElevated,
            ) {
                CustomRuleAction.entries.forEach { candidate ->
                    val (itemColor, _) = actionPillColors(candidate)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = candidate.localizedLabel(),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (candidate == rule.action) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (candidate == rule.action) itemColor else colors.ink,
                            )
                        },
                        onClick = {
                            actionMenuExpanded = false
                            if (candidate != rule.action) {
                                onUpdateAction(candidate)
                            }
                        },
                    )
                }
            }
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = stringResource(R.string.rules_delete_cd),
                tint = colors.inkMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun actionSelectedColors(action: CustomRuleAction): Pair<Color, Color> {
    val colors = AurelixTheme.colors
    return when (action) {
        CustomRuleAction.DIRECT -> colors.successBg to colors.success
        CustomRuleAction.PROXY -> colors.accent to colors.accentInk
        CustomRuleAction.REJECT -> colors.dangerBg to colors.danger
    }
}

@Composable
private fun actionPillColors(action: CustomRuleAction): Pair<Color, Color> {
    val colors = AurelixTheme.colors
    return when (action) {
        CustomRuleAction.DIRECT -> colors.success to colors.successBg
        CustomRuleAction.PROXY -> colors.info to colors.infoBg
        CustomRuleAction.REJECT -> colors.danger to colors.dangerBg
    }
}

@Composable
private fun RulesNoticeBanner(
    notice: AppNotice,
    onDismiss: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val isPositive = notice is AppNotice.CustomRuleApplied || notice is AppNotice.CustomRulesCleared
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AurelixMetrics.cardRadius))
            .background(if (isPositive) colors.infoBg else colors.dangerBg)
            .border(
                width = AurelixMetrics.hairline,
                color = if (isPositive) colors.info else colors.danger,
                shape = RoundedCornerShape(AurelixMetrics.cardRadius),
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = notice.localizedMessage(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isPositive) colors.info else colors.danger,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(28.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.action_dismiss),
                tint = if (isPositive) colors.info else colors.danger,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

package com.example.ui.screens.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.ronovaPalette

internal fun resolveAppVersionName(context: Context): String {
    val packageVersion = runCatching {
        val packageManager = context.packageManager
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, 0)
        }
        packageInfo.versionName
    }.getOrNull()

    return packageVersion?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
}

private fun copyInfoToClipboard(
    context: Context,
    label: String,
    value: String,
    confirmationMessage: String
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, confirmationMessage, Toast.LENGTH_SHORT).show()
}

private fun openRepositoryUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    val opened = runCatching {
        context.startActivity(intent)
    }.isSuccess
    if (!opened) {
        copyInfoToClipboard(
            context = context,
            label = context.getString(R.string.settings_info_label_repository),
            value = url,
            confirmationMessage = context.getString(R.string.settings_info_browser_fallback)
        )
    }
}

private fun openContactEmail(context: Context, email: String) {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email")).apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    val opened = runCatching {
        context.startActivity(intent)
    }.isSuccess
    if (!opened) {
        copyInfoToClipboard(
            context = context,
            label = context.getString(R.string.settings_info_label_email),
            value = email,
            confirmationMessage = context.getString(R.string.settings_info_email_fallback)
        )
    }
}

@Composable
internal fun SettingsInfoSection(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = ronovaPalette
    val versionName = remember(context) { resolveAppVersionName(context) }

    val sectionTitle = stringResource(R.string.settings_info_section_title)
    val headerTitle = stringResource(R.string.settings_info_header_title)
    val appNameLabel = stringResource(R.string.settings_info_label_app_name)
    val appNameValue = stringResource(R.string.settings_info_app_name_value)
    val versionLabel = stringResource(R.string.settings_info_label_version)
    val editionLabel = stringResource(R.string.settings_info_label_edition)
    val editionValue = stringResource(R.string.settings_info_edition_value)
    val developerLabel = stringResource(R.string.settings_info_label_developer)
    val developerValue = stringResource(R.string.settings_info_developer_value)
    val githubAccountLabel = stringResource(R.string.settings_info_label_github_account)
    val githubAccountValue = stringResource(R.string.settings_info_github_account_value)
    val repositoryLabel = stringResource(R.string.settings_info_label_repository)
    val repositoryUrl = stringResource(R.string.settings_info_repository_url)
    val emailLabel = stringResource(R.string.settings_info_label_email)
    val emailValue = stringResource(R.string.settings_info_email_value)
    val licenseLabel = stringResource(R.string.settings_info_label_license)
    val licenseValue = stringResource(R.string.settings_info_license_value)

    val openRepoCd = stringResource(R.string.settings_info_open_repo_cd)
    val sendEmailCd = stringResource(R.string.settings_info_send_email_cd)
    val copyEmailCd = stringResource(R.string.settings_info_copy_email_cd)
    val copiedEmailMsg = stringResource(R.string.settings_info_copied_email)
    val copiedRepoMsg = stringResource(R.string.settings_info_copied_repo)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_info_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = sectionTitle,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = palette.textMuted,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
        )

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_info_card"),
            shape = RoundedCornerShape(16.dp),
            color = palette.surfaceCard,
            border = BorderStroke(1.dp, palette.borderSubtle)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header with subtle crimson accent badge and dynamic version pill
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.accent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.32f))
                    ) {
                        Text(
                            text = "v$versionName",
                            style = RonovaMonospaceStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = palette.accentFlare,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("settings_info_version_badge")
                        )
                    }
                }

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Smartphone,
                    iconTint = palette.accentFlare,
                    label = appNameLabel,
                    value = appNameValue,
                    testTag = "settings_info_app_name_row"
                )

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Tag,
                    iconTint = palette.textMuted,
                    label = versionLabel,
                    value = versionName,
                    useMonospace = true,
                    testTag = "settings_info_version_row"
                )

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Info,
                    iconTint = palette.textMuted,
                    label = editionLabel,
                    value = editionValue,
                    testTag = "settings_info_edition_row"
                )

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Person,
                    iconTint = palette.textMuted,
                    label = developerLabel,
                    value = developerValue,
                    testTag = "settings_info_developer_row"
                )

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Code,
                    iconTint = palette.textMuted,
                    label = githubAccountLabel,
                    value = githubAccountValue,
                    useMonospace = true,
                    testTag = "settings_info_github_account_row"
                )

                InfoRowDivider()

                InfoInteractiveRow(
                    icon = Icons.Default.Link,
                    iconTint = palette.accentFlare,
                    label = repositoryLabel,
                    value = repositoryUrl,
                    valueColor = palette.accentFlare,
                    actionDescription = openRepoCd,
                    testTag = "settings_info_repo_row",
                    onClick = { openRepositoryUrl(context, repositoryUrl) },
                    onLongClick = {
                        copyInfoToClipboard(
                            context = context,
                            label = repositoryLabel,
                            value = repositoryUrl,
                            confirmationMessage = copiedRepoMsg
                        )
                    },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier
                                .padding(end = 15.dp)
                                .size(18.dp)
                        )
                    }
                )

                InfoRowDivider()

                InfoInteractiveRow(
                    icon = Icons.Default.Email,
                    iconTint = palette.accentFlare,
                    label = emailLabel,
                    value = emailValue,
                    actionDescription = sendEmailCd,
                    testTag = "settings_info_email_row",
                    onClick = { openContactEmail(context, emailValue) },
                    onLongClick = {
                        copyInfoToClipboard(
                            context = context,
                            label = emailLabel,
                            value = emailValue,
                            confirmationMessage = copiedEmailMsg
                        )
                    },
                    trailingContent = {
                        IconButton(
                            onClick = {
                                copyInfoToClipboard(
                                    context = context,
                                    label = emailLabel,
                                    value = emailValue,
                                    confirmationMessage = copiedEmailMsg
                                )
                            },
                            modifier = Modifier.testTag("settings_info_copy_email_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = copyEmailCd,
                                tint = palette.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                )

                InfoRowDivider()

                InfoDetailRow(
                    icon = Icons.Default.Gavel,
                    iconTint = palette.textMuted,
                    label = licenseLabel,
                    value = licenseValue,
                    testTag = "settings_info_license_row"
                )

                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun InfoRowDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = ronovaPalette.borderSubtle,
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

@Composable
private fun InfoDetailRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    useMonospace: Boolean = false,
    testTag: String
) {
    val palette = ronovaPalette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
            Text(
                text = value,
                style = if (useMonospace) {
                    RonovaMonospaceStyle.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 18.sp
                    )
                } else {
                    MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Medium,
                        lineHeight = 19.sp
                    )
                },
                color = palette.textPrimary
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InfoInteractiveRow(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    value: String,
    valueColor: Color = ronovaPalette.textPrimary,
    actionDescription: String,
    testTag: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    trailingContent: @Composable () -> Unit
) {
    val palette = ronovaPalette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .semantics { contentDescription = actionDescription }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    lineHeight = 19.sp
                ),
                color = valueColor
            )
        }
        trailingContent()
    }
}

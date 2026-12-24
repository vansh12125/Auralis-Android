package com.aeri.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun AboutScreen(
    autoUpdate: Boolean,
    updateStatus: String,
    checking: Boolean,
    downloading: Boolean,
    availableUpdate: ReleaseInfo?,
    onAutoUpdateChange: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit
) {
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "Unknown"
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        MochySettingsCardRow(
            icon = Icons.Default.Description,
            title = "README",
            subtitle = "Features, installation, credits and project details",
            onClick = { openAboutUrl(context, "https://github.com/vansh12125/Auralis-Android#readme") }
        )
        MochySettingsCardRow(
            icon = Icons.Default.NewReleases,
            title = "Latest release",
            subtitle = "Changelog and all available versions",
            onClick = { openAboutUrl(context, "https://github.com/vansh12125/Auralis-Android/releases/latest") }
        )
        Surface(
            color = MochyColors.Card,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, MochyColors.Hairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onAutoUpdateChange(!autoUpdate) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MochyColors.IconBadge),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.SystemUpdate,
                            null,
                            modifier = Modifier.size(22.dp),
                            tint = Color.White
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Auto update",
                            style = MaterialTheme.typography.titleMedium,
                            color = MochyColors.TextPrimary
                        )
                        Text(
                            "Check GitHub for new versions automatically",
                            style = MaterialTheme.typography.bodySmall,
                            color = MochyColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = autoUpdate,
                        onCheckedChange = onAutoUpdateChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0E0E10),
                            checkedTrackColor = Color.White,
                            uncheckedThumbColor = MochyColors.TextSecondary,
                            uncheckedTrackColor = MochyColors.PillActive,
                            uncheckedBorderColor = Color.Transparent
                        )
                    )
                }
                Text(
                    updateStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MochyColors.TextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onCheckUpdates,
                        enabled = !checking && !downloading,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MochyColors.Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        if (checking) {
                            CircularProgressIndicator(
                                Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(7.dp))
                        Text("Check now")
                    }
                    if (availableUpdate != null) {
                        Button(
                            onClick = onInstallUpdate,
                            enabled = !downloading,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF0E0E10)
                            )
                        ) {
                            if (downloading) {
                                CircularProgressIndicator(
                                    Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF0E0E10)
                                )
                            } else {
                                Icon(Icons.Default.Download, null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(7.dp))
                            Text("Download & install")
                        }
                    }
                }
            }
        }
        MochySettingsCardRow(
            icon = Icons.Default.Info,
            title = "Version",
            subtitle = versionName,
            onClick = {}
        )
        Spacer(Modifier.height(20.dp))
    }
}

private fun openAboutUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

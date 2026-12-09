package com.tamimarafat.ferngeist.feature.chat.ui.message

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Help
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.agentclientprotocol.model.ToolKind

internal fun toolKindIcon(kind: ToolKind?): ImageVector =
    when (kind) {
        ToolKind.READ -> Icons.Rounded.Search
        ToolKind.EDIT -> Icons.Rounded.Edit
        ToolKind.DELETE -> Icons.Rounded.Delete
        ToolKind.MOVE -> Icons.AutoMirrored.Rounded.ArrowForward
        ToolKind.SEARCH -> Icons.Rounded.Search
        ToolKind.EXECUTE -> Icons.Rounded.PlayArrow
        ToolKind.THINK -> Icons.Rounded.Refresh
        ToolKind.FETCH -> Icons.Rounded.CloudDownload
        ToolKind.SWITCH_MODE -> Icons.Rounded.Settings
        ToolKind.OTHER -> Icons.Rounded.Build
        null -> Icons.AutoMirrored.Rounded.Help
    }

package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.RemoteProject
import com.molagpt.app.core.render.ToolChip

/** 新对话在电脑的哪个项目里运行；首条消息发出后不能再改。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoteProjectControl(
    projects: List<RemoteProject>,
    selected: RemoteProject?,
    enabled: Boolean,
    onSelect: (projectId: String?) -> Unit,
    compact: Boolean = true,
) {
    var showSheet by remember { mutableStateOf(false) }
    if (!compact) {
        TextButton(
            onClick = { showSheet = true },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(selected?.name ?: "无项目", modifier = Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "切换项目")
        }
    } else ToolChip(
        label = selected?.name ?: "选择项目",
        limitLabel = true,
        checked = selected != null,
        enabled = enabled,
        onClick = { showSheet = true },
        leadingIcon = Icons.Outlined.FolderOpen,
        trailingIcon = Icons.Filled.ArrowDropDown,
        role = Role.Button,
    )
    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            contentWindowInsets = { WindowInsets(0) },
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            ) {
                Text(
                    "项目",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                (listOf(null) + projects).forEach { project ->
                    val current = project?.id == selected?.id
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected = current,
                            role = Role.RadioButton,
                            onClick = {
                                showSheet = false
                                onSelect(project?.id)
                            },
                        ).padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            project?.name ?: "不使用项目",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        project?.source?.let {
                            Spacer(Modifier.width(12.dp))
                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                        RadioButton(selected = current, onClick = null)
                    }
                }
            }
        }
    }
}

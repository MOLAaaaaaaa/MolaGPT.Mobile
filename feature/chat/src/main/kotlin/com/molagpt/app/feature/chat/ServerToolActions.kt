package com.molagpt.app.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.layout.LayoutCoordinates
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.model.ToolStatus
import com.molagpt.app.core.network.ServerToolApi

internal class ServerToolActions(
    val retry: suspend (String) -> MessageFragment.ToolCall,
    val download: (ticket: String, filename: String) -> Unit,
    val prepareSlides: () -> Unit = {},
    val openSlides: ((id: String, rowKey: String) -> Unit)? = null,
    val slidesCardCoordinates: MutableMap<String, LayoutCoordinates> = HashMap(),
    val shareSlides: ((id: String, title: String?, revision: Int?) -> Unit)? = null,
    val saveSlides: ((id: String, title: String?, revision: Int?) -> Unit)? = null,
) {
    val results = mutableStateMapOf<String, MessageFragment.ToolCall>()
    var slidesSummaries by mutableStateOf<Map<String, SlidesPresentationSummary>>(emptyMap())
    var exportingSlidesId by mutableStateOf<String?>(null)
    var exportProgressLabel by mutableStateOf<String?>(null)
}

internal val LocalServerToolActions = staticCompositionLocalOf<ServerToolActions?> { null }

internal fun MessageFragment.ToolCall.openableSlidesId() = serverTool?.slidesId?.takeIf {
    status == ToolStatus.SUCCESS && (name == "slides_create" || name == "slides_edit" || name == "slides_import") &&
        ServerToolApi.isPresentationId(it)
}

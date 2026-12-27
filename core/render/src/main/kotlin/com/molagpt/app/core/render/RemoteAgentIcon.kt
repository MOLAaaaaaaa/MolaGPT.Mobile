package com.molagpt.app.core.render

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

fun remoteAgentIcon(name: String?): Int? = when (name?.substringBefore(" · ")) {
    "Codex" -> R.drawable.agent_codex
    "Claude Code" -> R.drawable.agent_claude
    else -> null
}

@Composable
fun RemoteAgentIcon(name: String?, modifier: Modifier = Modifier) {
    val icon = remoteAgentIcon(name) ?: return
    Image(painterResource(icon), null, modifier)
}

package com.omahelfer.app.core

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.RestaurantMenu
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

object ToolIds {
    const val ADD_CONTACT = "add_contact"
    const val WHATSAPP_NEW_CONTACT = "whatsapp_new_contact"
    const val ASK_AI = "ask_ai"
    const val SCAN_RECIPE = "scan_recipe"
    const val SCAN_HANDWRITING = "scan_handwriting"
    const val MAGNIFIER = "magnifier"
    const val NAVIGATE_HOME = "navigate_home"
}

data class OmaToolDefinition(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val backgroundColor: Color,
    val contentColor: Color,
    val defaultEnabled: Boolean = true
)

/**
 * Zentrale Modul-Liste für den Startbildschirm.
 *
 * Um später ein neues Werkzeug hinzuzufügen:
 * 1. Neue ID in ToolIds eintragen
 * 2. Neuen Eintrag in allTools ergänzen
 * 3. Passenden Screen unter ui/tools/ erstellen und in MainActivity.kt verknüpfen
 */
object ToolRegistry {
    val allTools: List<OmaToolDefinition> = listOf(
        OmaToolDefinition(
            id = ToolIds.ADD_CONTACT,
            title = "Neuer Kontakt",
            icon = Icons.Rounded.PersonAdd,
            backgroundColor = Color(0xFF1E5F5C),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.WHATSAPP_NEW_CONTACT,
            title = "WhatsApp schreiben",
            icon = Icons.Rounded.Sms,
            backgroundColor = Color(0xFF166F3B),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.ASK_AI,
            title = "Frag die KI",
            icon = Icons.Rounded.QuestionAnswer,
            backgroundColor = Color(0xFF0E6BA8),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.SCAN_RECIPE,
            title = "Rezept fotografieren",
            icon = Icons.Rounded.RestaurantMenu,
            backgroundColor = Color(0xFFB3541E),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.SCAN_HANDWRITING,
            title = "Handschrift fotografieren",
            icon = Icons.Rounded.EditNote,
            backgroundColor = Color(0xFF25537A),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.MAGNIFIER,
            title = "Lupe",
            icon = Icons.Rounded.ZoomIn,
            backgroundColor = Color(0xFF5B3E7A),
            contentColor = Color.White,
            defaultEnabled = true
        ),
        OmaToolDefinition(
            id = ToolIds.NAVIGATE_HOME,
            title = "Nach Hause",
            icon = Icons.Rounded.Home,
            backgroundColor = Color(0xFF8A5A14),
            contentColor = Color.White,
            defaultEnabled = true
        )
    )

    fun defaultTitleFor(toolId: String): String {
        return allTools.firstOrNull { it.id == toolId }?.title ?: toolId
    }

    fun orderedAllTools(settings: AppSettings): List<OmaToolDefinition> {
        val byId = allTools.associateBy { it.id }
        val savedOrder = settings.toolOrder
        val orderedIds = LinkedHashSet<String>()
        savedOrder.forEach { id ->
            if (byId.containsKey(id)) orderedIds.add(id)
        }
        allTools.forEach { tool -> orderedIds.add(tool.id) }

        return orderedIds.mapNotNull { id ->
            val base = byId[id] ?: return@mapNotNull null
            base.copy(title = settings.getToolTitle(base.id, base.title))
        }
    }

    fun enabledTools(settings: AppSettings): List<OmaToolDefinition> {
        return orderedAllTools(settings).filter { settings.isToolEnabled(it.id, it.defaultEnabled) }
    }
}

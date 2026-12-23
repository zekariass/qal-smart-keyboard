package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import com.qalsmartkeyboard.ime.R

/** The short name of a tool (tile label, shortcut and TalkBack name), in the UI language (ADR 0032). */
fun toolLabel(c: Context, tool: Tool): String = c.getString(
    when (tool) {
        Tool.TRANSLATE -> R.string.ai_translate
        Tool.AI -> R.string.top_bar_ai_open
        Tool.CLIPBOARD -> R.string.tool_clipboard
        Tool.EMOJI -> R.string.key_emoji_description
        Tool.VOICE -> R.string.voice_mic
        Tool.ASK_AI -> R.string.tool_ask_ai
        Tool.EMAIL -> R.string.tool_email
        Tool.WORD_ART -> R.string.wordart_tab
        Tool.WRITING_MODE -> R.string.tool_writing_mode
        Tool.LAYOUT -> R.string.tool_layout
        Tool.CALCULATOR -> R.string.tool_calculator
        Tool.UNIT_CONVERTER -> R.string.tool_unit_converter
        Tool.CURRENCY -> R.string.tool_currency
        Tool.CALENDAR -> R.string.tool_calendar
        Tool.QR -> R.string.tool_qr
        Tool.DRAW -> R.string.tool_draw
        Tool.STICKERS -> R.string.tool_stickers
        Tool.LANGUAGES -> R.string.tool_languages
        Tool.THEME -> R.string.tool_theme
        Tool.PASSWORD_MANAGER -> R.string.tool_password_manager
        Tool.SETTINGS -> R.string.tool_settings
    },
)

/** The header of a Tools hub group (U1.3), in the UI language. The view draws it in capitals where the script has them. */
fun groupLabel(c: Context, group: ToolGroup): String = c.getString(
    when (group) {
        ToolGroup.WRITE -> R.string.tool_group_write
        ToolGroup.INSERT -> R.string.tool_group_insert
        ToolGroup.UTILITIES -> R.string.tool_group_utilities
        ToolGroup.KEYBOARD -> R.string.tool_group_keyboard
    },
)

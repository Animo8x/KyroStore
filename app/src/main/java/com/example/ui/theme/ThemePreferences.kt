package com.example.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ThemePreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _themeOption = MutableStateFlow(
        AppThemeOption.fromRaw(prefs.getString(KEY_THEME_OPTION, AppThemeOption.SYSTEM.name))
    )
    val themeOption: StateFlow<AppThemeOption> = _themeOption.asStateFlow()

    fun setTheme(option: AppThemeOption) {
        prefs.edit().putString(KEY_THEME_OPTION, option.name).apply()
        _themeOption.value = option
    }

    private companion object {
        const val PREFS_NAME = "kyrostore_theme_prefs"
        const val KEY_THEME_OPTION = "selected_theme"
    }
}

package com.example.util

import android.content.Context
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object FormatUtils {

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val unit = 1024
        if (bytes < unit) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(unit.toDouble())).toInt().coerceAtMost(3)
        val prefix = "KMGTPE"[exp - 1]
        val value = bytes / unit.toDouble().pow(exp.toDouble())
        return String.format(Locale.US, "%.1f %sB", value, prefix)
    }

    fun formatCompactCount(count: Long): String {
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
            count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0)
            else -> NumberFormat.getIntegerInstance().format(count)
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds < 0L) return "—"
        val mins = seconds / 60L
        val secs = seconds % 60L
        return if (mins >= 60L) {
            val hrs = mins / 60L
            val remMins = mins % 60L
            "${hrs}h ${remMins}m"
        } else if (mins > 0L) {
            "${mins}m ${secs}s"
        } else {
            "${secs}s"
        }
    }

    fun formatDate(date: Date?): String {
        if (date == null) return "—"
        return DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(date)
    }

    fun isRtlLocale(context: Context): Boolean =
        context.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
}

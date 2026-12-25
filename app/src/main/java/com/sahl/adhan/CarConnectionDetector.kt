package com.sahl.adhan

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri

/**
 * Pure-platform Android Auto / car-mode detector with zero third-party dependencies.
 */
object CarConnectionDetector {
    private val CAR_CONNECTION_URI: Uri = Uri.parse("content://androidx.car.app.connection")
    internal const val CAR_CONNECTION_STATE_COLUMN = "CarConnectionState"
    internal const val CONNECTION_TYPE_NOT_CONNECTED = 0

    internal fun isCarUiMode(modeType: Int): Boolean =
        modeType == Configuration.UI_MODE_TYPE_CAR

    internal fun isConnectedState(state: Int?): Boolean =
        state != null && state != CONNECTION_TYPE_NOT_CONNECTED

    /**
     * Returns true when the device is in car UI mode OR Android Auto's standard
     * connection provider reports a non-zero connection state.
     * Any provider/security error safely falls back to false.
     */
    fun isCarConnected(context: Context): Boolean {
        val uiModeType = try {
            context.getSystemService(UiModeManager::class.java)?.currentModeType
                ?: Configuration.UI_MODE_TYPE_NORMAL
        } catch (_: Throwable) {
            Configuration.UI_MODE_TYPE_NORMAL
        }
        if (isCarUiMode(uiModeType)) return true
        return isConnectedState(queryCarConnectionState(context))
    }

    internal fun queryCarConnectionState(context: Context): Int? = try {
        context.contentResolver.query(
            CAR_CONNECTION_URI,
            arrayOf(CAR_CONNECTION_STATE_COLUMN),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val idx = cursor.getColumnIndex(CAR_CONNECTION_STATE_COLUMN)
            val col = if (idx >= 0) idx else 0
            if (cursor.isNull(col)) null else cursor.getInt(col)
        }
    } catch (_: Throwable) {
        null
    }
}

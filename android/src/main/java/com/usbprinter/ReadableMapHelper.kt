package com.usbprinter

import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType

/**
 * Extensões seguras para leitura de campos opcionais em ReadableMap.
 * No React Native, `hasKey(k)` retorna `true` mesmo quando o valor é `null`/`undefined`,
 * causando UnexpectedNativeTypeException ou NullPointerException em getInt/getDouble/getBoolean.
 */
internal fun ReadableMap.optString(key: String): String? {
    if (!hasKey(key) || isNull(key)) return null
    return when (getType(key)) {
        ReadableType.String -> getString(key)
        ReadableType.Number -> getDouble(key).toString()
        ReadableType.Boolean -> getBoolean(key).toString()
        else -> null
    }
}

internal fun ReadableMap.optDouble(key: String): Double? {
    if (!hasKey(key) || isNull(key)) return null
    return when (getType(key)) {
        ReadableType.Number -> getDouble(key)
        ReadableType.String -> getString(key)?.toDoubleOrNull()
        else -> null
    }
}

internal fun ReadableMap.optInt(key: String): Int? {
    return optDouble(key)?.toInt()
}

internal fun ReadableMap.optBoolean(key: String): Boolean? {
    if (!hasKey(key) || isNull(key)) return null
    return when (getType(key)) {
        ReadableType.Boolean -> getBoolean(key)
        else -> null
    }
}

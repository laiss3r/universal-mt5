package com.universalmt5.app.data.remote

import kotlinx.serialization.json.Json

/** Shared JSON configuration: tolerant to new backend fields and absent nullable keys. */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
    isLenient = true
}

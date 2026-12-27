package com.darley.threewaychess

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Owns only the pass-and-play save. */
internal class OfflineSave(private val data: DataStore<Preferences>, private val rules: OfflineRules) {
    private val positionKey = stringPreferencesKey("local-pass-and-play-v1")
    suspend fun load(): OfflinePosition? = data.data.first()[positionKey]?.let { raw ->
        Json.decodeFromString<OfflinePosition>(raw).also { check(rules.valid(it)) }
    }
    suspend fun store(position: OfflinePosition) {
        check(rules.valid(position))
        val raw = Json.encodeToString(position)
        data.edit { it[positionKey] = raw }
    }
}

package com.kopyolmao.clumsy.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val DEFAULT_CLIENT_LOSS = 10
private const val DEFAULT_SERVER_LOSS = 10
private const val DEFAULT_RESUME_DELAY = 10f

enum class EffectMode {
    DROP,
    LAG,
    THROTTLE,
    REORDER,
    DUPLICATE,
    TAMPER,
}

data class ClumsyProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Config",
    val mode: EffectMode = EffectMode.DROP,
    val clientLossPercent: Int = DEFAULT_CLIENT_LOSS,
    val serverLossPercent: Int = DEFAULT_SERVER_LOSS,
    val resumeDelaySeconds: Float = DEFAULT_RESUME_DELAY,
    val deleteClientAfterTimer: Boolean = false,
    val showInOverlay: Boolean = true,
    val clientLagMs: Int = 200,
    val serverLagMs: Int = 200,
    val throttleKbps: Int = 128,
    val reorderPercent: Int = 10,
    val duplicatePercent: Int = 10,
    val tamperPercent: Int = 10,
) {
    companion object {
        const val MAX_RESUME_DELAY = 300f
        const val MIN_RESUME_DELAY = 0.1f
        const val MIN_LAG_MS = 0
        const val MAX_LAG_MS = 2_000
        const val MIN_THROTTLE_KBPS = 8
        const val MAX_THROTTLE_KBPS = 8_192
    }
}

data class ClumsyConfigs(
    val profiles: List<ClumsyProfile>,
    val activeId: String,
) {
    val active: ClumsyProfile
        get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()
}

/** Named profiles plus the selected one, persisted as JSON in SharedPreferences. */
object ClumsySettings {

    const val MAX_PROFILES = 5

    private const val PREFS = "clumsy_settings"
    private const val KEY_STATE = "configs_json"
    private const val KEY_LEGACY_CLIENT = "client_loss"
    private const val KEY_LEGACY_SERVER = "server_loss"
    private const val KEY_LEGACY_DELAY = "resume_delay"

    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(
        ClumsyConfigs(
            profiles = listOf(ClumsyProfile(name = "Default")),
            activeId = "",
        ).let { it.copy(activeId = it.profiles.first().id) },
    )
    val state: StateFlow<ClumsyConfigs> = _state.asStateFlow()

    val activeProfile: ClumsyProfile get() = _state.value.active

    fun init(context: Context) {
        if (prefs != null) return
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = stored
        val loaded = stored.getString(KEY_STATE, null)?.let { runCatching { parse(it) }.getOrNull() }
            ?: migrateLegacy(stored)
        _state.value = loaded
        persist()
    }

    fun addProfile(name: String? = null) {
        val current = _state.value
        if (current.profiles.size >= MAX_PROFILES) return
        val base = name?.trim().takeUnless { it.isNullOrEmpty() } ?: "Config ${current.profiles.size + 1}"
        val created = ClumsyProfile(
            name = uniqueName(base, current.profiles),
            mode = current.active.mode,
            clientLossPercent = current.active.clientLossPercent,
            serverLossPercent = current.active.serverLossPercent,
            resumeDelaySeconds = current.active.resumeDelaySeconds,
            deleteClientAfterTimer = current.active.deleteClientAfterTimer,
            showInOverlay = true,
            clientLagMs = current.active.clientLagMs,
            serverLagMs = current.active.serverLagMs,
            throttleKbps = current.active.throttleKbps,
            reorderPercent = current.active.reorderPercent,
            duplicatePercent = current.active.duplicatePercent,
            tamperPercent = current.active.tamperPercent,
        )
        update(current.copy(profiles = current.profiles + created, activeId = created.id))
    }

    fun selectProfile(id: String) {
        val current = _state.value
        if (current.profiles.none { it.id == id }) return
        update(current.copy(activeId = id))
    }

    fun renameProfile(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val current = _state.value
        val unique = uniqueName(trimmed, current.profiles, exceptId = id)
        update(
            current.copy(
                profiles = current.profiles.map {
                    if (it.id == id) it.copy(name = unique) else it
                },
            ),
        )
    }

    fun deleteProfile(id: String) {
        val current = _state.value
        if (current.profiles.size <= 1) return
        val remaining = current.profiles.filterNot { it.id == id }
        val activeId = if (current.activeId == id) remaining.first().id else current.activeId
        update(ClumsyConfigs(remaining, activeId))
    }

    fun updateActive(transform: (ClumsyProfile) -> ClumsyProfile) {
        val current = _state.value
        val updated = transform(current.active).let {
            it.copy(
                clientLossPercent = it.clientLossPercent.coerceIn(0, 100),
                serverLossPercent = it.serverLossPercent.coerceIn(0, 100),
                resumeDelaySeconds = it.resumeDelaySeconds.coerceIn(
                    ClumsyProfile.MIN_RESUME_DELAY,
                    ClumsyProfile.MAX_RESUME_DELAY,
                ),
                clientLagMs = it.clientLagMs.coerceIn(
                    ClumsyProfile.MIN_LAG_MS,
                    ClumsyProfile.MAX_LAG_MS,
                ),
                serverLagMs = it.serverLagMs.coerceIn(
                    ClumsyProfile.MIN_LAG_MS,
                    ClumsyProfile.MAX_LAG_MS,
                ),
                throttleKbps = it.throttleKbps.coerceIn(
                    ClumsyProfile.MIN_THROTTLE_KBPS,
                    ClumsyProfile.MAX_THROTTLE_KBPS,
                ),
                reorderPercent = it.reorderPercent.coerceIn(0, 100),
                duplicatePercent = it.duplicatePercent.coerceIn(0, 100),
                tamperPercent = it.tamperPercent.coerceIn(0, 100),
            )
        }
        update(
            current.copy(
                profiles = current.profiles.map {
                    if (it.id == current.active.id) updated else it
                },
            ),
        )
    }

    fun exportJson(): String {
        val current = _state.value
        val array = JSONArray()
        current.profiles.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("mode", profile.mode.name)
                    .put("clientLossPercent", profile.clientLossPercent)
                    .put("serverLossPercent", profile.serverLossPercent)
                    .put("resumeDelaySeconds", profile.resumeDelaySeconds.toDouble())
                    .put("deleteClientAfterTimer", profile.deleteClientAfterTimer)
                    .put("showInOverlay", profile.showInOverlay)
                    .put("clientLagMs", profile.clientLagMs)
                    .put("serverLagMs", profile.serverLagMs)
                    .put("throttleKbps", profile.throttleKbps)
                    .put("reorderPercent", profile.reorderPercent)
                    .put("duplicatePercent", profile.duplicatePercent)
                    .put("tamperPercent", profile.tamperPercent),
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("activeId", current.activeId)
            .put("profiles", array)
            .toString(2)
    }

    fun importJson(text: String): Result<Int> = runCatching {
        val parsed = parse(text)
        update(parsed)
        parsed.profiles.size
    }

    private fun update(next: ClumsyConfigs) {
        _state.value = next
        persist()
    }

    private fun persist() {
        prefs?.edit()?.putString(KEY_STATE, exportJson())?.apply()
    }

    private fun parse(text: String): ClumsyConfigs {
        val root = JSONObject(text)
        val array = root.optJSONArray("profiles") ?: error("Missing profiles")
        if (array.length() == 0) error("No profiles")
        val profiles = mutableListOf<ClumsyProfile>()
        val ids = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            if (profiles.size >= MAX_PROFILES) break
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() && ids.add(it) }
                ?: UUID.randomUUID().toString().also { ids.add(it) }
            profiles += ClumsyProfile(
                id = id,
                name = item.optString("name").trim().ifEmpty { "Config ${profiles.size + 1}" },
                mode = runCatching {
                    EffectMode.valueOf(item.optString("mode", EffectMode.DROP.name))
                }.getOrDefault(EffectMode.DROP),
                clientLossPercent = item.optInt("clientLossPercent", DEFAULT_CLIENT_LOSS).coerceIn(0, 100),
                serverLossPercent = item.optInt("serverLossPercent", DEFAULT_SERVER_LOSS).coerceIn(0, 100),
                resumeDelaySeconds = item.optDouble("resumeDelaySeconds", DEFAULT_RESUME_DELAY.toDouble())
                    .toFloat()
                    .coerceIn(ClumsyProfile.MIN_RESUME_DELAY, ClumsyProfile.MAX_RESUME_DELAY),
                deleteClientAfterTimer = item.optBoolean("deleteClientAfterTimer", false),
                showInOverlay = item.optBoolean("showInOverlay", true),
                clientLagMs = item.optInt("clientLagMs", item.optInt("lagMs", 200))
                    .coerceIn(ClumsyProfile.MIN_LAG_MS, ClumsyProfile.MAX_LAG_MS),
                serverLagMs = item.optInt("serverLagMs", item.optInt("lagMs", 200))
                    .coerceIn(ClumsyProfile.MIN_LAG_MS, ClumsyProfile.MAX_LAG_MS),
                throttleKbps = item.optInt("throttleKbps", 128).coerceIn(
                    ClumsyProfile.MIN_THROTTLE_KBPS,
                    ClumsyProfile.MAX_THROTTLE_KBPS,
                ),
                reorderPercent = item.optInt("reorderPercent", 10).coerceIn(0, 100),
                duplicatePercent = item.optInt("duplicatePercent", 10).coerceIn(0, 100),
                tamperPercent = item.optInt("tamperPercent", 10).coerceIn(0, 100),
            )
        }
        if (profiles.isEmpty()) error("No valid profiles")
        if (profiles.none { it.showInOverlay }) {
            profiles[0] = profiles[0].copy(showInOverlay = true)
        }
        val requested = root.optString("activeId")
        val activeId = profiles.firstOrNull { it.id == requested }?.id ?: profiles.first().id
        return ClumsyConfigs(profiles, activeId)
    }

    private fun migrateLegacy(stored: SharedPreferences): ClumsyConfigs {
        val client = stored.getInt(KEY_LEGACY_CLIENT, DEFAULT_CLIENT_LOSS)
        val server = stored.getInt(KEY_LEGACY_SERVER, DEFAULT_SERVER_LOSS)
        val delay = when (val value = stored.all[KEY_LEGACY_DELAY]) {
            is Float -> value
            is Int -> value.toFloat()
            is Long -> value.toFloat()
            else -> DEFAULT_RESUME_DELAY
        }
        val profile = ClumsyProfile(
            name = "Default",
            clientLossPercent = client.coerceIn(0, 100),
            serverLossPercent = server.coerceIn(0, 100),
            resumeDelaySeconds = delay.coerceIn(
                ClumsyProfile.MIN_RESUME_DELAY,
                ClumsyProfile.MAX_RESUME_DELAY,
            ),
        )
        return ClumsyConfigs(listOf(profile), profile.id)
    }

    private fun uniqueName(
        base: String,
        profiles: List<ClumsyProfile>,
        exceptId: String? = null,
    ): String {
        var candidate = base
        var suffix = 2
        while (profiles.any { it.id != exceptId && it.name.equals(candidate, ignoreCase = true) }) {
            candidate = "$base $suffix"
            suffix++
        }
        return candidate
    }
}

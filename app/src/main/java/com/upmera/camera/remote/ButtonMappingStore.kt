package com.upmera.camera.remote

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Button → action mappings, one set per earphone (keyed by its Bluetooth name),
 * persisted as JSON in SharedPreferences.
 */
class ButtonMappingStore(context: Context) {

    private val prefs = context.getSharedPreferences("button_mappings", Context.MODE_PRIVATE)

    private val _profiles = MutableStateFlow(load())

    /** Only customised profiles; anything missing uses [DEFAULT_MAPPING]. */
    val profiles: StateFlow<Map<String, Map<Trigger, CameraAction>>> = _profiles

    fun mappingFor(profile: String): Map<Trigger, CameraAction> =
        _profiles.value[profile] ?: DEFAULT_MAPPING

    fun set(profile: String, trigger: Trigger, action: CameraAction) =
        update(profile) { it + (trigger to action) }

    fun remove(profile: String, trigger: Trigger) = update(profile) { it - trigger }

    /** Drops the customisation so the profile goes back to the defaults. */
    fun reset(profile: String) {
        _profiles.value = _profiles.value - profile
        save()
    }

    private fun update(profile: String, change: (Map<Trigger, CameraAction>) -> Map<Trigger, CameraAction>) {
        _profiles.value = _profiles.value + (profile to change(mappingFor(profile)))
        save()
    }

    private fun load(): Map<String, Map<Trigger, CameraAction>> {
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            root.keys().asSequence().associateWith { profile ->
                val obj = root.getJSONObject(profile)
                obj.keys().asSequence().mapNotNull { id ->
                    val action = runCatching { CameraAction.valueOf(obj.getString(id)) }.getOrNull()
                    action?.let { Trigger(id) to it }
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    private fun save() {
        val root = JSONObject()
        _profiles.value.forEach { (profile, mapping) ->
            root.put(profile, JSONObject().apply { mapping.forEach { (t, a) -> put(t.id, a.name) } })
        }
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    private companion object {
        const val KEY = "profiles_v1"
    }
}

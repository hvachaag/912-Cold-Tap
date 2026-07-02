package com.corelink.sniffer.decode

import android.content.Context
import com.corelink.sniffer.model.Profile
import com.corelink.sniffer.model.RegisterDef
import kotlinx.serialization.json.Json

/** A loaded decode profile with a register-number index (Section 10.2). */
class CoreLinkProfile(val profile: Profile) {

    private val index: Map<Int, RegisterDef> = profile.registers.associateBy { it.register }

    val name: String get() = profile.profileName
    val version: String get() = profile.descriptionFile
    val application: String get() = profile.applicationProgram
    val noSensor: Int get() = profile.sentinels.noSensor
    val registers: List<RegisterDef> get() = profile.registers

    /** Look up the definition for a literal Modbus holding-register address. */
    fun lookup(register: Int): RegisterDef? = index[register]
}

/** Loads decode profiles from the bundled assets folder. */
object ProfileLoader {

    const val DEFAULT_ASSET = "corelink_5270551_profile.json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun fromAssets(context: Context, fileName: String = DEFAULT_ASSET): CoreLinkProfile {
        val text = context.assets.open(fileName).bufferedReader().use { it.readText() }
        return fromJson(text)
    }

    fun fromJson(text: String): CoreLinkProfile = CoreLinkProfile(json.decodeFromString(Profile.serializer(), text))
}

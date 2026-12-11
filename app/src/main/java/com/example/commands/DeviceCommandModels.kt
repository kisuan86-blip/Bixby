package com.example.commands

import com.example.data.local.BixbyLanguage

sealed interface DeviceCommand {
    val label: String
    val requiresConfirmation: Boolean

    data class OpenApp(
        val appQuery: String,
        val explicitPackage: String? = null,
        override val requiresConfirmation: Boolean = false
    ) : DeviceCommand {
        override val label: String = "Open $appQuery"
    }

    data class OpenSettings(
        val section: String = "main",
        override val requiresConfirmation: Boolean = true
    ) : DeviceCommand {
        override val label: String = if (section == "main") "Open Settings" else "Open $section Settings"
    }

    data class SetAlarm(
        val hour24: Int,
        val minute: Int,
        val message: String = "BIXBY Alarm",
        override val requiresConfirmation: Boolean = true
    ) : DeviceCommand {
        override val label: String = String.format("%02d:%02d — %s", hour24, minute, message)
    }

    data class SetTimer(
        val seconds: Int,
        val message: String = "BIXBY Timer",
        override val requiresConfirmation: Boolean = true
    ) : DeviceCommand {
        override val label: String = "${seconds}s Timer"
    }

    data class DialNumber(
        val phoneNumber: String,
        override val requiresConfirmation: Boolean = true
    ) : DeviceCommand {
        override val label: String = "Dial $phoneNumber"
    }

    data object TellTimeAndDate : DeviceCommand {
        override val label: String = "Current Time & Date"
        override val requiresConfirmation: Boolean = false
    }

    data object ListInstalledApps : DeviceCommand {
        override val label: String = "Installed Apps"
        override val requiresConfirmation: Boolean = false
    }
}

data class PendingDeviceAction(
    val command: DeviceCommand,
    val promptEnglish: String,
    val promptHindi: String
) {
    fun promptFor(language: BixbyLanguage): String =
        if (language == BixbyLanguage.HINDI) promptHindi else promptEnglish
}

data class CommandExecutionResult(
    val success: Boolean,
    val badge: String,
    val spokenMessage: String
)

data class InstalledAppEntry(
    val label: String,
    val packageName: String
)

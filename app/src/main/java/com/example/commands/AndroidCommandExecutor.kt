package com.example.commands

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import com.example.data.local.BixbyLanguage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AndroidCommandExecutor(private val context: Context) {

    fun getInstalledLauncherApps(): List<InstalledAppEntry> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isBlank() || pkg == context.packageName) return@mapNotNull null
                InstalledAppEntry(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * Fast-path parser for direct, unmistakable voice commands in English and Hindi
     * so common phone controls respond immediately without unnecessary latency.
     */
    fun tryMatchDirectCommand(rawText: String, language: BixbyLanguage): DeviceCommand? {
        val text = rawText.trim().lowercase()
        if (text.isBlank()) return null

        // Time and Date queries
        val timeKeywords = listOf(
            "what time is it", "current time", "tell me the time", "what's the time",
            "date and time", "time and date", "what is the date", "today's date",
            "समय क्या", "कितने बजे", "आज की तारीख", "टाइम क्या"
        )
        if (timeKeywords.any { text.contains(it) }) {
            return DeviceCommand.TellTimeAndDate
        }

        // Open Settings
        if (text == "open settings" || text == "settings" || text == "सेटिंग्स खोलो" ||
            text.contains("open wifi settings") || text.contains("open bluetooth settings") ||
            text.contains("open display settings") || text.contains("open battery settings")
        ) {
            val section = when {
                text.contains("wifi") || text.contains("wi-fi") -> "wifi"
                text.contains("bluetooth") -> "bluetooth"
                text.contains("display") -> "display"
                text.contains("battery") -> "battery"
                else -> "main"
            }
            return DeviceCommand.OpenSettings(section = section, requiresConfirmation = true)
        }

        // Direct well-known apps
        when {
            text == "open youtube" || text == "launch youtube" || text.contains("यूट्यूब खोलो") ->
                return DeviceCommand.OpenApp("YouTube", PKG_YOUTUBE, requiresConfirmation = false)

            text == "open whatsapp" || text == "launch whatsapp" || text.contains("व्हाट्सएप खोलो") ->
                return DeviceCommand.OpenApp("WhatsApp", PKG_WHATSAPP, requiresConfirmation = true)

            text == "open chrome" || text == "launch chrome" || text.contains("क्रोम खोलो") ->
                return DeviceCommand.OpenApp("Chrome", PKG_CHROME, requiresConfirmation = false)
        }

        // Generic "open <app>" / "launch <app>"
        val openPrefix = Regex("^(?:open|launch|start)\\s+([a-z0-9 ._-]{2,40})$")
        val match = openPrefix.find(text)
        if (match != null) {
            val target = match.groupValues[1].trim()
            if (target.isNotBlank() && !target.contains("for me") && target.split(" ").size <= 3) {
                val sensitive = isSensitiveAppName(target)
                return DeviceCommand.OpenApp(
                    appQuery = target.replaceFirstChar { it.uppercase() },
                    explicitPackage = knownPackageFor(target),
                    requiresConfirmation = sensitive
                )
            }
        }

        return null
    }

    fun buildConfirmationPrompt(command: DeviceCommand): PendingDeviceAction {
        return when (command) {
            is DeviceCommand.SetAlarm -> {
                val formatted = formatAlarmTime(command.hour24, command.minute)
                PendingDeviceAction(
                    command = command,
                    promptEnglish = "Should I set an alarm for $formatted (${command.message})?",
                    promptHindi = "क्या मैं $formatted बजे का अलार्म (${command.message}) सेट कर दूँ?"
                )
            }
            is DeviceCommand.SetTimer -> PendingDeviceAction(
                command = command,
                promptEnglish = "Should I start a ${command.seconds}-second timer?",
                promptHindi = "क्या मैं ${command.seconds} सेकंड का टाइमर शुरू करूँ?"
            )
            is DeviceCommand.OpenSettings -> PendingDeviceAction(
                command = command,
                promptEnglish = "Do you want me to open Android ${command.section.replaceFirstChar { it.uppercase() }} Settings?",
                promptHindi = "क्या मैं Android सेटिंग्स खोल दूँ?"
            )
            is DeviceCommand.DialNumber -> PendingDeviceAction(
                command = command,
                promptEnglish = "Should I open the dialer for ${command.phoneNumber}?",
                promptHindi = "क्या मैं ${command.phoneNumber} डायल करने के लिए फ़ोन ऐप खोलूँ?"
            )
            is DeviceCommand.OpenApp -> PendingDeviceAction(
                command = command,
                promptEnglish = "${command.appQuery} can access personal messages or calls. Do you want me to open ${command.appQuery}?",
                promptHindi = "क्या आप चाहते हैं कि मैं ${command.appQuery} खोलूँ?"
            )
            DeviceCommand.TellTimeAndDate, DeviceCommand.ListInstalledApps -> PendingDeviceAction(
                command = command,
                promptEnglish = "Confirm ${command.label}?",
                promptHindi = "क्या मैं ${command.label} चलाऊँ?"
            )
        }
    }

    fun execute(command: DeviceCommand, language: BixbyLanguage): CommandExecutionResult {
        return when (command) {
            is DeviceCommand.TellTimeAndDate -> executeTellTimeAndDate(language)
            is DeviceCommand.ListInstalledApps -> executeListApps(language)
            is DeviceCommand.OpenApp -> executeOpenApp(command, language)
            is DeviceCommand.OpenSettings -> executeOpenSettings(command, language)
            is DeviceCommand.SetAlarm -> executeSetAlarm(command, language)
            is DeviceCommand.SetTimer -> executeSetTimer(command, language)
            is DeviceCommand.DialNumber -> executeDialNumber(command, language)
        }
    }

    private fun executeTellTimeAndDate(language: BixbyLanguage): CommandExecutionResult {
        val now = Date()
        return if (language == BixbyLanguage.HINDI) {
            val hiLocale = Locale.forLanguageTag("hi-IN")
            val timeStr = SimpleDateFormat("h:mm a", hiLocale).format(now)
            val dateStr = SimpleDateFormat("EEEE, d MMMM yyyy", hiLocale).format(now)
            CommandExecutionResult(
                success = true,
                badge = "Time & Date",
                spokenMessage = "अभी समय $timeStr है और आज $dateStr है।"
            )
        } else {
            val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(now)
            val dateStr = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(now)
            CommandExecutionResult(
                success = true,
                badge = "Time & Date",
                spokenMessage = "It's $timeStr on $dateStr."
            )
        }
    }

    private fun executeListApps(language: BixbyLanguage): CommandExecutionResult {
        val apps = getInstalledLauncherApps()
        return if (apps.isEmpty()) {
            CommandExecutionResult(
                success = false,
                badge = "Apps",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "डिवाइस पर कोई लॉन्च करने योग्य ऐप नहीं मिला।"
                } else {
                    "No launchable apps were found on this device."
                }
            )
        } else {
            val preview = apps.take(10).joinToString(", ") { it.label }
            val extra = if (apps.size > 10) " (+${apps.size - 10} more)" else ""
            CommandExecutionResult(
                success = true,
                badge = "${apps.size} Apps",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "यहाँ कुछ इंस्टॉल किए गए ऐप्स हैं: $preview$extra"
                } else {
                    "Here are some installed apps I can open: $preview$extra."
                }
            )
        }
    }

    private fun executeOpenApp(command: DeviceCommand.OpenApp, language: BixbyLanguage): CommandExecutionResult {
        val pm = context.packageManager
        val targetPackage = command.explicitPackage ?: knownPackageFor(command.appQuery)
        var launchIntent: Intent? = null
        var resolvedName = command.appQuery

        if (!targetPackage.isNullOrBlank()) {
            launchIntent = pm.getLaunchIntentForPackage(targetPackage)
            if (launchIntent == null && targetPackage == PKG_WHATSAPP) {
                launchIntent = pm.getLaunchIntentForPackage(PKG_WHATSAPP_BUSINESS)
            }
        }

        if (launchIntent == null) {
            val installed = getInstalledLauncherApps()
            val query = command.appQuery.trim().lowercase()
            val match = installed.firstOrNull { it.label.lowercase() == query }
                ?: installed.firstOrNull { it.label.lowercase().contains(query) }
                ?: installed.firstOrNull { query.contains(it.label.lowercase()) }

            if (match != null) {
                launchIntent = pm.getLaunchIntentForPackage(match.packageName)
                resolvedName = match.label
            }
        }

        if (launchIntent != null) {
            return try {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                CommandExecutionResult(
                    success = true,
                    badge = "Opened $resolvedName",
                    spokenMessage = if (language == BixbyLanguage.HINDI) {
                        "$resolvedName खोल दिया है।"
                    } else {
                        "Opening $resolvedName."
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to launch $resolvedName", e)
                CommandExecutionResult(
                    success = false,
                    badge = "Launch Failed",
                    spokenMessage = "Unable to open $resolvedName: ${e.localizedMessage}"
                )
            }
        }

        // Web fallback for YouTube or Chrome if app isn't installed on emulator
        if (command.appQuery.equals("YouTube", ignoreCase = true)) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(webIntent)
                CommandExecutionResult(
                    success = true,
                    badge = "Opened YouTube Web",
                    spokenMessage = if (language == BixbyLanguage.HINDI) {
                        "YouTube ऐप नहीं मिला, इसलिए ब्राउज़र में YouTube खोल रहा हूँ।"
                    } else {
                        "YouTube app isn't installed, so I opened YouTube in your browser."
                    }
                )
            }.getOrElse {
                CommandExecutionResult(
                    success = false,
                    badge = "Not Installed",
                    spokenMessage = "YouTube is not installed on this device."
                )
            }
        }

        return CommandExecutionResult(
            success = false,
            badge = "App Not Found",
            spokenMessage = if (language == BixbyLanguage.HINDI) {
                "मुझे इस डिवाइस पर ${command.appQuery} ऐप नहीं मिला।"
            } else {
                "I couldn't find ${command.appQuery} installed on this device."
            }
        )
    }

    private fun executeOpenSettings(command: DeviceCommand.OpenSettings, language: BixbyLanguage): CommandExecutionResult {
        val action = when (command.section.lowercase()) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            CommandExecutionResult(
                success = true,
                badge = "Settings",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "सेटिंग्स खोल दी हैं।"
                } else {
                    "Opening Android Settings."
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open settings", e)
            CommandExecutionResult(
                success = false,
                badge = "Settings Error",
                spokenMessage = "Couldn't open Settings: ${e.localizedMessage}"
            )
        }
    }

    private fun executeSetAlarm(command: DeviceCommand.SetAlarm, language: BixbyLanguage): CommandExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, command.hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, command.minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, command.message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val formatted = formatAlarmTime(command.hour24, command.minute)
        return try {
            context.startActivity(intent)
            CommandExecutionResult(
                success = true,
                badge = "Alarm $formatted",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "$formatted बजे का अलार्म सेट कर दिया है।"
                } else {
                    "I've set your alarm for $formatted."
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "No Clock/Alarm handler found", e)
            CommandExecutionResult(
                success = false,
                badge = "No Clock App",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "इस डिवाइस पर अलार्म सेट करने के लिए कोई क्लॉक ऐप उपलब्ध नहीं है।"
                } else {
                    "No compatible Clock app is available on this device to set the alarm."
                }
            )
        }
    }

    private fun executeSetTimer(command: DeviceCommand.SetTimer, language: BixbyLanguage): CommandExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, command.seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, command.message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            CommandExecutionResult(
                success = true,
                badge = "Timer ${command.seconds}s",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "${command.seconds} सेकंड का टाइमर शुरू कर दिया है।"
                } else {
                    "Timer started for ${command.seconds} seconds."
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "No Clock/Timer handler found", e)
            CommandExecutionResult(
                success = false,
                badge = "No Clock App",
                spokenMessage = "No compatible Clock app is available to set a timer."
            )
        }
    }

    private fun executeDialNumber(command: DeviceCommand.DialNumber, language: BixbyLanguage): CommandExecutionResult {
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(command.phoneNumber)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            CommandExecutionResult(
                success = true,
                badge = "Dialer",
                spokenMessage = if (language == BixbyLanguage.HINDI) {
                    "${command.phoneNumber} के लिए डायलर खोल दिया है।"
                } else {
                    "Opening the dialer for ${command.phoneNumber}."
                }
            )
        } catch (e: Exception) {
            CommandExecutionResult(
                success = false,
                badge = "No Dialer",
                spokenMessage = "No Phone dialer app is available on this device."
            )
        }
    }

    companion object {
        private const val TAG = "AndroidCommandExecutor"
        const val PKG_YOUTUBE = "com.google.android.youtube"
        const val PKG_WHATSAPP = "com.whatsapp"
        const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
        const val PKG_CHROME = "com.android.chrome"

        fun knownPackageFor(query: String): String? {
            return when (query.trim().lowercase()) {
                "youtube", "यूट्यूब" -> PKG_YOUTUBE
                "whatsapp", "whats app", "व्हाट्सएप" -> PKG_WHATSAPP
                "chrome", "google chrome", "क्रोम" -> PKG_CHROME
                "gmail" -> "com.google.android.gm"
                "maps", "google maps" -> "com.google.android.apps.maps"
                else -> null
            }
        }

        fun isSensitiveAppName(query: String): Boolean {
            val q = query.trim().lowercase()
            return q in setOf(
                "whatsapp", "whats app", "व्हाट्सएप",
                "messages", "sms", "phone", "dialer",
                "gmail", "email", "banking", "pay", "gpay", "paytm", "phonepe"
            )
        }

        fun formatAlarmTime(hour24: Int, minute: Int): String {
            val h = hour24.coerceIn(0, 23)
            val m = minute.coerceIn(0, 59)
            val amPm = if (h < 12) "AM" else "PM"
            val h12 = when {
                h == 0 -> 12
                h > 12 -> h - 12
                else -> h
            }
            return String.format(Locale.US, "%d:%02d %s", h12, m, amPm)
        }
    }
}

package ru.zhorik.app.device

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.provider.Settings

/** [leavesApp] = true, если на экране открылось что-то другое. */
data class PhoneReply(val text: String, val leavesApp: Boolean = false)

class PhoneActions(private val context: Context) {

    /** null = это не команда для телефона, пусть отвечает ИИ. */
    fun handle(text: String): PhoneReply? {
        val command = PhoneCommandParser.parse(text) ?: return null
        return try {
            run(command)
        } catch (e: Exception) {
            PhoneReply("Не получилось выполнить: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun run(command: PhoneCommand): PhoneReply = when (command) {
        is PhoneCommand.OpenApp -> openApp(command.name)
        is PhoneCommand.Torch -> torch(command.on)
        is PhoneCommand.Volume -> volume(command.up)
        PhoneCommand.Battery -> battery()
        is PhoneCommand.Wifi -> {
            val manager = context.applicationContext.getSystemService(WifiManager::class.java)
            radio("Wi-Fi", manager.isWifiEnabled, command.wantsChange, Settings.ACTION_WIFI_SETTINGS)
        }
        is PhoneCommand.Bluetooth -> {
            val adapter = context.getSystemService(BluetoothManager::class.java).adapter
            if (adapter == null) {
                PhoneReply("На этом телефоне нет Bluetooth.")
            } else {
                radio("Bluetooth", adapter.isEnabled, command.wantsChange, Settings.ACTION_BLUETOOTH_SETTINGS)
            }
        }
        PhoneCommand.OpenSettings -> {
            start(Intent(Settings.ACTION_SETTINGS))
            PhoneReply("Открываю настройки.", leavesApp = true)
        }
    }

    private fun radio(title: String, enabled: Boolean, wantsChange: Boolean, screen: String): PhoneReply {
        val state = if (enabled) "$title включён." else "$title выключен."
        if (!wantsChange) return PhoneReply(state)
        start(Intent(screen))
        return PhoneReply("$state Android не даёт мне переключать его самому, открываю настройки.", leavesApp = true)
    }

    private fun torch(on: Boolean): PhoneReply {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return PhoneReply("Фонарик на этом телефоне не найден.")
        cameras.setTorchMode(id, on)
        return PhoneReply(if (on) "Фонарик включён." else "Фонарик выключен.")
    }

    private fun volume(up: Boolean): PhoneReply {
        val audio = context.getSystemService(AudioManager::class.java)
        val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return PhoneReply("Громкость $now из $max.")
    }

    private fun battery(): PhoneReply {
        val level = context.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return PhoneReply("Заряд батареи $level%.")
    }

    private fun openApp(name: String): PhoneReply {
        val packages = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packages.queryIntentActivities(launcher, 0).map {
            PhoneCommandParser.normalize(it.loadLabel(packages).toString()) to it.activityInfo.packageName
        }
        val wanted = listOfNotNull(name, ALIASES[name])
        val found = apps.firstOrNull { it.first in wanted }
            ?: apps.firstOrNull { app -> wanted.any { it.length >= 3 && app.first.startsWith(it) } }
            ?: return PhoneReply("Не нашёл приложение «$name».")
        val intent = packages.getLaunchIntentForPackage(found.second)
            ?: return PhoneReply("Приложение «$name» не получается запустить.")
        start(intent)
        return PhoneReply("Открываю ${found.first}.", leavesApp = true)
    }

    private fun start(intent: Intent) {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private companion object {
        val ALIASES = mapOf(
            "ютуб" to "youtube",
            "телеграм" to "telegram",
            "телегу" to "telegram",
            "ватсап" to "whatsapp",
            "вотсап" to "whatsapp",
            "хром" to "chrome",
            "камеру" to "камера",
            "галерею" to "галерея",
        )
    }
}

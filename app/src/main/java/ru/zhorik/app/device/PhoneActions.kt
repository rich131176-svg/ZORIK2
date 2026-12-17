package ru.zhorik.app.device

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings

/** [leavesApp] = true, если на экране открылось что-то другое. */
data class PhoneReply(val text: String, val leavesApp: Boolean = false)

class PhoneActions(private val context: Context) {

    private class PendingCall(val contact: String, val number: String, val askedAt: Long)

    private var pendingCall: PendingCall? = null

    /** null = это не команда для телефона, пусть отвечает ИИ. */
    fun handle(text: String): PhoneReply? = try {
        answerPendingCall(text) ?: PhoneCommandParser.parse(text)?.let(::run)
    } catch (e: Exception) {
        PhoneReply("Не получилось выполнить: ${e.message ?: e.javaClass.simpleName}")
    }

    /** Любая другая фраза или долгая пауза отменяют запрошенный звонок. */
    private fun answerPendingCall(text: String): PhoneReply? {
        val pending = pendingCall ?: return null
        pendingCall = null
        if (SystemClock.elapsedRealtime() - pending.askedAt > CONFIRM_TIMEOUT_MS) return null
        return when (PhoneCommandParser.normalize(text)) {
            in YES -> {
                start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", pending.number, null)))
                PhoneReply("Звоню: ${pending.contact}.", leavesApp = true)
            }
            in NO -> PhoneReply("Хорошо, не звоню.")
            else -> null
        }
    }

    private fun run(command: PhoneCommand): PhoneReply = when (command) {
        is PhoneCommand.OpenApp -> openApp(command.name)
        is PhoneCommand.Call -> askToCall(command.name)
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

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Только спрашивает: сам вызов идёт после «да» в [answerPendingCall]. */
    private fun askToCall(name: String): PhoneReply {
        if (!granted(Manifest.permission.READ_CONTACTS) || !granted(Manifest.permission.CALL_PHONE)) {
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            return PhoneReply(
                "Нужны разрешения. Открыл настройки Жорика: Разрешения → разрешите «Контакты» и «Телефон». Потом повтори команду.",
                leavesApp = true,
            )
        }
        val numbers = LinkedHashMap<String, String>()
        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            null,
            null,
            "${Phone.IS_SUPER_PRIMARY} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val contact = cursor.getString(0) ?: continue
                val number = cursor.getString(1) ?: continue
                numbers.getOrPut(contact) { number }
            }
        }
        val found = PhoneCommandParser.matchContacts(name, numbers.keys.toList())
        if (found.isEmpty()) return PhoneReply("Не нашёл контакт «$name».")
        if (found.size > 1) {
            return PhoneReply("Нашёл несколько: ${found.take(5).joinToString(", ")}. Скажи «позвони» и имя полностью.")
        }
        val contact = found.first()
        pendingCall = PendingCall(contact, numbers.getValue(contact), SystemClock.elapsedRealtime())
        return PhoneReply("Позвонить контакту $contact?")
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
        const val CONFIRM_TIMEOUT_MS = 60_000L
        val YES = setOf("да", "ага", "давай", "звони", "да звони", "да давай")
        val NO = setOf("нет", "не надо", "не звони", "отмена", "отбой")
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

package ru.zhorik.app.device

sealed interface PhoneCommand {
    data class OpenApp(val name: String) : PhoneCommand
    data class Call(val name: String) : PhoneCommand
    data class Torch(val on: Boolean) : PhoneCommand
    data class Volume(val up: Boolean) : PhoneCommand
    object Battery : PhoneCommand
    data class Wifi(val wantsChange: Boolean) : PhoneCommand
    data class Bluetooth(val wantsChange: Boolean) : PhoneCommand
    object OpenSettings : PhoneCommand
}

/** Разбирает только короткие однозначные команды; всё остальное уходит в ИИ. */
object PhoneCommandParser {

    private val torch = Regex("(включи|выключи|зажги|погаси) фонар(ь|ик)")
    private val volume = Regex("(сделай )?(по)?(громче|тише)|(прибавь|увеличь|убавь|уменьши) (громкость|звук)")
    private val battery = Regex("(сколько|какой|уровень|проверь)( у меня| там)? (заряда?|батаре[яи])( батареи| телефона)?( осталось)?")
    private val wifi = Regex("(включи|выключи|открой|проверь|включен ли|работает ли)? ?(wi ?fi|вай ?фай)( включен)?")
    private val bluetooth = Regex("(включи|выключи|открой|проверь|включен ли|работает ли)? ?(bluetooth|блютуз|блютус)( включен)?")
    private val settings = Regex("(открой|запусти) настройки( телефона)?")
    private val call = Regex("(позвони|набери) (.+)")
    private val open = Regex("(открой|запусти|найди приложение) (.+)")

    fun parse(text: String): PhoneCommand? {
        val s = normalize(text)
        if (torch.matches(s)) return PhoneCommand.Torch(s.startsWith("включи") || s.startsWith("зажги"))
        if (volume.matches(s)) {
            val up = listOf("громче", "прибавь", "увеличь").any { it in s }
            return PhoneCommand.Volume(up)
        }
        if (battery.matches(s)) return PhoneCommand.Battery
        if (wifi.matches(s)) return PhoneCommand.Wifi(wantsChange(s))
        if (bluetooth.matches(s)) return PhoneCommand.Bluetooth(wantsChange(s))
        if (settings.matches(s)) return PhoneCommand.OpenSettings
        call.matchEntire(s)?.let { match ->
            val name = match.groupValues[2]
            return if (name.split(' ').size <= 3) PhoneCommand.Call(name) else null
        }
        val name = open.matchEntire(s)?.groupValues?.get(2) ?: return null
        return if (name.split(' ').size <= 3) PhoneCommand.OpenApp(name) else null
    }

    enum class CallConfirmation { YES, NO, UNKNOWN }

    fun parseCallConfirmation(text: String): CallConfirmation = when (normalize(text)) {
        "да", "ага", "подтверждаю", "звони", "да звони", "можно" -> CallConfirmation.YES
        "нет", "не надо", "отмена", "не звони", "не нужно" -> CallConfirmation.NO
        else -> CallConfirmation.UNKNOWN
    }

    fun normalize(text: String): String = text.lowercase()
        .replace('ё', 'е')
        .replace(Regex("[^a-zа-я0-9]+"), " ")
        .trim()
        .removePrefix("жорик ")
        .removeSuffix(" пожалуйста")
        .removePrefix("пожалуйста ")

    /**
     * Ищет имена из телефонной книги. Сначала точное совпадение, потом по основе слова,
     * чтобы «позвони маме» находило контакт «Мама».
     */
    fun matchContacts(query: String, names: List<String>): List<String> {
        val wanted = normalize(query)
        val exact = names.filter { normalize(it) == wanted }
        if (exact.isNotEmpty()) return exact
        val stems = wanted.split(' ').map(::stem)
        return names.filter { name ->
            val parts = normalize(name).split(' ').map(::stem)
            stems.all { it in parts }
        }
    }

    private fun stem(word: String): String = word.trimEnd { it in "аеиоуыэюяйь" }.ifEmpty { word }

    private fun wantsChange(s: String) = s.startsWith("включи ") || s.startsWith("выключи ")
}

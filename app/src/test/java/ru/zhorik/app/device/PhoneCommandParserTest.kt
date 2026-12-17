package ru.zhorik.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneCommandParserTest {

    private fun parse(text: String) = PhoneCommandParser.parse(text)

    @Test
    fun commands() {
        assertEquals(PhoneCommand.OpenApp("youtube"), parse("Жорик, открой YouTube."))
        assertEquals(PhoneCommand.OpenSettings, parse("Запусти настройки"))
        assertEquals(PhoneCommand.Torch(true), parse("Включи фонарик"))
        assertEquals(PhoneCommand.Torch(false), parse("выключи фонарь"))
        assertEquals(PhoneCommand.Volume(false), parse("сделай потише"))
        assertEquals(PhoneCommand.Battery, parse("Сколько заряда осталось?"))
        assertEquals(PhoneCommand.Wifi(true), parse("Включи Wi-Fi"))
        assertEquals(PhoneCommand.Bluetooth(false), parse("включен ли блютуз"))
        assertEquals(PhoneCommand.Call("маме"), parse("Позвони маме"))
    }

    @Test
    fun callConfirmationIsExplicit() {
        assertEquals(PhoneCommandParser.CallConfirmation.YES, PhoneCommandParser.parseCallConfirmation("Да"))
        assertEquals(PhoneCommandParser.CallConfirmation.YES, PhoneCommandParser.parseCallConfirmation("ага"))
        assertEquals(PhoneCommandParser.CallConfirmation.NO, PhoneCommandParser.parseCallConfirmation("Нет"))
        assertEquals(PhoneCommandParser.CallConfirmation.NO, PhoneCommandParser.parseCallConfirmation("не надо"))
        assertEquals(PhoneCommandParser.CallConfirmation.UNKNOWN, PhoneCommandParser.parseCallConfirmation("может быть"))
    }

    @Test
    fun ordinaryQuestionsGoToAi() {
        assertNull(parse("Как включить фонарик на айфоне?"))
        assertNull(parse("Открой мне секрет хорошего сна для взрослых"))
    }

    @Test
    fun contacts() {
        val names = listOf("Мама", "Саша Петров", "Саша Иванов", "Сергей")
        assertEquals(listOf("Мама"), PhoneCommandParser.matchContacts("маме", names))
        assertEquals(listOf("Сергей"), PhoneCommandParser.matchContacts("сергею", names))
        assertEquals(listOf("Саша Петров", "Саша Иванов"), PhoneCommandParser.matchContacts("саше", names))
        assertEquals(listOf("Саша Иванов"), PhoneCommandParser.matchContacts("саше иванову", names))
    }
}

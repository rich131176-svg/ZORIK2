package ru.zhorik.app.device

/** Управление функциями Android. Только то, что разрешает система. */
interface DeviceController {
    fun openApp(name: String): ActionResult
    fun openSettings(section: String): ActionResult
}

sealed interface ActionResult {
    data object Done : ActionResult
    data class NeedsPermission(val permission: String) : ActionResult
    data class NotAllowedBySystem(val explanation: String) : ActionResult
    data class NotFound(val what: String) : ActionResult
}

package com.dot.agent.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Provider-neutral chat plumbing: messages, tool declarations, tool calls.
 * Each provider client maps these onto its own wire format.
 */

enum class MsgRole { SYSTEM, USER, ASSISTANT, TOOL }

data class ToolCall(
    val id: String,
    val name: String,
    /** Parsed JSON arguments. */
    val args: JSONObject,
)

data class Msg(
    val role: MsgRole,
    val text: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    /** Set on TOOL messages: which tool call this result answers. */
    val toolCallId: String? = null,
    val toolName: String? = null,
    /** Optional screenshots attached to a user turn (vision models only). */
    val images: List<Screenshot> = emptyList(),
)

data class ToolSpec(
    val name: String,
    val description: String,
    /** JSON Schema object describing the parameters. */
    val parameters: JSONObject,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", "function")
        put(
            "function",
            JSONObject().apply {
                put("name", name)
                put("description", description)
                put("parameters", parameters)
            },
        )
    }
}

/**
 * Tiny JSON-Schema builder. Plain builders (instead of varargs + named args)
 * keep the declarations below readable and free of overload surprises.
 */
private class ParamBuilder {
    private val properties = JSONObject()
    private val required = mutableListOf<String>()

    fun string(name: String, description: String, required: Boolean = true): ParamBuilder {
        properties.put(name, JSONObject().put("type", "string").put("description", description))
        if (required) this.required += name
        return this
    }

    fun integer(name: String, description: String, required: Boolean = true): ParamBuilder {
        properties.put(name, JSONObject().put("type", "integer").put("description", description))
        if (required) this.required += name
        return this
    }

    fun choice(name: String, values: List<String>, description: String, required: Boolean = true): ParamBuilder {
        properties.put(
            name,
            JSONObject()
                .put("type", "string")
                .put("enum", JSONArray(values))
                .put("description", description),
        )
        if (required) this.required += name
        return this
    }

    fun build(): JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", properties)
        .put("required", JSONArray(required))
}

private fun params(block: ParamBuilder.() -> Unit): JSONObject = ParamBuilder().apply(block).build()

/** The action vocabulary the agent exposes to the model. */
object ToolSchema {

    val AGENT_TOOLS: List<ToolSpec> = listOf(
        ToolSpec(
            name = "tap_text",
            description = "Нажать на элемент экрана, у которого видимый текст или подсказка совпадает с переданным. Предпочтительный способ нажатия.",
            parameters = params { string("text", "Точный или частичный текст кнопки, ссылки или пункта меню") },
        ),
        ToolSpec(
            name = "tap",
            description = "Нажать в конкретные координаты экрана (пиксели). Используй, если у цели нет текста.",
            parameters = params {
                integer("x", "Координата X в пикселях")
                integer("y", "Координата Y в пикселях")
            },
        ),
        ToolSpec(
            name = "long_press",
            description = "Долгое нажатие на элемент (контекстное меню, выделение текста).",
            parameters = params {
                string("text", "Текст элемента", required = false)
                integer("x", "X, если текста нет", required = false)
                integer("y", "Y, если текста нет", required = false)
            },
        ),
        ToolSpec(
            name = "swipe",
            description = "Свайп по экрану: прокрутка списка, разблокировка, листание карусели.",
            parameters = params {
                choice("direction", listOf("up", "down", "left", "right"), "Куда вести палец")
                integer("percent", "Длина свайпа в процентах от экрана, по умолчанию 60", required = false)
            },
        ),
        ToolSpec(
            name = "scroll_to_text",
            description = "Листать экран, пока не появится элемент с нужным текстом. Возвращает координаты центра, если нашёл.",
            parameters = params {
                string("text", "Искомый текст")
                choice("direction", listOf("down", "up"), "Направление листания", required = false)
                integer("max_swipes", "Сколько максимум свайпов сделать, по умолчанию 4", required = false)
            },
        ),
        ToolSpec(
            name = "type_text",
            description = "Напечатать текст в активное поле ввода. Перед этим убедись, что поле сфокусировано.",
            parameters = params { string("text", "Что напечатать") },
        ),
        ToolSpec(
            name = "open_app",
            description = "Открыть приложение на телефоне.",
            parameters = params {
                string("package", "Имя пакета, например com.whatsapp. Если неизвестно — сначала вызови list_apps", required = false)
                string("name", "Человеческое название приложения, если пакет неизвестен", required = false)
            },
        ),
        ToolSpec(
            name = "list_apps",
            description = "Показать список установленных приложений (название=пакет).",
            parameters = params { },
        ),
        ToolSpec(
            name = "press_key",
            description = "Нажать системную кнопку.",
            parameters = params {
                choice("key", listOf("back", "home", "recents", "notifications", "quick_settings"), "Какая кнопка")
            },
        ),
        ToolSpec(
            name = "screenshot",
            description = "Сделать скриншот текущего экрана и увидеть его. Используй, когда по тексту непонятно, что на экране.",
            parameters = params { },
        ),
        ToolSpec(
            name = "wait",
            description = "Подождать, пока экран прогрузится (например после открытия приложения).",
            parameters = params { integer("ms", "Сколько ждать, по умолчанию 1200", required = false) },
        ),
        ToolSpec(
            name = "notify_user",
            description = "Коротко сказать пользователю: сообщение появится в кружке и в приложении.",
            parameters = params { string("text", "Короткое сообщение") },
        ),
        ToolSpec(
            name = "done",
            description = "Задача выполнена. Опиши результат одной короткой фразой. Вызывай только когда задача реально завершена.",
            parameters = params { string("result", "Что получилось") },
        ),
        ToolSpec(
            name = "fail",
            description = "Задачу выполнить нельзя (нет прав, нужно действие пользователя, приложение закрыто). Опиши причину.",
            parameters = params { string("reason", "Почему не получилось") },
        ),
    )

    val NAMES: Set<String> = AGENT_TOOLS.map { it.name }.toSet()
}
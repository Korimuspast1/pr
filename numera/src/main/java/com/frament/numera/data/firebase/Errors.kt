package com.frament.numera.data.firebase

import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException

/** Turns Firebase error codes into short Russian messages for the UI. */
fun Throwable.toUserMessage(): String = when (this) {
    is FirebaseAuthException -> authMessage(errorCode)
    is FirebaseFirestoreException -> firestoreMessage(code)
    is java.util.concurrent.TimeoutException -> "Сервер не ответил. Проверьте интернет и попробуйте ещё раз."
    else -> message?.takeIf { it.isNotBlank() } ?: "Что-то пошло не так. Попробуйте ещё раз."
}

private fun authMessage(code: String): String = when (code) {
    "ERROR_INVALID_EMAIL" -> "Некорректный email."
    "ERROR_EMAIL_ALREADY_IN_USE" -> "Этот email уже зарегистрирован."
    "ERROR_WEAK_PASSWORD" -> "Пароль слишком короткий — минимум 6 символов."
    "ERROR_INVALID_CREDENTIAL", "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND" -> "Неверный email или пароль."
    "ERROR_USER_DISABLED" -> "Аккаунт отключён администратором."
    "ERROR_NETWORK_ERROR" -> "Нет подключения к интернету."
    "ERROR_TOO_MANY_REQUESTS" -> "Слишком много попыток. Подождите минуту и повторите."
    "ERROR_OPERATION_NOT_ALLOWED" -> "Вход по email/паролю выключен в Firebase: Authentication → Sign-in method → Email/Password."
    else -> "Ошибка входа ($code)."
}

private fun firestoreMessage(code: FirebaseFirestoreException.Code): String = when (code) {
    FirebaseFirestoreException.Code.PERMISSION_DENIED,
    FirebaseFirestoreException.Code.UNAUTHENTICATED,
    -> "Нет доступа к базе данных. Проверьте правила Firestore (firebase/firestore.rules)."

    FirebaseFirestoreException.Code.UNAVAILABLE -> "База данных недоступна. Проверьте интернет."
    FirebaseFirestoreException.Code.FAILED_PRECONDITION -> "Firestore отклонил запрос (обычно нужен индекс — ссылка в Logcat)."
    FirebaseFirestoreException.Code.NOT_FOUND -> "Документ не найден."
    else -> "Ошибка базы данных ($code)."
}

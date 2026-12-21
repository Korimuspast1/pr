package okhttp3

class OkHttpClient {
    fun newCall(request: Request): Call = Call()
    class Builder {
        fun connectTimeout(timeout: Long, unit: java.util.concurrent.TimeUnit): Builder = this
        fun readTimeout(timeout: Long, unit: java.util.concurrent.TimeUnit): Builder = this
        fun followRedirects(follow: Boolean): Builder = this
        fun build(): OkHttpClient = OkHttpClient()
    }
}

class Request {
    class Builder {
        fun url(url: String): Builder = this
        fun header(name: String, value: String): Builder = this
        fun addHeader(name: String, value: String): Builder = this
        fun build(): Request = Request()
    }
}

class Call {
    fun execute(): Response = Response()
}

class Response {
    val isSuccessful: Boolean get() = true
    val code: Int get() = 200
    val body: ResponseBody? get() = null
    fun header(name: String): String? = null
    fun close() {}
}

class ResponseBody private constructor() {
    fun string(): String = ""
    fun bytes(): ByteArray = byteArrayOf()
}

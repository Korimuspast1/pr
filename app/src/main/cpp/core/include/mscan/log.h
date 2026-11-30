#pragma once
// Minimal logging abstraction. On Android messages are forwarded to logcat via
// the JNI layer hooking `mscan::setLogSink`; on the host they go to stderr.

#include <cstdarg>
#include <cstdio>
#include <string>

namespace mscan {

using LogSink = void (*)(int level, const char* tag, const char* message);

enum LogLevel : int { kLogVerbose = 0, kLogDebug = 1, kLogInfo = 2, kLogWarn = 3, kLogError = 4 };

inline LogSink& logSink() {
    static LogSink sink = nullptr;
    return sink;
}

inline void setLogSink(LogSink sink) { logSink() = sink; }

inline void logMessage(int level, const char* tag, const char* fmt, ...) {
    char buffer[1024];
    va_list args;
    va_start(args, fmt);
    std::vsnprintf(buffer, sizeof(buffer), fmt, args);
    va_end(args);
    if (logSink() != nullptr) {
        logSink()(level, tag, buffer);
    } else {
        std::fprintf(stderr, "[%s] %s\n", tag, buffer);
    }
}

}  // namespace mscan

#define MSCAN_LOG_INFO(tag, ...) ::mscan::logMessage(::mscan::kLogInfo, tag, __VA_ARGS__)
#define MSCAN_LOG_WARN(tag, ...) ::mscan::logMessage(::mscan::kLogWarn, tag, __VA_ARGS__)
#define MSCAN_LOG_ERROR(tag, ...) ::mscan::logMessage(::mscan::kLogError, tag, __VA_ARGS__)
#define MSCAN_LOG_DEBUG(tag, ...) ::mscan::logMessage(::mscan::kLogDebug, tag, __VA_ARGS__)

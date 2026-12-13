#pragma once
// Minimal host-side JNI surface: enough to compile-check the bridge.
#include <cstddef>
#include <cstdint>
typedef int8_t jbyte;
typedef uint16_t jchar;
typedef int16_t jshort;
typedef int32_t jint;
typedef int64_t jlong;
typedef float jfloat;
typedef double jdouble;
typedef uint8_t jboolean;
typedef int32_t jsize;
struct _jobject;
typedef _jobject* jobject;
typedef _jobject* jstring;
typedef _jobject* jclass;
typedef _jobject* jarray;
typedef _jobject* jbyteArray;
typedef _jobject* jfloatArray;
typedef _jobject* jobjectArray;
typedef jobject jthrowable;
#define JNI_TRUE 1
#define JNI_FALSE 0
#define JNIEXPORT
#define JNICALL
#define JNI_VERSION_1_6 0x00010006
struct JNIEnv {
    jsize GetArrayLength(jarray) { return 0; }
    void GetByteArrayRegion(jbyteArray, jsize, jsize, jbyte*) {}
    void SetByteArrayRegion(jbyteArray, jsize, jsize, const jbyte*) {}
    void GetFloatArrayRegion(jfloatArray, jsize, jsize, jfloat*) {}
    void SetFloatArrayRegion(jfloatArray, jsize, jsize, const jfloat*) {}
    jbyteArray NewByteArray(jsize) { return nullptr; }
    jfloatArray NewFloatArray(jsize) { return nullptr; }
    jobjectArray NewObjectArray(jsize, jclass, jobject) { return nullptr; }
    void SetObjectArrayElement(jobjectArray, jsize, jobject) {}
    jstring NewStringUTF(const char*) { return nullptr; }
    jclass FindClass(const char*) { return nullptr; }
    const char* GetStringUTFChars(jstring, jboolean*) { return ""; }
    void ReleaseStringUTFChars(jstring, const char*) {}
};
typedef JNIEnv* JNIEnvPtr;
struct _JavaVM;
typedef _JavaVM* JavaVM;

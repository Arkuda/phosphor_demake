#include <android/log.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"

struct recognizer {
    tinyasr_models *models;
    tinyasr_session *session;
};

static jbyteArray events(JNIEnv *env, const char *json) {
    if (!json || strcmp(json, "[]") == 0) return NULL;
    jsize size = (jsize)strlen(json);
    jbyteArray bytes = (*env)->NewByteArray(env, size);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, size, (const jbyte *)json);
    return bytes;
}

JNIEXPORT jlong JNICALL Java_dev_phosphor_launcher_TinyAsrSession_create(
    JNIEnv *env, jobject self, jstring model_path, jstring vad_path) {
    const char *model = (*env)->GetStringUTFChars(env, model_path, NULL);
    if (!model) return 0;
    const char *vad = (*env)->GetStringUTFChars(env, vad_path, NULL);
    char error[512] = {0};
    tinyasr_models *models = vad ? tinyasr_load_file(model, vad, error, sizeof(error)) : NULL;
    if (vad) (*env)->ReleaseStringUTFChars(env, vad_path, vad);
    (*env)->ReleaseStringUTFChars(env, model_path, model);
    if (!models) {
        __android_log_print(ANDROID_LOG_ERROR, "TinyASR", "Cannot load models: %s", error);
        return 0;
    }

    tinyasr_set_threads(models, 2);
    tinyasr_session *session = tinyasr_session_new(models, "ru", NULL, 0, 0, error, sizeof(error));
    if (!session) {
        __android_log_print(ANDROID_LOG_ERROR, "TinyASR", "Cannot start session: %s", error);
        tinyasr_free(models);
        return 0;
    }
    struct recognizer *rec = malloc(sizeof(*rec));
    if (!rec) {
        tinyasr_session_free(session);
        tinyasr_free(models);
        return 0;
    }
    *rec = (struct recognizer){models, session};
    return (jlong)(intptr_t)rec;
}

JNIEXPORT jbyteArray JNICALL Java_dev_phosphor_launcher_TinyAsrSession_acceptAudio(
    JNIEnv *env, jobject self, jlong handle, jobject pcm, jint count) {
    struct recognizer *rec = (struct recognizer *)(intptr_t)handle;
    const float *samples = (*env)->GetDirectBufferAddress(env, pcm);
    return events(env, tinyasr_session_push(rec->session, samples, (size_t)count));
}

JNIEXPORT jbyteArray JNICALL Java_dev_phosphor_launcher_TinyAsrSession_finalizeAudio(
    JNIEnv *env, jobject self, jlong handle) {
    struct recognizer *rec = (struct recognizer *)(intptr_t)handle;
    return events(env, tinyasr_session_finish(rec->session));
}

JNIEXPORT void JNICALL Java_dev_phosphor_launcher_TinyAsrSession_destroy(
    JNIEnv *env, jobject self, jlong handle) {
    struct recognizer *rec = (struct recognizer *)(intptr_t)handle;
    tinyasr_session_free(rec->session);
    tinyasr_free(rec->models);
    free(rec);
}

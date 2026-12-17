#include "handle.h"

jfieldID getHandleField(JNIEnv *env, jobject obj, char *handle_field) {
    jclass c = (*env)->GetObjectClass(env, obj);
    return (*env)->GetFieldID(env, c, handle_field, "J");
}

void *getHandle(JNIEnv *env, jobject obj, char *handle_field) {
    jlong handle = (*env)->GetLongField(env, obj, getHandleField(env, obj, handle_field));
    return (void *)(handle);
}

void setHandle(JNIEnv *env, jobject obj, void *t, char *handle_field) {
    jlong handle = (jlong) (t);
    (*env)->SetLongField(env, obj, getHandleField(env, obj, handle_field), handle);
}

/*
 * Copies a written buffer back to the Java array, wipes the native copy (it may hold
 * secret key material) and frees it. If JNI handed out the Java array itself, there is
 * no copy to wipe or free and the array keeps its data.
 */
void release_and_cleanse(JNIEnv *env, jbyteArray array, jbyte *elements, jboolean is_copy)
{
    if (is_copy == JNI_TRUE) {
        (*env)->ReleaseByteArrayElements(env, array, elements, JNI_COMMIT);
        OQS_MEM_cleanse(elements, (size_t) (*env)->GetArrayLength(env, array));
        (*env)->ReleaseByteArrayElements(env, array, elements, JNI_ABORT);
    } else {
        (*env)->ReleaseByteArrayElements(env, array, elements, 0);
    }
}

/*
 * Frees a read-only buffer without copying it back, wiping the native copy first.
 */
void abort_and_cleanse(JNIEnv *env, jbyteArray array, jbyte *elements, jboolean is_copy)
{
    if (is_copy == JNI_TRUE) {
        OQS_MEM_cleanse(elements, (size_t) (*env)->GetArrayLength(env, array));
    }
    (*env)->ReleaseByteArrayElements(env, array, elements, JNI_ABORT);
}

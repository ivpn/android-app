#ifndef _HANDLE_H_INCLUDED_
#define _HANDLE_H_INCLUDED_

#include <jni.h>
#include <oqs/oqs.h>

jfieldID getHandleField(JNIEnv *, jobject, char *);

void *getHandle(JNIEnv *, jobject, char *);

void setHandle(JNIEnv *, jobject, void *, char *);

/* Copies a written buffer back to the Java array, wipes the native copy and frees it. */
void release_and_cleanse(JNIEnv *, jbyteArray, jbyte *, jboolean);

/* Frees a read-only buffer without copying it back, wiping the native copy first. */
void abort_and_cleanse(JNIEnv *, jbyteArray, jbyte *, jboolean);

#endif

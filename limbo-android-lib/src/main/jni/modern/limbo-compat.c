/* SPDX-License-Identifier: GPL-2.0-or-later */
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include "limbo_compat.h"

/* Compatibility state shared with the legacy loader ABI. Modern disk and
 * directory callbacks are inside the QEMU engine. */
JavaVM *jvm;
jobject jobj;
jclass jcls;
pthread_mutex_t fd_lock = PTHREAD_MUTEX_INITIALIZER;
const char *storage_base_dir;
const char *limbo_base_dir;

void clear_jni(JNIEnv *env)
{
    if (jobj) (*env)->DeleteGlobalRef(env, jobj);
    if (jcls) (*env)->DeleteGlobalRef(env, jcls);
    free((void *)storage_base_dir);
    free((void *)limbo_base_dir);
    jobj = NULL; jcls = NULL; jvm = NULL;
    storage_base_dir = NULL; limbo_base_dir = NULL;
}

void set_jni(JNIEnv *env, jobject object, jclass cls,
             const char *storage, const char *base)
{
    clear_jni(env);
    (*env)->GetJavaVM(env, &jvm);
    jobj = (*env)->NewGlobalRef(env, object);
    jcls = (*env)->NewGlobalRef(env, cls);
    storage_base_dir = storage ? strdup(storage) : NULL;
    limbo_base_dir = base ? strdup(base) : NULL;
}

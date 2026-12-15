/* SPDX-License-Identifier: GPL-2.0-or-later */
#include <jni.h>
#include "SDL.h"

JNIEXPORT void JNICALL
Java_com_max2idea_android_limbo_jni_VMExecutor_nativeEnableAaudio(
    JNIEnv *env, jobject self, jint enabled, jstring name, jstring path)
{
    (void)env; (void)self; (void)name; (void)path;
    /* SDL 2.32 ships its own AAudio backend. Preserve Limbo's selection. */
    SDL_SetHint(SDL_HINT_AUDIODRIVER, enabled ? "aaudio" : "android");
}

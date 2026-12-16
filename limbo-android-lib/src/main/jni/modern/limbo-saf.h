/* GPL-2.0-or-later: Limbo Android document tree adapter for vvfat. */
#ifndef LIMBO_SAF_TREE_H
#define LIMBO_SAF_TREE_H
#include <dirent.h>
#include <sys/stat.h>
#include <jni.h>

typedef struct LimboSafDir LimboSafDir;
int limbo_saf_init(JNIEnv *env, jclass bridge);
void limbo_saf_clear(JNIEnv *env);
LimboSafDir *limbo_saf_opendir(const char *path);
struct dirent *limbo_saf_readdir(LimboSafDir *dir);
int limbo_saf_closedir(LimboSafDir *dir);
int limbo_saf_stat(const char *path, struct stat *st);
int limbo_saf_open(const char *path, int flags, ...);
int limbo_saf_mkdir(const char *path, mode_t mode);
int limbo_saf_unlink(const char *path);
int limbo_saf_rmdir(const char *path);
int limbo_saf_rename(const char *from, const char *to);
#endif

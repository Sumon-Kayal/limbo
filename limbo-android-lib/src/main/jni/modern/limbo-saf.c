/* SPDX-License-Identifier: GPL-2.0-or-later */
#include "qemu/osdep.h"
#include "limbo-saf.h"

#define TREE_PREFIX "/limbo-saf-tree/"
static JavaVM *vm;
static jclass bridge_class;
static jmethodID list_method, stat_method, open_method, mkdir_method;
static jmethodID remove_method, rename_method, disk_method, resolution_method;

struct LimboSafDir {
    DIR *local;
    char **names;
    size_t count, next;
    struct dirent entry;
};

static bool tree_path(const char *path)
{
    return g_str_has_prefix(path, TREE_PREFIX);
}

/* Initialize on the Java-owned loader thread, not a QEMU worker thread.
 * Only one embedded VM is supported by the existing Limbo loader. */
__attribute__((visibility("default")))
int limbo_saf_init(JNIEnv *env, jclass bridge)
{
    if (bridge_class || !bridge || (*env)->GetJavaVM(env, &vm) != JNI_OK) {
        return -1;
    }
    bridge_class = (*env)->NewGlobalRef(env, bridge);
    if (!bridge_class) {
        return -1;
    }
    list_method = (*env)->GetStaticMethodID(env, bridge_class, "listForNative", "([B)[[B");
    stat_method = (*env)->GetStaticMethodID(env, bridge_class, "stat", "([B)[J");
    open_method = (*env)->GetStaticMethodID(env, bridge_class, "open", "([BI)I");
    mkdir_method = (*env)->GetStaticMethodID(env, bridge_class, "mkdir", "([B)I");
    remove_method = (*env)->GetStaticMethodID(env, bridge_class, "remove", "([BZ)I");
    rename_method = (*env)->GetStaticMethodID(env, bridge_class, "rename", "([B[B)I");
    disk_method = (*env)->GetStaticMethodID(env, bridge_class, "openDisk", "([BI)I");
    resolution_method = (*env)->GetStaticMethodID(env, bridge_class, "resolution", "(II)V");
    if ((*env)->ExceptionCheck(env) || !list_method || !stat_method ||
        !open_method || !mkdir_method || !remove_method || !rename_method || !disk_method || !resolution_method) {
        (*env)->ExceptionClear(env);
        limbo_saf_clear(env);
        return -1;
    }
    return 0;
}

__attribute__((visibility("default")))
void limbo_saf_clear(JNIEnv *env)
{
    if (bridge_class) {
        (*env)->DeleteGlobalRef(env, bridge_class);
        bridge_class = NULL;
    }
    vm = NULL;
}

typedef struct Call {
    JNIEnv *env;
    bool attached;
} Call;

static bool begin(Call *call)
{
    jint status;
    memset(call, 0, sizeof(*call));
    if (!vm || !bridge_class) {
        errno = ENOSYS;
        return false;
    }
    status = (*vm)->GetEnv(vm, (void **)&call->env, JNI_VERSION_1_6);
    if (status == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThread(vm, &call->env, NULL) != JNI_OK) {
            errno = EIO;
            return false;
        }
        call->attached = true;
    } else if (status != JNI_OK) {
        errno = EIO;
        return false;
    }
    if ((*call->env)->PushLocalFrame(call->env, 16) < 0) {
        if ((*call->env)->ExceptionCheck(call->env)) {
            (*call->env)->ExceptionClear(call->env);
        }
        if (call->attached) {
            (*vm)->DetachCurrentThread(vm);
        }
        errno = ENOMEM;
        return false;
    }
    return true;
}

static bool finish(Call *call)
{
    JNIEnv *env = call->env;
    bool ok = !(*env)->ExceptionCheck(env);
    if (!ok) {
        (*env)->ExceptionClear(env);
    }
    (*env)->PopLocalFrame(env, NULL);
    if (call->attached) {
        (*vm)->DetachCurrentThread(vm);
    }
    if (!ok) {
        errno = EIO;
    }
    return ok;
}

/* Use ordinary UTF-8 byte arrays rather than JNI modified UTF-8 strings. */
static jbyteArray path_arg(JNIEnv *env, const char *path)
{
    size_t n = strlen(path);
    jbyteArray bytes;
    if (n > INT_MAX) {
        return NULL;
    }
    bytes = (*env)->NewByteArray(env, (jsize)n);
    if (bytes) {
        (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)n, (const jbyte *)path);
    }
    return bytes;
}

LimboSafDir *limbo_saf_opendir(const char *path)
{
    LimboSafDir *dir = g_new0(LimboSafDir, 1);
    Call call;
    jobjectArray result;
    bool ok = false;
    int list_errno = EIO;
    JNIEnv *env;
    jbyteArray arg;
    if (!tree_path(path)) {
        dir->local = opendir(path);
        if (!dir->local) {
            g_free(dir);
            return NULL;
        }
        return dir;
    }
    if (!begin(&call)) {
        g_free(dir);
        return NULL;
    }
    env = call.env;
    arg = path_arg(env, path);
    result = arg ? (*env)->CallStaticObjectMethod(env, bridge_class, list_method, arg) : NULL;
    if (result && !(*env)->ExceptionCheck(env) && (*env)->GetArrayLength(env, result) > 0) {
        jbyteArray status = (*env)->GetObjectArrayElement(env, result, 0);
        jbyte bytes[4];
        if (status && (*env)->GetArrayLength(env, status) == 4) {
            (*env)->GetByteArrayRegion(env, status, 0, 4, bytes);
            if (!(*env)->ExceptionCheck(env)) {
                unsigned int code = ((uint32_t)(uint8_t)bytes[0] << 24) | ((uint32_t)(uint8_t)bytes[1] << 16) |
                    ((uint32_t)(uint8_t)bytes[2] << 8) | (uint8_t)bytes[3];
                if (code <= 4095) {
                    list_errno = code ? (int)code : EIO;
                    ok = code == 0;
                }
            }
        }
        if (status) (*env)->DeleteLocalRef(env, status);
        dir->count = (*env)->GetArrayLength(env, result) - 1;
        dir->names = g_new0(char *, dir->count + 1);
        for (size_t i = 0; ok && i < dir->count; i++) {
            jbyteArray name = (*env)->GetObjectArrayElement(env, result, i + 1);
            jsize len = name ? (*env)->GetArrayLength(env, name) : 0;
            if (len <= 0 || len >= sizeof(dir->entry.d_name)) {
                if (name) {
                    (*env)->DeleteLocalRef(env, name);
                }
                ok = false;
                break;
            }
            dir->names[i] = g_malloc0(len + 1);
            (*env)->GetByteArrayRegion(env, name, 0, len, (jbyte *)dir->names[i]);
            (*env)->DeleteLocalRef(env, name);
            if ((*env)->ExceptionCheck(env) ||
                memchr(dir->names[i], '\0', len) ||
                memchr(dir->names[i], '/', len)) {
                ok = false;
                break;
            }
        }
    }
    if (!finish(&call) || !ok) {
        g_strfreev(dir->names);
        g_free(dir);
        errno = list_errno;
        return NULL;
    }
    return dir;
}

struct dirent *limbo_saf_readdir(LimboSafDir *dir)
{
    if (dir->local) {
        return readdir(dir->local);
    }
    if (dir->next == dir->count) {
        return NULL;
    }
    memset(&dir->entry, 0, sizeof(dir->entry));
    g_strlcpy(dir->entry.d_name, dir->names[dir->next++], sizeof(dir->entry.d_name));
    dir->entry.d_type = DT_UNKNOWN;
    return &dir->entry;
}

int limbo_saf_closedir(LimboSafDir *dir)
{
    int ret = dir->local ? closedir(dir->local) : 0;
    g_strfreev(dir->names);
    g_free(dir);
    return ret;
}

int limbo_saf_stat(const char *path, struct stat *st)
{
    Call call;
    JNIEnv *env;
    jlongArray result;
    jlong values[6] = { -EIO };
    jbyteArray arg;
    if (!tree_path(path)) {
        return stat(path, st);
    }
    if (!begin(&call)) {
        return -1;
    }
    env = call.env;
    arg = path_arg(env, path);
    result = arg ? (*env)->CallStaticObjectMethod(env, bridge_class, stat_method, arg) : NULL;
    if (result && !(*env)->ExceptionCheck(env)) {
        jsize len = (*env)->GetArrayLength(env, result);
        if (len == 1 || len == 6) {
            (*env)->GetLongArrayRegion(env, result, 0, len, values);
            if (len != 6 && values[0] >= 0) {
                values[0] = -EIO;
            }
        }
    }
    if (!finish(&call)) {
        return -1;
    }
    if (values[0] < 0) {
        errno = -values[0];
        return -1;
    }
    memset(st, 0, sizeof(*st));
    st->st_mode = values[1] ? S_IFDIR : S_IFREG;
    if (values[2]) {
        st->st_mode |= S_IRUSR;
    }
    if (values[3]) {
        st->st_mode |= S_IWUSR;
    }
    if (values[1]) {
        st->st_mode |= S_IXUSR;
    }
    st->st_size = values[4];
    st->st_atime = st->st_mtime = st->st_ctime = values[5];
    return 0;
}

int limbo_saf_open(const char *path, int flags, ...)
{
    Call call;
    JNIEnv *env;
    jbyteArray arg;
    int result;
    if (!tree_path(path)) {
        if (flags & O_CREAT) {
            va_list ap;
            int mode;
            va_start(ap, flags);
            mode = va_arg(ap, int);
            va_end(ap);
            return qemu_open_old(path, flags, mode);
        }
        return qemu_open_old(path, flags);
    }
    if (!begin(&call)) {
        return -1;
    }
    env = call.env;
    arg = path_arg(env, path);
    result = arg ? (*env)->CallStaticIntMethod(env, bridge_class, open_method, arg, (jint)flags) : -ENOMEM;
    if (!finish(&call)) {
        return -1;
    }
    if (result < 0) {
        errno = -result;
        return -1;
    }
    if (fcntl(result, F_SETFD, FD_CLOEXEC) < 0) {
        int saved = errno;
        close(result);
        errno = saved;
        return -1;
    }
    return result;
}

static int single_path(const char *path, jmethodID method, bool directory,
                       bool remove)
{
    Call call;
    JNIEnv *env;
    jbyteArray arg;
    int ret = -ENOMEM;
    if (!begin(&call)) {
        return -1;
    }
    env = call.env;
    arg = path_arg(env, path);
    if (arg) {
        ret = remove ? (*env)->CallStaticIntMethod(env, bridge_class, method,
                                                   arg, (jboolean)directory)
                     : (*env)->CallStaticIntMethod(env, bridge_class, method, arg);
    }
    if (!finish(&call)) {
        return -1;
    }
    if (ret < 0) {
        errno = -ret;
        return -1;
    }
    return ret;
}

int limbo_saf_mkdir(const char *path, mode_t mode)
{
    return tree_path(path) ? single_path(path, mkdir_method, false, false) : mkdir(path, mode);
}

int limbo_saf_unlink(const char *path)
{
    return tree_path(path) ? single_path(path, remove_method, false, true) : unlink(path);
}

int limbo_saf_rmdir(const char *path)
{
    return tree_path(path) ? single_path(path, remove_method, true, true) : rmdir(path);
}

int limbo_saf_rename(const char *from, const char *to)
{
    Call call;
    JNIEnv *env;
    jbyteArray a, b;
    int ret;
    if (!tree_path(from) && !tree_path(to)) {
        return rename(from, to);
    }
    if (!tree_path(from) || !tree_path(to)) {
        errno = EXDEV;
        return -1;
    }
    if (!begin(&call)) {
        return -1;
    }
    env = call.env;
    a = path_arg(env, from);
    b = a ? path_arg(env, to) : NULL;
    ret = b ? (*env)->CallStaticIntMethod(env, bridge_class, rename_method, a, b) : -ENOMEM;
    if (!finish(&call)) {
        return -1;
    }
    if (ret < 0) {
        errno = -ret;
        return -1;
    }
    return ret;
}

/* Open a separately selected disk URI, not a child of a shared tree. */
int limbo_saf_open_disk(const char *path, int flags);
int limbo_saf_open_disk(const char *path, int flags)
{
    Call call;
    JNIEnv *env;
    jbyteArray arg;
    int ret;
    if (flags & O_DIRECTORY) { errno = EINVAL; return -1; }
    if (!begin(&call)) return -1;
    env = call.env;
    arg = path_arg(env, path);
    ret = arg ? (*env)->CallStaticIntMethod(env, bridge_class, disk_method, arg, (jint)flags) : -ENOMEM;
    if (!finish(&call)) return -1;
    if (ret < 0) { errno = -ret; return -1; }
    if (fcntl(ret, F_SETFD, FD_CLOEXEC) < 0) {
        int saved = errno;
        close(ret);
        errno = saved;
        return -1;
    }
    return ret;
}

void limbo_saf_resolution(int width, int height);
void limbo_saf_resolution(int width, int height)
{
    Call call;
    if (!begin(&call)) return;
    (*call.env)->CallStaticVoidMethod(call.env, bridge_class, resolution_method, (jint)width, (jint)height);
    finish(&call);
}

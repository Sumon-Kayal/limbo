package com.max2idea.android.limbo.files;

import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.OsConstants;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Keep;
import androidx.documentfile.provider.DocumentFile;

import com.max2idea.android.limbo.main.LimboApplication;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Document-tree adapter for QEMU's existing vvfat shared drive.
 * Only persisted, user-granted trees are accepted. Native paths are opaque
 * tokens; they must never be passed to the real host filesystem.
 */
@Keep
public final class SafTreeBridge {
    private static final String PREFIX = "/limbo-saf-tree/";
    private static final String TAG = "LimboSafTree";

    private SafTreeBridge() {}

    // Only packaging that has passed the native bridge checks may add this asset.
    public static boolean isEnabled(Context context) {
        try (java.io.InputStream in = context.getAssets().open("LIMBO_SAF_TREE_ABI")) {
            return in.read() == '1' && in.read() == -1;
        } catch (IOException e) {
            return false;
        }
    }

    public static String nativePath(String tree) {
        return PREFIX + Base64.encodeToString(tree.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    public static String takeTree(Context context, Intent data) {
        if (data == null || data.getData() == null) return null;
        Uri uri = data.getData();
        if (!DocumentsContract.isTreeUri(uri)) return null;
        int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        int flags = data.getFlags() & required;
        if (flags != required) return null;
        int existing = 0;
        boolean accepted = false;
        boolean persisted = false;
        try {
            for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
                if (uri.equals(permission.getUri())) {
                    if (permission.isReadPermission()) existing |= Intent.FLAG_GRANT_READ_URI_PERMISSION;
                    if (permission.isWritePermission()) existing |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                }
            }
            context.getContentResolver().takePersistableUriPermission(uri, flags);
            persisted = true;
            accepted = canAccess(treeString(uri));
            return accepted ? treeString(uri) : null;
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot persist shared tree permission", e);
            return null;
        } finally {
            int newlyGranted = flags & ~existing;
            if (persisted && !accepted && newlyGranted != 0) {
                try {
                    context.getContentResolver().releasePersistableUriPermission(uri, newlyGranted);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot release rejected tree permission", e);
                }
            }
        }
    }

    private static String treeString(Uri uri) { return uri.toString(); }

    public static boolean canAccess(String tree) {
        try {
            DocumentFile root = root(Uri.parse(tree), true);
            return root.isDirectory() && root.canRead() && root.canWrite();
        } catch (Exception e) {
            return false;
        }
    }

    private static Context context() { return LimboApplication.getInstance(); }

    private static final class FsError extends Exception {
        final int errno;
        FsError(int errno) { this.errno = errno; }
    }

    private static DocumentFile root(Uri tree, boolean write) throws FsError {
        if (!DocumentsContract.isTreeUri(tree)) throw new FsError(OsConstants.EINVAL);
        boolean granted = false;
        for (UriPermission permission : context().getContentResolver().getPersistedUriPermissions()) {
            if (permission.getUri().equals(tree) && permission.isReadPermission()
                    && (!write || permission.isWritePermission())) {
                granted = true;
                break;
            }
        }
        if (!granted) throw new FsError(OsConstants.EACCES);
        DocumentFile file = DocumentFile.fromTreeUri(context(), tree);
        if (file == null || !file.isDirectory()) throw new FsError(OsConstants.ENOTDIR);
        return file;
    }

    private static final class Path {
        final Uri tree;
        final List<String> parts = new ArrayList<>();
        Path(byte[] bytes) throws FsError {
            String path = new String(bytes, StandardCharsets.UTF_8);
            if (!path.startsWith(PREFIX) || path.indexOf('\0') >= 0) {
                throw new FsError(OsConstants.EINVAL);
            }
            String[] segments = path.substring(PREFIX.length()).split("/", -1);
            try {
                tree = Uri.parse(new String(Base64.decode(segments[0], Base64.URL_SAFE),
                        StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                throw new FsError(OsConstants.EINVAL);
            }
            for (int i = 1; i < segments.length; i++) {
                String segment = segments[i];
                if (segment.isEmpty() || segment.equals(".")) continue;
                if (segment.equals("..")) {
                    if (!parts.isEmpty()) parts.remove(parts.size() - 1);
                } else {
                    parts.add(segment);
                }
            }
        }
        String leaf() throws FsError {
            if (parts.isEmpty()) throw new FsError(OsConstants.EACCES);
            return parts.get(parts.size() - 1);
        }
        DocumentFile resolve(boolean write, int count) throws FsError {
            DocumentFile doc = root(tree, write);
            for (int i = 0; i < count; i++) {
                doc = child(doc, parts.get(i));
                if (doc == null) throw new FsError(OsConstants.ENOENT);
            }
            return doc;
        }
        DocumentFile file(boolean write) throws FsError { return resolve(write, parts.size()); }
        DocumentFile parent(boolean write) throws FsError {
            leaf();
            return resolve(write, parts.size() - 1);
        }
    }

    // DocumentFile.listFiles() may suppress a provider query failure. Require
    // a complete, successful query before enumerating or deleting directories.
    private static DocumentFile[] children(DocumentFile parent) throws FsError {
        if (!parent.isDirectory()) throw new FsError(OsConstants.ENOTDIR);
        Uri uri = parent.getUri();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(uri,
                DocumentsContract.getDocumentId(uri));
        java.util.HashSet<String> expected = new java.util.HashSet<>();
        try (Cursor cursor = context().getContentResolver().query(children,
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},
                null, null, null)) {
            if (cursor == null) throw new FsError(OsConstants.EIO);
            if (cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING, false))
                throw new FsError(OsConstants.EAGAIN);
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                if (id == null || !expected.add(id)) throw new FsError(OsConstants.EIO);
            }
        }
        DocumentFile[] actual = parent.listFiles();
        for (DocumentFile doc : actual) {
            if (!expected.remove(DocumentsContract.getDocumentId(doc.getUri()))) {
                throw new FsError(OsConstants.EIO);
            }
        }
        if (!expected.isEmpty()) throw new FsError(OsConstants.EIO);
        return actual;
    }

    private static DocumentFile child(DocumentFile parent, String name) throws FsError {
        if (!parent.isDirectory()) throw new FsError(OsConstants.ENOTDIR);
        DocumentFile found = null;
        for (DocumentFile doc : children(parent)) {
            if (name.equals(doc.getName())) {
                if (found != null) throw new FsError(OsConstants.EIO);
                found = doc;
            }
        }
        return found;
    }

    private static int errno(Exception e) {
        if (e instanceof FsError) return ((FsError) e).errno;
        if (e instanceof android.system.ErrnoException) return ((android.system.ErrnoException) e).errno;
        if (e instanceof SecurityException) return OsConstants.EACCES;
        if (e instanceof UnsupportedOperationException) return OsConstants.EOPNOTSUPP;
        if (e instanceof java.io.FileNotFoundException) return OsConstants.ENOENT;
        Log.w(TAG, "Document operation failed", e);
        return OsConstants.EIO;
    }

    private static byte[][] listNames(byte[] path) throws FsError {
            DocumentFile dir = new Path(path).file(false);
            if (!dir.isDirectory()) throw new FsError(OsConstants.ENOTDIR);
            if (!dir.canRead()) throw new FsError(OsConstants.EACCES);
            List<byte[]> names = new ArrayList<>();
            names.add(new byte[]{'.'});
            names.add(new byte[]{'.', '.'});
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (DocumentFile doc : children(dir)) {
                String name = doc.getName();
                if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")
                        || name.indexOf('/') >= 0 || name.indexOf('\0') >= 0 || !seen.add(name)) {
                    throw new FsError(OsConstants.EIO);
                }
                names.add(name.getBytes(StandardCharsets.UTF_8));
            }
            return names.toArray(new byte[0][]);
    }

    public static byte[][] list(byte[] path) {
        try { return listNames(path); }
        catch (Exception e) { errno(e); return null; }
    }

    // First row carries a fixed-width big-endian errno; subsequent rows are names.
    public static byte[][] listForNative(byte[] path) {
        try {
            byte[][] names = listNames(path);
            byte[][] result = new byte[names.length + 1][];
            result[0] = new byte[4];
            System.arraycopy(names, 0, result, 1, names.length);
            return result;
        } catch (Exception e) {
            int error = errno(e);
            return new byte[][]{new byte[]{(byte)(error >>> 24), (byte)(error >>> 16),
                    (byte)(error >>> 8), (byte)error}};
        }
    }

    // [status, directory, read, write, byte length, mtime seconds]
    public static long[] stat(byte[] path) {
        try {
            DocumentFile doc = new Path(path).file(false);
            if (!doc.exists()) throw new FsError(OsConstants.ENOENT);
            if (!doc.isDirectory() && !doc.isFile()) throw new FsError(OsConstants.EOPNOTSUPP);
            return new long[]{0, doc.isDirectory() ? 1 : 0,
                    doc.canRead() ? 1 : 0, doc.canWrite() ? 1 : 0,
                    doc.length(), doc.lastModified() / 1000};
        } catch (Exception e) {
            return new long[]{-errno(e)};
        }
    }

    public static void resolution(int width, int height) {
        com.max2idea.android.limbo.jni.VMExecutor.onVMResolutionChanged(width, height);
    }

    /** Transfer ownership of a seekable disk fd to QEMU. Never create an
     * arbitrary URI or pretend that an unavailable direct-I/O mode works. */
    public static int openDisk(byte[] path, int flags) {
        try {
            String decoded = FileUtils.decodeDocumentFilePath(new String(path, StandardCharsets.UTF_8));
            if (!decoded.startsWith("content://")) throw new FsError(OsConstants.EINVAL);
            Uri uri = Uri.parse(decoded);
            boolean write = (flags & OsConstants.O_ACCMODE) != OsConstants.O_RDONLY;
            if ((flags & OsConstants.O_EXCL) != 0)
                throw new FsError(OsConstants.EINVAL);
            // The resolver enforces effective document and ancestor-tree grants.
            // Exact URI equality would incorrectly reject documents created in
            // a persisted tree. The native caller cannot bypass provider access.
            try (ParcelFileDescriptor fd = context().getContentResolver().openFileDescriptor(uri, write ? "rw" : "r")) {
                if (fd == null) throw new FsError(OsConstants.EIO);
                Os.lseek(fd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
                if (write && (flags & OsConstants.O_TRUNC) != 0)
                    Os.ftruncate(fd.getFileDescriptor(), 0);
                if (write && (flags & OsConstants.O_APPEND) != 0) {
                    int previous = Os.fcntlInt(fd.getFileDescriptor(), OsConstants.F_GETFL, 0);
                    Os.fcntlInt(fd.getFileDescriptor(), OsConstants.F_SETFL, previous | OsConstants.O_APPEND);
                }
                return fd.detachFd();
            }
        } catch (Exception e) { return -errno(e); }
    }

    public static int open(byte[] path, int flags) {
        try {
            Path p = new Path(path);
            int access = flags & OsConstants.O_ACCMODE;
            boolean write = access != OsConstants.O_RDONLY;
            boolean create = (flags & OsConstants.O_CREAT) != 0;
            DocumentFile parent = p.parent(write || create);
            DocumentFile doc = child(parent, p.leaf());
            if (doc == null) {
                if (!create || !write) throw new FsError(OsConstants.ENOENT);
                doc = parent.createFile("application/octet-stream", p.leaf());
                if (doc == null) throw new FsError(OsConstants.EIO);
                if (!p.leaf().equals(doc.getName())) {
                    doc.delete();
                    throw new FsError(OsConstants.EINVAL);
                }
            } else if (create && (flags & OsConstants.O_EXCL) != 0) {
                throw new FsError(OsConstants.EEXIST);
            }
            if (!doc.isFile()) throw new FsError(OsConstants.EISDIR);
            try (ParcelFileDescriptor fd = context().getContentResolver().openFileDescriptor(
                    doc.getUri(), write ? "rw" : "r")) {
                if (fd == null) throw new FsError(OsConstants.EIO);
                // Reject pipes or streamed documents: vvfat requires random access.
                Os.lseek(fd.getFileDescriptor(), 0, OsConstants.SEEK_SET);
                if (write && (flags & OsConstants.O_TRUNC) != 0) {
                    Os.ftruncate(fd.getFileDescriptor(), 0);
                }
                if (write && (flags & OsConstants.O_APPEND) != 0) {
                    int previous = Os.fcntlInt(fd.getFileDescriptor(), OsConstants.F_GETFL, 0);
                    Os.fcntlInt(fd.getFileDescriptor(), OsConstants.F_SETFL, previous | OsConstants.O_APPEND);
                }
                return fd.detachFd();
            }
        } catch (Exception e) {
            return -errno(e);
        }
    }

    public static int mkdir(byte[] path) {
        try {
            Path p = new Path(path);
            DocumentFile parent = p.parent(true);
            if (child(parent, p.leaf()) != null) throw new FsError(OsConstants.EEXIST);
            DocumentFile doc = parent.createDirectory(p.leaf());
            if (doc == null) throw new FsError(OsConstants.EIO);
            if (!p.leaf().equals(doc.getName())) {
                doc.delete();
                throw new FsError(OsConstants.EINVAL);
            }
            return 0;
        } catch (Exception e) { return -errno(e); }
    }

    public static int remove(byte[] path, boolean directory) {
        try {
            Path p = new Path(path);
            p.leaf(); // never remove the selected root
            DocumentFile doc = p.file(true);
            if (directory != doc.isDirectory()) {
                throw new FsError(directory ? OsConstants.ENOTDIR : OsConstants.EISDIR);
            }
            if (directory) {
                if (children(doc).length != 0) throw new FsError(OsConstants.ENOTEMPTY);
                // SAF providers may recursively delete even after an empty listing.
                // No generic nonrecursive rmdir guarantee exists.
                throw new FsError(OsConstants.EOPNOTSUPP);
            }
            if (!doc.delete()) throw new FsError(OsConstants.EACCES);
            return 0;
        } catch (Exception e) { return -errno(e); }
    }

    private static int documentFlags(Uri uri) throws FsError {
        try (Cursor cursor = context().getContentResolver().query(uri,
                new String[]{DocumentsContract.Document.COLUMN_FLAGS}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst() || cursor.isNull(0)) {
                throw new FsError(OsConstants.EIO);
            }
            return cursor.getInt(0);
        }
    }

    private static Uri treeDocument(Uri tree, Uri result) throws FsError {
        if (result == null || !tree.getAuthority().equals(result.getAuthority())) {
            throw new FsError(OsConstants.EIO);
        }
        return DocumentsContract.buildDocumentUriUsingTree(tree,
                DocumentsContract.getDocumentId(result));
    }

    private static boolean sameDocument(DocumentFile doc, Uri uri) {
        return doc != null && doc.getUri().getAuthority().equals(uri.getAuthority())
                && DocumentsContract.getDocumentId(doc.getUri())
                    .equals(DocumentsContract.getDocumentId(uri));
    }

    /**
     * SAF has no atomic replace contract. A provider move can preserve the
     * original name across directories; changing both directory and name
     * requires two operations, with best-effort rollback on failure.
     */
    public static synchronized int rename(byte[] from, byte[] to) {
        try {
            Path src = new Path(from), dst = new Path(to);
            if (!src.tree.equals(dst.tree)) throw new FsError(OsConstants.EXDEV);
            DocumentFile sp = src.parent(true), dp = dst.parent(true);
            DocumentFile doc = src.file(true);
            String oldName = src.leaf(), newName = dst.leaf();
            boolean sameParent = sp.getUri().equals(dp.getUri());
            if (sameParent && oldName.equals(newName)) return 0;
            // Never delete or overwrite an existing destination using SAF.
            if (child(dp, newName) != null) throw new FsError(OsConstants.EEXIST);
            if (doc.isDirectory() && dst.parts.size() > src.parts.size()
                    && dst.parts.subList(0, src.parts.size()).equals(src.parts)) {
                throw new FsError(OsConstants.EINVAL);
            }
            int flags = documentFlags(doc.getUri());
            if (!oldName.equals(newName)
                    && (flags & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) == 0) {
                throw new FsError(OsConstants.EOPNOTSUPP);
            }
            if (sameParent) {
                Uri renamed = treeDocument(src.tree, DocumentsContract.renameDocument(
                        context().getContentResolver(), doc.getUri(), newName));
                if (!sameDocument(child(dp, newName), renamed)) {
                    throw new FsError(OsConstants.EIO);
                }
                return 0;
            }
            if ((flags & DocumentsContract.Document.FLAG_SUPPORTS_MOVE) == 0) {
                throw new FsError(OsConstants.EOPNOTSUPP);
            }
            if (child(dp, oldName) != null) throw new FsError(OsConstants.EEXIST);
            Uri moved = treeDocument(src.tree, DocumentsContract.moveDocument(
                    context().getContentResolver(), doc.getUri(), sp.getUri(), dp.getUri()));
            if (!sameDocument(child(dp, oldName), moved)) throw new FsError(OsConstants.EIO);
            if (oldName.equals(newName)) return 0;

            try {
                if (child(dp, newName) != null) throw new FsError(OsConstants.EEXIST);
                Uri renamed = treeDocument(src.tree, DocumentsContract.renameDocument(
                        context().getContentResolver(), moved, newName));
                if (!sameDocument(child(dp, newName), renamed)) throw new FsError(OsConstants.EIO);
                return 0;
            } catch (Exception failure) {
                // If the provider still exposes the moved source by its old
                // name, try to restore it. Never remove another document.
                try {
                    if (sameDocument(child(dp, oldName), moved) && child(sp, oldName) == null) {
                        Uri restored = treeDocument(src.tree, DocumentsContract.moveDocument(
                                context().getContentResolver(), moved, dp.getUri(), sp.getUri()));
                        if (!sameDocument(child(sp, oldName), restored)) {
                            Log.w(TAG, "Shared-tree move rollback could not be verified");
                        }
                    } else {
                        Log.w(TAG, "Shared-tree move rollback not safe");
                    }
                } catch (Exception rollback) {
                    Log.w(TAG, "Shared-tree move rollback failed; original data was not deleted", rollback);
                }
                throw failure;
            }
        } catch (Exception e) { return -errno(e); }
    }
}

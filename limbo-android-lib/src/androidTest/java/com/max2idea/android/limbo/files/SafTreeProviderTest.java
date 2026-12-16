package com.max2idea.android.limbo.files;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.OsConstants;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SafTreeProviderTest {
    private Context context;
    private Uri tree;
    private String prefix;
    private String folder;
    private static final int RW = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    @Before public void grant() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String authority = context.getPackageName() + ".saf-fixture";
        org.junit.Assume.assumeNotNull(context.getPackageManager().resolveContentProvider(authority, 0));
        tree = DocumentsContract.buildTreeDocumentUri(authority, "root");
        assertFalse(SafTreeBridge.canAccess(tree.toString()));
        context.grantUriPermission(context.getPackageName(), tree, RW
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        Intent result = new Intent().setData(tree).addFlags(RW | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        assertEquals(tree.toString(), SafTreeBridge.takeTree(context, result));
        assertTrue(SafTreeBridge.canAccess(tree.toString()));
        prefix = SafTreeBridge.nativePath(tree.toString());
        folder = "case-" + UUID.randomUUID();
        assertEquals(0, SafTreeBridge.mkdir(path("")));
        assertEquals(0, SafTreeBridge.mkdir(path("a")));
        assertEquals(0, SafTreeBridge.mkdir(path("b")));
    }

    private static void deleteFixture(java.io.File file) {
        java.io.File[] children = file.listFiles();
        if (children != null) for (java.io.File child : children) deleteFixture(child);
        if (file.exists()) assertTrue("Cannot clean fixture " + file, file.delete());
    }

    @After public void release() {
        if (context != null && folder != null) {
            deleteFixture(new java.io.File(new java.io.File(context.getCacheDir(), "saf-provider-fixture"), folder));
        }
        if (context != null && tree != null) {
            if (SafTreeBridge.canAccess(tree.toString())) {
                context.getContentResolver().releasePersistableUriPermission(tree, RW);
            }
            context.revokeUriPermission(tree, RW);
        }
    }

    private byte[] path(String suffix) {
        return (prefix + "/" + folder + (suffix.isEmpty() ? "" : "/" + suffix))
                .getBytes(StandardCharsets.UTF_8);
    }

    private void write(String path, String value) throws Exception {
        int fd = SafTreeBridge.open(path(path), OsConstants.O_CREAT | OsConstants.O_RDWR | OsConstants.O_TRUNC);
        assertTrue("open failed: " + fd, fd >= 0);
        try (ParcelFileDescriptor p = ParcelFileDescriptor.adoptFd(fd)) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            assertEquals(bytes.length, Os.write(p.getFileDescriptor(), bytes, 0, bytes.length));
        }
    }

    private String read(String path) throws Exception {
        int fd = SafTreeBridge.open(path(path), OsConstants.O_RDONLY);
        assertTrue("open failed: " + fd, fd >= 0);
        try (ParcelFileDescriptor p = ParcelFileDescriptor.adoptFd(fd)) {
            byte[] bytes = new byte[64];
            int n = Os.read(p.getFileDescriptor(), bytes, 0, bytes.length);
            return new String(bytes, 0, Math.max(0, n), StandardCharsets.UTF_8);
        }
    }

    @Test public void moveAndRenamePreserveData() throws Exception {
        write("a/payload", "hello");
        assertEquals(0, SafTreeBridge.rename(path("a/payload"), path("b/payload")));
        assertEquals("hello", read("b/payload"));
        assertEquals(-OsConstants.ENOENT, SafTreeBridge.stat(path("a/payload"))[0]);
        assertEquals(0, SafTreeBridge.rename(path("b/payload"), path("a/renamed")));
        assertEquals("hello", read("a/renamed"));
        assertEquals(5, SafTreeBridge.stat(path("a/renamed"))[4]);
        assertTrue(Arrays.stream(SafTreeBridge.list(path("a")))
                .anyMatch(n -> Arrays.equals(n, "renamed".getBytes(StandardCharsets.UTF_8))));
        assertEquals(0, SafTreeBridge.remove(path("a/renamed"), false));
        assertEquals(-OsConstants.EOPNOTSUPP, SafTreeBridge.remove(path("a"), true));
    }

    @Test public void replacementDoesNotDestroyEitherFile() throws Exception {
        write("a/source", "source");
        write("b/target", "target");
        assertEquals(-OsConstants.EEXIST, SafTreeBridge.rename(path("a/source"), path("b/target")));
        assertEquals("source", read("a/source"));
        assertEquals("target", read("b/target"));
    }

    @Test public void unsupportedMoveAndRollback() throws Exception {
        write("a/immovable", "untouched");
        assertEquals(-OsConstants.EOPNOTSUPP,
                SafTreeBridge.rename(path("a/immovable"), path("b/immovable")));
        assertEquals("untouched", read("a/immovable"));
        write("a/failrename", "rollback");
        assertTrue(SafTreeBridge.rename(path("a/failrename"), path("b/other")) < 0);
        assertEquals("rollback", read("a/failrename"));
        assertEquals(-OsConstants.ENOENT, SafTreeBridge.stat(path("b/failrename"))[0]);
        assertEquals(-OsConstants.ENOTEMPTY, SafTreeBridge.remove(path("a"), true));
    }

    @Test public void listErrorsArePreserved() throws Exception {
        byte[][] missing = SafTreeBridge.listForNative(path("missing"));
        assertEquals(1, missing.length);
        assertEquals(OsConstants.ENOENT, java.nio.ByteBuffer.wrap(missing[0]).getInt());
        write("a/file", "test");
        byte[][] notDirectory = SafTreeBridge.listForNative(path("a/file"));
        assertEquals(OsConstants.ENOTDIR, java.nio.ByteBuffer.wrap(notDirectory[0]).getInt());
        byte[][] valid = SafTreeBridge.listForNative(path("a"));
        assertEquals(0, java.nio.ByteBuffer.wrap(valid[0]).getInt());
    }

    @Test public void revokedGrantFailsClosed() {
        context.getContentResolver().releasePersistableUriPermission(tree, RW);
        assertFalse(SafTreeBridge.canAccess(tree.toString()));
        assertEquals(-OsConstants.EACCES, SafTreeBridge.stat(path("a"))[0]);
    }
}

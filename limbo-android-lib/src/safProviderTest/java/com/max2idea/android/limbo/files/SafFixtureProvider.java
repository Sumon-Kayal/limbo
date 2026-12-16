package com.max2idea.android.limbo.files;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Private-cache fixture used only by the provider instrumentation build. */
public final class SafFixtureProvider extends DocumentsProvider {
    private static final String[] DOC_COLUMNS = {
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
    };
    private File root;

    @Override public boolean onCreate() {
        root = new File(getContext().getCacheDir(), "saf-provider-fixture");
        return root.isDirectory() || root.mkdirs();
    }

    private File file(String id) throws FileNotFoundException {
        try {
            File f = id.equals("root") ? root : new File(root, id);
            String path = f.getCanonicalPath(), base = root.getCanonicalPath();
            if (!path.equals(base) && !path.startsWith(base + File.separator)) {
                throw new FileNotFoundException("Outside fixture");
            }
            if (!f.exists()) throw new FileNotFoundException(id);
            return f;
        } catch (IOException e) {
            throw new FileNotFoundException(id);
        }
    }

    private String id(File f) {
        return f.equals(root) ? "root" : f.getPath().substring(root.getPath().length() + 1);
    }

    private File destination(File dir, String name) throws FileNotFoundException {
        if (name.isEmpty() || name.equals(".") || name.equals("..")
                || name.contains("/") || name.indexOf('\0') >= 0) {
            throw new FileNotFoundException("Invalid name");
        }
        File out = new File(dir, name);
        if (out.exists()) throw new FileNotFoundException("Destination exists");
        return out;
    }

    private void row(MatrixCursor cursor, File f) {
        MatrixCursor.RowBuilder row = cursor.newRow();
        int flags = f.isDirectory() ? Document.FLAG_DIR_SUPPORTS_CREATE
                : Document.FLAG_SUPPORTS_WRITE;
        if (!f.equals(root)) {
            flags |= Document.FLAG_SUPPORTS_DELETE;
            // Files prefixed immovable/immutable exercise providers without
            // move/rename capability. Files prefixed failrename advertise
            // rename support but deliberately fail the operation.
            if (!f.getName().startsWith("immovable")) flags |= Document.FLAG_SUPPORTS_MOVE;
            if (!f.getName().startsWith("immutable")) flags |= Document.FLAG_SUPPORTS_RENAME;
        }
        for (String col : cursor.getColumnNames()) {
            switch (col) {
                case Document.COLUMN_DOCUMENT_ID: row.add(id(f)); break;
                case Document.COLUMN_DISPLAY_NAME: row.add(f.equals(root) ? "Fixture" : f.getName()); break;
                case Document.COLUMN_MIME_TYPE: row.add(f.isDirectory() ? Document.MIME_TYPE_DIR : "application/octet-stream"); break;
                case Document.COLUMN_FLAGS: row.add(flags); break;
                case Document.COLUMN_SIZE: row.add(f.length()); break;
                case Document.COLUMN_LAST_MODIFIED: row.add(f.lastModified()); break;
                default: row.add(null);
            }
        }
    }

    @Override public Cursor queryRoots(String[] projection) {
        String[] columns = projection != null ? projection : new String[]{
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS
        };
        MatrixCursor c = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = c.newRow();
        for (String col : columns) {
            switch (col) {
                case Root.COLUMN_ROOT_ID: case Root.COLUMN_DOCUMENT_ID: row.add("root"); break;
                case Root.COLUMN_TITLE: row.add("Limbo SAF test fixture"); break;
                case Root.COLUMN_FLAGS: row.add(Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD); break;
                default: row.add(null);
            }
        }
        return c;
    }

    @Override public Cursor queryDocument(String documentId, String[] projection)
            throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        row(c, file(documentId));
        return c;
    }

    @Override public Cursor queryChildDocuments(String parentId, String[] projection,
            String sortOrder) throws FileNotFoundException {
        File[] children = file(parentId).listFiles();
        if (children == null) throw new FileNotFoundException(parentId);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        for (File child : children) row(c, child);
        return c;
    }

    @Override public boolean isChildDocument(String parentId, String documentId) {
        try {
            String p = file(parentId).getCanonicalPath(), d = file(documentId).getCanonicalPath();
            return d.startsWith(p + File.separator);
        } catch (IOException e) { return false; }
    }

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode,
            CancellationSignal signal) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode));
    }

    @Override public String createDocument(String parentId, String mime, String name)
            throws FileNotFoundException {
        File f = destination(file(parentId), name);
        try {
            boolean made = Document.MIME_TYPE_DIR.equals(mime) ? f.mkdir() : f.createNewFile();
            if (!made) throw new IOException("Creation failed");
            return id(f);
        } catch (IOException e) { throw new FileNotFoundException(name); }
    }

    @Override public void deleteDocument(String documentId) throws FileNotFoundException {
        File f = file(documentId);
        if (f.equals(root) || !f.delete()) throw new FileNotFoundException(documentId);
    }

    @Override public String renameDocument(String documentId, String name)
            throws FileNotFoundException {
        File f = file(documentId);
        if (f.getName().startsWith("failrename") || f.getName().startsWith("immutable"))
            throw new FileNotFoundException("Fixture refuses rename");
        File out = destination(f.getParentFile(), name);
        if (!f.renameTo(out)) throw new FileNotFoundException(name);
        return id(out);
    }

    @Override public String moveDocument(String documentId, String sourceParentId,
            String targetParentId) throws FileNotFoundException {
        File f = file(documentId);
        if (!f.getParentFile().equals(file(sourceParentId))
                || f.getName().startsWith("immovable")) throw new FileNotFoundException(documentId);
        File out = destination(file(targetParentId), f.getName());
        if (!f.renameTo(out)) throw new FileNotFoundException(documentId);
        return id(out);
    }
}

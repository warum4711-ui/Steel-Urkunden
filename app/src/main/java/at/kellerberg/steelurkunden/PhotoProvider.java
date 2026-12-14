package at.kellerberg.steelurkunden;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/** Minimaler Provider, damit die Kamera-App das Foto direkt in den App-Cache schreiben kann. */
public class PhotoProvider extends ContentProvider {
    public static final String AUTHORITY = "at.kellerberg.steelurkunden.photo";

    public static File photoFile(android.content.Context c) {
        return new File(c.getCacheDir(), "stage_photo.jpg");
    }

    public static File shareFile(android.content.Context c, String name) {
        File d = new File(c.getCacheDir(), "share");
        d.mkdirs();
        return new File(d, name.replaceAll("[^A-Za-z0-9._ -]", "_"));
    }

    private File fileFor(Uri uri) {
        java.util.List<String> seg = uri.getPathSegments();
        if (seg.size() >= 2 && "share".equals(seg.get(0))) return shareFile(getContext(), seg.get(seg.size() - 1));
        return photoFile(getContext());
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        int m = ParcelFileDescriptor.MODE_READ_ONLY;
        if (mode != null && mode.contains("w")) {
            m = ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE;
        }
        return ParcelFileDescriptor.open(f, m);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = fileFor(uri);
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }

    @Override
    public String getType(Uri uri) {
        String n = fileFor(uri).getName().toLowerCase();
        if (n.endsWith(".csv")) return "text/csv";
        if (n.endsWith(".pdf")) return "application/pdf";
        return "image/jpeg";
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}

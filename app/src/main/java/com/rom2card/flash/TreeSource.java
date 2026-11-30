package com.rom2card.flash;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import com.rom2card.core.InputSource;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通过 SAF 遍历用户选择的线刷包目录。 */
public final class TreeSource implements InputSource {

    private final ContentResolver cr;
    private final Uri treeUri;
    private final Map<String, Uri> files = new LinkedHashMap<>();

    public TreeSource(ContentResolver cr, Uri treeUri) {
        this.cr = cr;
        this.treeUri = treeUri;
    }

    public void scan() throws IOException {
        files.clear();
        String rootId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri root = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId);
        walk(root, "", 0);
    }

    private void walk(Uri dirUri, String rel, int depth) {
        if (depth > 8) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, DocumentsContract.getDocumentId(dirUri));
        Cursor c = null;
        try {
            c = cr.query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
            while (c != null && c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (name == null) continue;
                String r = rel.isEmpty() ? name : rel + "/" + name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    walk(DocumentsContract.buildDocumentUriUsingTree(treeUri, id), r, depth + 1);
                } else {
                    files.put(r, DocumentsContract.buildDocumentUriUsingTree(treeUri, id));
                }
            }
        } finally {
            if (c != null) c.close();
        }
    }

    public int size() {
        return files.size();
    }

    @Override
    public List<String> listFiles() {
        return new ArrayList<>(files.keySet());
    }

    @Override
    public boolean exists(String path) {
        return files.containsKey(path);
    }

    @Override
    public long size(String path) {
        Uri u = files.get(path);
        if (u == null) return -1;
        try {
            return cr.openAssetFileDescriptor(u, "r").getLength();
        } catch (Exception e) {
            return -1;
        }
    }

    @Override
    public InputStream open(String path) throws IOException {
        Uri u = files.get(path);
        if (u == null) throw new FileNotFoundException(path);
        InputStream in = cr.openInputStream(u);
        if (in == null) throw new IOException("无法打开: " + path);
        return in;
    }

    @Override
    public void close() {
    }
}

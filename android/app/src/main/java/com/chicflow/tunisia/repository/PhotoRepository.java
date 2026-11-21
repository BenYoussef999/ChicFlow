package com.chicflow.tunisia.repository;

import android.content.Context;

import com.chicflow.tunisia.db.DatabaseHelper;
import com.chicflow.tunisia.db.PhotoDao;
import com.chicflow.tunisia.models.PhotoRow;
import com.chicflow.tunisia.sync.SyncManager;
import com.chicflow.tunisia.utils.SessionManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * THE ONLY place where the screens read or change the photo of a clothing item. The picture is saved on the
 * phone first (a private file + a row in SQLite), then sent to the server by the sync, like everything else.
 */
public class PhotoRepository {

    private static PhotoRepository instance;

    private final PhotoDao dao;
    private final SessionManager session;

    public static synchronized void init(Context context) {
        if (instance == null) {
            instance = new PhotoRepository(context.getApplicationContext());
        }
    }

    public static synchronized PhotoRepository getInstance() {
        if (instance == null) {
            throw new IllegalStateException("PhotoRepository.init() was not called (see ChicFlowApp)");
        }
        return instance;
    }

    private PhotoRepository(Context context) {
        this.dao = new PhotoDao(DatabaseHelper.getInstance(context), new File(context.getFilesDir(), "photos"));
        this.session = new SessionManager(context);
    }

    /** The DAO, for the sync engine (it is the PhotoStore). */
    public PhotoDao getDao() {
        return dao;
    }

    /** The picture file of an item (LOCAL id), or null when it has no photo. */
    public File getFile(int localId) {
        PhotoRow row = dao.get(session.getUserId(), localId);
        if (row == null || PhotoRow.PENDING_REMOVE.equals(row.getState()) || row.getFile().isEmpty()) return null;
        File file = dao.fileFor(row.getFile());
        return file.isFile() ? file : null;
    }

    /** Gives the item this picture (a JPEG already made small by PhotoFiles). The file is moved or copied here. */
    public void setPhoto(int localId, File processed) throws IOException {
        int userId = session.getUserId();
        PhotoRow old = dao.get(userId, localId);

        String name = dao.newFileName(userId);
        File target = dao.fileFor(name);
        if (!processed.renameTo(target)) {
            copy(processed, target);
            //noinspection ResultOfMethodCallIgnored
            processed.delete();
        }
        dao.upsert(userId, localId, name, PhotoRow.PENDING_UPLOAD, old == null ? null : old.getSyncedUrl());
        if (old != null && !old.getFile().isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            dao.fileFor(old.getFile()).delete();
        }
        SyncManager.getInstance().requestSync();
    }

    /** Removes the photo of an item. */
    public void removePhoto(int localId) {
        int userId = session.getUserId();
        PhotoRow row = dao.get(userId, localId);
        if (row == null) return;
        if (!row.getFile().isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            dao.fileFor(row.getFile()).delete();
        }
        if (row.getSyncedUrl() == null) {
            dao.delete(userId, localId);                  // the server never had it
        } else {
            dao.upsert(userId, localId, "", PhotoRow.PENDING_REMOVE, row.getSyncedUrl());
            SyncManager.getInstance().requestSync();
        }
    }

    public int countPending() {
        return dao.countPending(session.getUserId());
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        }
    }
}

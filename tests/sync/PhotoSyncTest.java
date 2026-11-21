import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.PhotoRow;
import com.chicflow.tunisia.network.ApiException;
import com.chicflow.tunisia.sync.LocalStore;
import com.chicflow.tunisia.sync.PhotoApi;
import com.chicflow.tunisia.sync.PhotoStore;
import com.chicflow.tunisia.sync.PhotoSync;
import com.chicflow.tunisia.sync.SyncStatus;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests of the photo sync rules with an in-memory phone and an in-memory server (no network, no Android).
 * Run by tests/sync/run_sync_tests.sh.
 */
public class PhotoSyncTest {

    static int passed = 0, failed = 0;

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }

    // ------------------------------------------------------------------ fakes
    static class Items implements LocalStore {
        final Map<Integer, ClothingItem> rows = new LinkedHashMap<>();
        public List<ClothingItem> getAllRows(int userId) { return new ArrayList<>(rows.values()); }
        public void markCreated(int a, int b, int c) { }
        public void markUpdated(int a, int b) { }
        public void linkToRemote(int a, int b) { }
        public void overwriteFromRemote(int a, int b, ClothingItem c) { }
        public void insertFromRemote(int a, ClothingItem c) { }
        public void deleteRow(int a) { }
        ClothingItem add(int local, int remote, String status, String photoUrl) {
            ClothingItem i = new ClothingItem(local, "Item" + local, "shirt", "Blue", 10, photoUrl, "2026-01-01");
            i.setRemoteId(remote);
            i.setSyncStatus(status);
            rows.put(local, i);
            return i;
        }
    }

    static class Store implements PhotoStore {
        final File dir;
        final Map<Integer, PhotoRow> rows = new HashMap<>();
        int counter = 0;
        Store(File dir) { this.dir = dir; }
        public List<PhotoRow> getRows(int userId) { return new ArrayList<>(rows.values()); }
        public void upsert(int u, int l, String f, String s, String url) { rows.put(l, new PhotoRow(u, l, f, s, url)); }
        public void delete(int u, int l) { rows.remove(l); }
        public File fileFor(String name) { return new File(dir, name); }
        public String newFileName(int u) { return "dl" + (++counter) + ".jpg"; }
        File put(int local, String content, String state, String url) throws IOException {
            String name = "f" + local + "_" + (++counter) + ".jpg";
            Files.write(new File(dir, name).toPath(), content.getBytes("UTF-8"));
            upsert(1, local, name, state, url);
            return new File(dir, name);
        }
    }

    static class Server implements PhotoApi {
        final Map<Integer, String> photos = new HashMap<>();   // remote item id -> content
        final Map<Integer, String> tokens = new HashMap<>();
        ApiException failWith = null;                          // thrown by every call when set
        Integer failOnlyFor = null;                            // ... only for this remote id
        int uploads = 0, downloads = 0, deletes = 0, version = 0;

        void maybeFail(int id) throws ApiException {
            if (failWith != null && (failOnlyFor == null || failOnlyFor == id)) throw failWith;
        }
        public String upload(int id, File f) throws ApiException {
            maybeFail(id);
            uploads++;
            try { photos.put(id, new String(Files.readAllBytes(f.toPath()), "UTF-8")); } catch (IOException e) { throw new RuntimeException(e); }
            String t = "tok" + (++version);
            tokens.put(id, t);
            return t;
        }
        public void download(int id, File dest) throws ApiException {
            maybeFail(id);
            downloads++;
            if (!photos.containsKey(id)) throw new ApiException("Photo not found.", 404);
            try { Files.write(dest.toPath(), photos.get(id).getBytes("UTF-8")); } catch (IOException e) { throw new RuntimeException(e); }
        }
        public void delete(int id) throws ApiException {
            maybeFail(id);
            deletes++;
            photos.remove(id);
            tokens.remove(id);
        }
    }

    static String text(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), "UTF-8"); }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("chicflow_photos").toFile();

        // ---------------------------------------------------------------- upload
        System.out.println("\n== Upload ==");
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, null);
            File f = store.put(1, "PIC-A", PhotoRow.PENDING_UPLOAD, null);
            new PhotoSync(items, store, server).sync(1);
            PhotoRow r = store.rows.get(1);
            check("PIC-A".equals(server.photos.get(101)) && server.uploads == 1, "a pending picture is sent to the server item");
            check(r != null && PhotoRow.SYNCED.equals(r.getState()) && "tok1".equals(r.getSyncedUrl()) && f.isFile(), "...the row becomes synced and remembers the server's photo_url, the file stays");
            new PhotoSync(items, store, server).sync(1);
            check(server.uploads == 1 && server.downloads == 0, "a second sync does nothing more (no re-upload, no re-download)");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 0, SyncStatus.PENDING_CREATE, null);
            store.put(1, "PIC", PhotoRow.PENDING_UPLOAD, null);
            new PhotoSync(items, store, server).sync(1);
            check(server.uploads == 0 && PhotoRow.PENDING_UPLOAD.equals(store.rows.get(1).getState()), "an item that is not on the server yet: the picture waits");
            items.rows.get(1).setRemoteId(55); items.rows.get(1).setSyncStatus(SyncStatus.SYNCED);
            new PhotoSync(items, store, server).sync(1);
            check("PIC".equals(server.photos.get(55)), "...and is sent once the item has its server id");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, null);
            store.put(1, "PIC", PhotoRow.PENDING_UPLOAD, null);
            server.failWith = new ApiException("offline", -1);
            boolean threw = false;
            try { new PhotoSync(items, store, server).sync(1); } catch (ApiException e) { threw = e.isNetworkError(); }
            check(threw && PhotoRow.PENDING_UPLOAD.equals(store.rows.get(1).getState()), "no connection: the sync stops, the picture stays pending (nothing lost)");
            server.failWith = new ApiException("Authentication required.", 401);
            threw = false;
            try { new PhotoSync(items, store, server).sync(1); } catch (ApiException e) { threw = e.isAuthError(); }
            check(threw && store.rows.containsKey(1), "an expired login: the sync stops, the picture stays");
            server.failWith = new ApiException("Server error.", 500);
            threw = false;
            try { new PhotoSync(items, store, server).sync(1); } catch (ApiException e) { threw = e.isServerError(); }
            check(threw && store.rows.containsKey(1), "a server error: the sync stops, the picture stays");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, null);
            items.add(2, 102, SyncStatus.SYNCED, null);
            File refused = store.put(1, "BIG", PhotoRow.PENDING_UPLOAD, null);
            store.put(2, "OK", PhotoRow.PENDING_UPLOAD, null);
            server.failWith = new ApiException("The photo is too large.", 413); server.failOnlyFor = 101;
            new PhotoSync(items, store, server).sync(1);
            check(!store.rows.containsKey(1) && !refused.exists(), "a picture the server REFUSES (413) is dropped with its file, so it is not retried for ever");
            check("OK".equals(server.photos.get(102)) && PhotoRow.SYNCED.equals(store.rows.get(2).getState()), "...and the other pictures still go through");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, null);
            store.upsert(1, 1, "missing.jpg", PhotoRow.PENDING_UPLOAD, null);
            new PhotoSync(items, store, server).sync(1);
            check(server.uploads == 0 && !store.rows.containsKey(1), "a pending row whose file vanished is cleaned up without calling the server");
        }

        // ---------------------------------------------------------------- remove
        System.out.println("\n== Remove ==");
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, "tokX");
            server.photos.put(101, "OLD"); server.tokens.put(101, "tokX");
            store.upsert(1, 1, "", PhotoRow.PENDING_REMOVE, "tokX");
            new PhotoSync(items, store, server).sync(1);
            check(!server.photos.containsKey(101) && server.deletes == 1 && !store.rows.containsKey(1), "a removed photo is removed on the server and the row disappears");
            check(server.downloads == 0, "...and the stale photo_url of the item does NOT bring it back in the same sync");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 0, SyncStatus.PENDING_CREATE, null);
            store.upsert(1, 1, "", PhotoRow.PENDING_REMOVE, null);
            new PhotoSync(items, store, server).sync(1);
            check(server.deletes == 0 && !store.rows.containsKey(1), "removing a photo of an item the server never saw: no call at all");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, null);
            store.upsert(1, 1, "", PhotoRow.PENDING_REMOVE, null);
            server.failWith = new ApiException("Item not found.", 404);
            new PhotoSync(items, store, server).sync(1);
            check(!store.rows.containsKey(1), "the server says 404 on a removal: nothing to remove, the row is cleared");
        }

        // ---------------------------------------------------------------- download
        System.out.println("\n== Download ==");
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, "tok7");
            server.photos.put(101, "FROM-OTHER-PHONE"); server.tokens.put(101, "tok7");
            new PhotoSync(items, store, server).sync(1);
            PhotoRow r = store.rows.get(1);
            check(r != null && PhotoRow.SYNCED.equals(r.getState()) && "tok7".equals(r.getSyncedUrl()) && "FROM-OTHER-PHONE".equals(text(store.fileFor(r.getFile()))), "a photo that exists only on the server is downloaded");
            new PhotoSync(items, store, server).sync(1);
            check(server.downloads == 1, "...once (the next sync sees the same photo_url)");
            // changed on another device
            items.rows.get(1).setPhotoUrl("tok8"); server.photos.put(101, "NEW-PIC");
            String oldFile = r.getFile();
            new PhotoSync(items, store, server).sync(1);
            PhotoRow r2 = store.rows.get(1);
            check("NEW-PIC".equals(text(store.fileFor(r2.getFile()))) && "tok8".equals(r2.getSyncedUrl()) && !store.fileFor(oldFile).exists(), "a changed server photo_url: the new picture is downloaded and the old file deleted");
            // removed on another device
            items.rows.get(1).setPhotoUrl(null);
            new PhotoSync(items, store, server).sync(1);
            check(!store.rows.containsKey(1) && !store.fileFor(r2.getFile()).exists(), "the photo was removed on another device: it disappears here too");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, "tok1");
            server.photos.put(101, "SERVER-COPY");
            File mine = store.put(1, "MY-NEW-PIC", PhotoRow.PENDING_UPLOAD, "tok0");
            new PhotoSync(items, store, server).sync(1);
            check("MY-NEW-PIC".equals(server.photos.get(101)) && server.downloads == 0, "a change waiting on the phone wins over the server's picture (last change wins), nothing is downloaded over it");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.PENDING_UPDATE, "tokOld");
            server.photos.put(101, "X");
            new PhotoSync(items, store, server).sync(1);
            check(server.downloads == 0, "an item with its own change still waiting: its photo_url may be out of date, so nothing is downloaded yet");
        }
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.SYNCED, "tok1");           // the server says there is a photo, but the download is refused
            new PhotoSync(items, store, server).sync(1);
            check(!store.rows.containsKey(1), "the server says 404 on a download: no row is created, it is retried at the next sync");
            server.failWith = new ApiException("offline", -1);
            server.photos.put(101, "X");
            boolean threw = false;
            try { new PhotoSync(items, store, server).sync(1); } catch (ApiException e) { threw = true; }
            check(threw && !store.rows.containsKey(1) && dir.listFiles((d, n) -> n.startsWith("dl")).length >= 0, "no connection during a download: the sync stops");
        }

        // ---------------------------------------------------------------- orphans
        System.out.println("\n== Items that disappear ==");
        {
            Items items = new Items(); Store store = new Store(dir); Server server = new Server();
            items.add(1, 101, SyncStatus.PENDING_DELETE, "tok1");
            File f1 = store.put(1, "A", PhotoRow.SYNCED, "tok1");
            File f2 = store.put(2, "B", PhotoRow.SYNCED, "tok2");          // item 2 does not exist any more at all
            new PhotoSync(items, store, server).sync(1);
            check(store.rows.isEmpty() && !f1.exists() && !f2.exists(), "pictures of deleted items (hidden or gone) are removed with their files");
            check(server.downloads == 0 && server.uploads == 0 && server.deletes == 0, "...without any server call (the server deletes the picture with the item)");
        }

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " PHOTO SYNC CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        if (failed > 0) System.exit(1);
    }
}

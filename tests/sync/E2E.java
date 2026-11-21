import com.chicflow.tunisia.models.Brand;
import com.chicflow.tunisia.models.BudgetRow;
import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.models.Outfit;
import com.chicflow.tunisia.models.PlanRow;
import com.chicflow.tunisia.models.Purchase;
import com.chicflow.tunisia.network.*;
import com.chicflow.tunisia.sync.*;
import com.chicflow.tunisia.utils.BudgetMath;
import com.chicflow.tunisia.utils.PurchaseToItem;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class E2E {

    static int passed = 0, failed = 0;
    static String BASE;

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }
    static void section(String t) { System.out.println("\n== " + t + " =="); }

    // ------------------------------------------------------------------ real HTTP transport
    static class HttpTransport implements Transport {
        final String token;
        HttpTransport(String token) { this.token = token; }
        public JSONObject get(String endpoint) throws ApiException { return request("GET", endpoint, null); }
        public JSONObject post(String endpoint, JSONObject body) throws ApiException { return request("POST", endpoint, body); }

        private JSONObject request(String method, String endpoint, JSONObject body) throws ApiException {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(BASE + endpoint).openConnection();
                c.setRequestMethod(method);
                c.setConnectTimeout(5000);
                c.setReadTimeout(20000);
                c.setRequestProperty("Accept", "application/json");
                if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
                if (body != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
                }
                int status = c.getResponseCode();
                InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject json = new JSONObject(sb.toString());
                if (!json.optBoolean("success", false)) throw new ApiException(json.optString("message", "error"), status);
                JSONObject data = json.optJSONObject("data");
                return data != null ? data : new JSONObject();
            } catch (IOException | JSONException e) {
                throw new ApiException("network: " + e, -1);
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ a "phone": in-memory twin of ClothingDao / ItemSql
    static class Phone implements LocalStore {
        static class Row { ClothingItem item; int userId; }
        final List<Row> rows = new ArrayList<>();
        int nextId = 1;

        static ClothingItem copy(ClothingItem i) {
            ClothingItem c = new ClothingItem(i.getId(), i.getName(), i.getCategory(), i.getColor(), i.getPrice(), i.getPhotoUrl(), i.getDateAdded());
            c.setRemoteId(i.getRemoteId()); c.setClientUuid(i.getClientUuid()); c.setSyncStatus(i.getSyncStatus()); c.setVersion(i.getVersion());
            return c;
        }
        Row find(int localId) { for (Row r : rows) if (r.item.getId() == localId) return r; return null; }

        // --- what the screens do (WardrobeRepository -> ClothingDao)
        int add(int userId, String name, String category, String color, double price, String date) {
            ClothingItem item = new ClothingItem(nextId++, name, category, color, price, null, date);
            item.setClientUuid(UUID.randomUUID().toString());
            item.setSyncStatus(SyncStatus.PENDING_CREATE);
            item.setVersion(1);
            Row r = new Row(); r.item = item; r.userId = userId; rows.add(r);
            return item.getId();
        }
        void edit(int localId, String name, double price) {          // UPDATE_LOCAL
            Row r = find(localId);
            if (r == null || SyncStatus.PENDING_DELETE.equals(r.item.getSyncStatus())) return;
            r.item.setName(name); r.item.setPrice(price);
            r.item.setVersion(r.item.getVersion() + 1);
            if (!SyncStatus.PENDING_CREATE.equals(r.item.getSyncStatus())) r.item.setSyncStatus(SyncStatus.PENDING_UPDATE);
        }
        void editCategory(int localId, String category) {
            Row r = find(localId);
            r.item.setCategory(category);
            r.item.setVersion(r.item.getVersion() + 1);
            if (!SyncStatus.PENDING_CREATE.equals(r.item.getSyncStatus())) r.item.setSyncStatus(SyncStatus.PENDING_UPDATE);
        }
        void delete(int localId) {                                    // MARK_DELETED
            Row r = find(localId);
            if (r == null || SyncStatus.PENDING_DELETE.equals(r.item.getSyncStatus())) return;
            r.item.setSyncStatus(SyncStatus.PENDING_DELETE);
            r.item.setVersion(r.item.getVersion() + 1);
        }
        List<ClothingItem> visible(int userId) {
            List<ClothingItem> out = new ArrayList<>();
            for (Row r : rows) if (r.userId == userId && !SyncStatus.PENDING_DELETE.equals(r.item.getSyncStatus())) out.add(copy(r.item));
            return out;
        }
        int pending(int userId) {
            int n = 0;
            for (Row r : rows) if (r.userId == userId && !SyncStatus.SYNCED.equals(r.item.getSyncStatus())) n++;
            return n;
        }
        ClothingItem byName(int userId, String name) {
            for (ClothingItem i : visible(userId)) if (name.equals(i.getName())) return i;
            return null;
        }
        ClothingItem raw(int localId) { Row r = find(localId); return r == null ? null : copy(r.item); }

        // --- what the sync engine does (LocalStore) : same rules as ItemSql
        public List<ClothingItem> getAllRows(int userId) {
            List<ClothingItem> out = new ArrayList<>();
            for (Row r : rows) if (r.userId == userId) out.add(copy(r.item));
            return out;
        }
        public void markCreated(int localId, int expectedVersion, int remoteId) {
            Row r = find(localId); if (r == null) return;
            r.item.setRemoteId(remoteId);
            if (r.item.getVersion() == expectedVersion) r.item.setSyncStatus(SyncStatus.SYNCED);
            else if (SyncStatus.PENDING_CREATE.equals(r.item.getSyncStatus())) r.item.setSyncStatus(SyncStatus.PENDING_UPDATE);
        }
        public void markUpdated(int localId, int expectedVersion) {
            Row r = find(localId); if (r == null) return;
            if (r.item.getVersion() == expectedVersion && SyncStatus.PENDING_UPDATE.equals(r.item.getSyncStatus())) r.item.setSyncStatus(SyncStatus.SYNCED);
        }
        public void linkToRemote(int localId, int remoteId) {
            Row r = find(localId); if (r == null) return;
            r.item.setRemoteId(remoteId);
            if (SyncStatus.PENDING_CREATE.equals(r.item.getSyncStatus())) r.item.setSyncStatus(SyncStatus.PENDING_UPDATE);
        }
        public void overwriteFromRemote(int localId, int expectedVersion, ClothingItem remote) {
            Row r = find(localId); if (r == null) return;
            if (r.item.getVersion() != expectedVersion || !SyncStatus.SYNCED.equals(r.item.getSyncStatus())) return;
            r.item.setRemoteId(remote.getRemoteId()); r.item.setName(remote.getName()); r.item.setCategory(remote.getCategory());
            r.item.setColor(remote.getColor()); r.item.setPrice(remote.getPrice()); r.item.setPhotoUrl(remote.getPhotoUrl()); r.item.setDateAdded(remote.getDateAdded());
        }
        public void insertFromRemote(int userId, ClothingItem remote) {
            ClothingItem item = copy(remote);
            item.setId(nextId++);
            if (item.getClientUuid() == null) item.setClientUuid(UUID.randomUUID().toString());
            item.setSyncStatus(SyncStatus.SYNCED); item.setVersion(1);
            Row r = new Row(); r.item = item; r.userId = userId; rows.add(r);
        }
        public void deleteRow(int localId) {
            Row r = find(localId);
            if (r != null) rows.remove(r);
            for (OutRow o : outRows) o.links.remove(localId);          // DELETE_LINKS_OF_ITEM
        }

        // ============================================================ outfits (twin of OutfitSql / OutfitDao)
        static class OutRow { Outfit outfit; int userId; final Set<Integer> links = new LinkedHashSet<>(); }
        final List<OutRow> outRows = new ArrayList<>();
        int nextOutfitId = 1;

        OutRow outFind(int id) { for (OutRow r : outRows) if (r.outfit.getId() == id) return r; return null; }
        boolean itemVisible(int itemId) { Row r = find(itemId); return r != null && !SyncStatus.PENDING_DELETE.equals(r.item.getSyncStatus()); }
        List<Integer> visibleLinks(OutRow r) {
            List<Integer> out = new ArrayList<>();
            for (int id : new TreeSet<>(r.links)) if (itemVisible(id)) out.add(id);
            return out;
        }
        Outfit outCopy(OutRow r) {
            Outfit o = new Outfit(r.outfit.getId(), r.outfit.getName(), r.outfit.getOccasion(), r.outfit.getExplanation(),
                    r.outfit.getSource(), r.outfit.isFavorite(), visibleLinks(r));
            o.setRemoteId(r.outfit.getRemoteId()); o.setClientUuid(r.outfit.getClientUuid());
            o.setSyncStatus(r.outfit.getSyncStatus()); o.setVersion(r.outfit.getVersion());
            return o;
        }

        // --- what the screens do
        int addOutfit(int userId, String name, String occasion, boolean fav, int... itemIds) {
            Outfit o = new Outfit(nextOutfitId++, name, occasion, "explanation of " + name, Outfit.SOURCE_RULES, fav, new ArrayList<Integer>());
            o.setClientUuid(UUID.randomUUID().toString()); o.setSyncStatus(SyncStatus.PENDING_CREATE); o.setVersion(1);
            OutRow r = new OutRow(); r.outfit = o; r.userId = userId;
            for (int i : itemIds) r.links.add(i);
            outRows.add(r);
            return o.getId();
        }
        void setFavorite(int outfitId, boolean fav) {                    // UPDATE_FAVORITE
            OutRow r = outFind(outfitId);
            if (r == null || SyncStatus.PENDING_DELETE.equals(r.outfit.getSyncStatus())) return;
            r.outfit.setFavorite(fav);
            r.outfit.setVersion(r.outfit.getVersion() + 1);
            if (!SyncStatus.PENDING_CREATE.equals(r.outfit.getSyncStatus())) r.outfit.setSyncStatus(SyncStatus.PENDING_UPDATE);
        }
        void deleteOutfit(int userId, int outfitId) { outputsMarkDeleted(userId, outfitId); }
        void outputsMarkDeleted(int userId, int outfitId) {              // MARK_DELETED
            OutRow r = outFind(outfitId);
            if (r == null || r.userId != userId || SyncStatus.PENDING_DELETE.equals(r.outfit.getSyncStatus())) return;
            r.outfit.setSyncStatus(SyncStatus.PENDING_DELETE);
            r.outfit.setVersion(r.outfit.getVersion() + 1);
        }
        List<Outfit> visibleOutfits(int userId) {                        // SELECT_VISIBLE
            List<Outfit> out = new ArrayList<>();
            for (OutRow r : outRows) {
                if (r.userId == userId && !SyncStatus.PENDING_DELETE.equals(r.outfit.getSyncStatus()) && !visibleLinks(r).isEmpty()) out.add(outCopy(r));
            }
            Collections.reverse(out);
            return out;
        }
        Outfit outfitRaw(int id) { OutRow r = outFind(id); return r == null ? null : outCopy(r); }
        int outfitPending(int userId) {
            int n = 0;
            for (OutRow r : outRows) if (r.userId == userId && !SyncStatus.SYNCED.equals(r.outfit.getSyncStatus())) n++;
            return n;
        }

        // ============================================================ weekly plan (twin of PlanSql / PlanDao)
        static class PlanRec { int userId, day, outfitId, version; String status; }
        final List<PlanRec> planRecs = new ArrayList<>();
        PlanRec planFind(int userId, int day) { for (PlanRec p : planRecs) if (p.userId == userId && p.day == day) return p; return null; }

        void setPlan(int userId, int day, int outfitId) {                // SET_DAY
            PlanRec p = planFind(userId, day);
            if (p == null) { p = new PlanRec(); p.userId = userId; p.day = day; p.version = 1; planRecs.add(p); }
            else p.version++;
            p.outfitId = outfitId; p.status = SyncStatus.PLAN_PENDING_SET;
        }
        void removePlan(int userId, int day) {                           // REMOVE_DAY
            PlanRec p = planFind(userId, day);
            if (p != null && !SyncStatus.PLAN_PENDING_REMOVE.equals(p.status)) { p.status = SyncStatus.PLAN_PENDING_REMOVE; p.version++; }
        }
        /** Local outfit id planned for the day, or null (SELECT_VISIBLE_DAY). */
        Integer plannedOutfit(int userId, int day) {
            PlanRec p = planFind(userId, day);
            if (p == null || SyncStatus.PLAN_PENDING_REMOVE.equals(p.status)) return null;
            OutRow o = outFind(p.outfitId);
            if (o == null || SyncStatus.PENDING_DELETE.equals(o.outfit.getSyncStatus()) || visibleLinks(o).isEmpty()) return null;
            return p.outfitId;
        }
        int planPending(int userId) {
            int n = 0;
            for (PlanRec p : planRecs) if (p.userId == userId && !SyncStatus.SYNCED.equals(p.status)) n++;
            return n;
        }

        // ============================================================ monthly budgets (twin of BudgetSql / BudgetDao)
        static class BudRec { int userId, version; String month, status; double amount; }
        final List<BudRec> budRecs = new ArrayList<>();
        BudRec budFind(int userId, String month) { for (BudRec b : budRecs) if (b.userId == userId && b.month.equals(month)) return b; return null; }

        void setBudget(int userId, String month, double amount) {        // SET_AMOUNT (the repository rounds to cents)
            BudRec b = budFind(userId, month);
            if (b == null) { b = new BudRec(); b.userId = userId; b.month = month; b.version = 1; budRecs.add(b); }
            else b.version++;
            b.amount = Math.round(amount * 100.0) / 100.0; b.status = SyncStatus.BUDGET_PENDING_SET;
        }
        Double budget(int userId, String month) { BudRec b = budFind(userId, month); return b == null ? null : b.amount; }
        int budgetPending(int userId) {
            int n = 0;
            for (BudRec b : budRecs) if (b.userId == userId && !SyncStatus.SYNCED.equals(b.status)) n++;
            return n;
        }
        String budgetStatus(int userId, String month) { BudRec b = budFind(userId, month); return b == null ? null : b.status; }

        // ============================================================ purchases (twin of PurchaseSql / PurchaseDao)
        final List<Purchase> purRows = new ArrayList<>();
        final Map<Integer, Integer> purUser = new HashMap<>();
        int nextPurchaseId = 1;

        static Purchase pcopy(Purchase p) {
            Purchase c = new Purchase(p.getId(), p.getDescription(), p.getAmount(), p.getDate());
            c.setRemoteId(p.getRemoteId()); c.setClientUuid(p.getClientUuid()); c.setSyncStatus(p.getSyncStatus());
            return c;
        }
        Purchase purFind(int localId) { for (Purchase p : purRows) if (p.getId() == localId) return p; return null; }

        int addPurchase(int userId, String description, double amount, String date) {   // the repository rounds to cents
            Purchase p = new Purchase(nextPurchaseId++, description, Math.round(amount * 100.0) / 100.0, date);
            p.setClientUuid(UUID.randomUUID().toString()); p.setSyncStatus(SyncStatus.PENDING_CREATE);
            purRows.add(p); purUser.put(p.getId(), userId);
            return p.getId();
        }
        void deletePurchase(int userId, int localId) {                    // MARK_DELETED
            Purchase p = purFind(localId);
            if (p == null || purUser.get(localId) != userId || SyncStatus.PENDING_DELETE.equals(p.getSyncStatus())) return;
            p.setSyncStatus(SyncStatus.PENDING_DELETE);
        }
        List<Purchase> purchasesOfMonth(int userId, String month) {       // SELECT_MONTH
            List<Purchase> out = new ArrayList<>();
            for (Purchase p : purRows) {
                if (purUser.get(p.getId()) == userId && p.getDate().startsWith(month) && !SyncStatus.PENDING_DELETE.equals(p.getSyncStatus())) out.add(pcopy(p));
            }
            Collections.sort(out, new Comparator<Purchase>() {
                public int compare(Purchase a, Purchase b) {
                    int byDate = b.getDate().compareTo(a.getDate());
                    return byDate != 0 ? byDate : b.getId() - a.getId();
                }
            });
            return out;
        }
        double totalSpent(int userId, String month) {                     // TOTAL_MONTH
            double sum = 0;
            for (Purchase p : purchasesOfMonth(userId, month)) sum += p.getAmount();
            return Math.round(sum * 100.0) / 100.0;
        }
        List<Purchase> allPurchases(int userId) {
            List<Purchase> out = new ArrayList<>();
            for (Purchase p : purRows) if (purUser.get(p.getId()) == userId && !SyncStatus.PENDING_DELETE.equals(p.getSyncStatus())) out.add(pcopy(p));
            return out;
        }
        Purchase purchaseRaw(int localId) { Purchase p = purFind(localId); return p == null ? null : pcopy(p); }
        Purchase purchaseByDescription(int userId, String description) {
            for (Purchase p : allPurchases(userId)) if (description.equals(p.getDescription())) return p;
            return null;
        }
        int purchasePending(int userId) {
            int n = 0;
            for (Purchase p : purRows) if (purUser.get(p.getId()) == userId && !SyncStatus.SYNCED.equals(p.getSyncStatus())) n++;
            return n;
        }

        // ============================================================ Local Style catalog (twin of BrandSql / BrandDao)
        final Map<Integer, Brand> brandRows = new HashMap<>();
        List<Brand> catalog() {                                           // SELECT_ALL: A to Z, case ignored
            List<Brand> out = new ArrayList<>(brandRows.values());
            Collections.sort(out, new Comparator<Brand>() {
                public int compare(Brand a, Brand b) {
                    int byName = a.getName().compareToIgnoreCase(b.getName());
                    return byName != 0 ? byName : a.getId() - b.getId();
                }
            });
            return out;
        }
        Brand brandByName(String name) { for (Brand b : brandRows.values()) if (b.getName().equals(name)) return b; return null; }

        final BrandStore brandStore = new BrandStore() {
            public List<Brand> getAll() { return catalog(); }
            public void upsert(Brand brand) { brandRows.put(brand.getId(), brand); }
            public void deleteRow(int id) { brandRows.remove(id); }
        };

        final BudgetStore budgets = new BudgetPart();
        final PurchaseStore purchases = new PurchasePart();

        class BudgetPart implements BudgetStore {
            public List<BudgetRow> getAllRows(int userId) {
                List<BudgetRow> out = new ArrayList<>();
                for (BudRec b : budRecs) if (b.userId == userId) out.add(new BudgetRow(b.month, b.amount, b.status, b.version));
                Collections.sort(out, new Comparator<BudgetRow>() { public int compare(BudgetRow a, BudgetRow b) { return a.getMonth().compareTo(b.getMonth()); } });
                return out;
            }
            public void markSynced(int userId, String month, int expectedVersion) {
                BudRec b = budFind(userId, month);
                if (b != null && b.version == expectedVersion && SyncStatus.BUDGET_PENDING_SET.equals(b.status)) b.status = SyncStatus.SYNCED;
            }
            public void insertFromRemote(int userId, String month, double amount) {
                BudRec b = new BudRec(); b.userId = userId; b.month = month; b.amount = amount; b.status = SyncStatus.SYNCED; b.version = 1; budRecs.add(b);
            }
            public void overwriteFromRemote(int userId, String month, int expectedVersion, double amount) {
                BudRec b = budFind(userId, month);
                if (b != null && b.version == expectedVersion && SyncStatus.SYNCED.equals(b.status)) b.amount = amount;
            }
            public void deleteSyncedRow(int userId, String month) {
                BudRec b = budFind(userId, month);
                if (b != null && SyncStatus.SYNCED.equals(b.status)) budRecs.remove(b);
            }
        }

        class PurchasePart implements PurchaseStore {
            public List<Purchase> getAllRows(int userId) {
                List<Purchase> out = new ArrayList<>();
                for (Purchase p : purRows) if (purUser.get(p.getId()) == userId) out.add(pcopy(p));
                return out;
            }
            public void markCreated(int localId, int remoteId) {
                Purchase p = purFind(localId); if (p == null) return;
                p.setRemoteId(remoteId);
                if (SyncStatus.PENDING_CREATE.equals(p.getSyncStatus())) p.setSyncStatus(SyncStatus.SYNCED);
            }
            public void linkToRemote(int localId, int remoteId) { markCreated(localId, remoteId); }
            public void overwriteFromRemote(int localId, Purchase remote) {
                Purchase p = purFind(localId);
                if (p == null || !SyncStatus.SYNCED.equals(p.getSyncStatus())) return;
                Purchase n = new Purchase(localId, remote.getDescription(), remote.getAmount(), remote.getDate());
                n.setRemoteId(remote.getRemoteId()); n.setClientUuid(p.getClientUuid()); n.setSyncStatus(SyncStatus.SYNCED);
                purRows.set(purRows.indexOf(p), n);
            }
            public void insertFromRemote(int userId, Purchase remote) {
                Purchase n = new Purchase(nextPurchaseId++, remote.getDescription(), remote.getAmount(), remote.getDate());
                n.setRemoteId(remote.getRemoteId());
                n.setClientUuid(remote.getClientUuid() != null ? remote.getClientUuid() : UUID.randomUUID().toString());
                n.setSyncStatus(SyncStatus.SYNCED);
                purRows.add(n); purUser.put(n.getId(), userId);
            }
            public void deleteRow(int localId) { Purchase p = purFind(localId); if (p != null) purRows.remove(p); }
        }

        final OutfitStore outfits = new OutfitPart();
        final PlanStore plan = new PlanPart();

        class OutfitPart implements OutfitStore {
            public List<Outfit> getAllRows(int userId) {
                List<Outfit> out = new ArrayList<>();
                for (OutRow r : outRows) if (r.userId == userId) out.add(outCopy(r));
                return out;
            }
            public void markDeleted(int userId, int localId) { outputsMarkDeleted(userId, localId); }
            public void markCreated(int localId, int expectedVersion, int remoteId) {
                OutRow r = outFind(localId); if (r == null) return;
                r.outfit.setRemoteId(remoteId);
                if (r.outfit.getVersion() == expectedVersion) r.outfit.setSyncStatus(SyncStatus.SYNCED);
                else if (SyncStatus.PENDING_CREATE.equals(r.outfit.getSyncStatus())) r.outfit.setSyncStatus(SyncStatus.PENDING_UPDATE);
            }
            public void markUpdated(int localId, int expectedVersion) {
                OutRow r = outFind(localId); if (r == null) return;
                if (r.outfit.getVersion() == expectedVersion && SyncStatus.PENDING_UPDATE.equals(r.outfit.getSyncStatus())) r.outfit.setSyncStatus(SyncStatus.SYNCED);
            }
            public void linkToRemote(int localId, int remoteId) {
                OutRow r = outFind(localId); if (r == null) return;
                r.outfit.setRemoteId(remoteId);
                if (SyncStatus.PENDING_CREATE.equals(r.outfit.getSyncStatus())) r.outfit.setSyncStatus(SyncStatus.PENDING_UPDATE);
            }
            public void overwriteFromRemote(int localId, int expectedVersion, Outfit remote, List<Integer> localItemIds) {
                OutRow r = outFind(localId); if (r == null) return;
                if (r.outfit.getVersion() != expectedVersion || !SyncStatus.SYNCED.equals(r.outfit.getSyncStatus())) return;
                Outfit o = new Outfit(localId, remote.getName(), remote.getOccasion(), remote.getExplanation(), remote.getSource(), remote.isFavorite(), new ArrayList<Integer>());
                o.setRemoteId(remote.getRemoteId()); o.setClientUuid(r.outfit.getClientUuid()); o.setSyncStatus(SyncStatus.SYNCED); o.setVersion(r.outfit.getVersion());
                r.outfit = o;
                r.links.clear(); r.links.addAll(localItemIds);
            }
            public void insertFromRemote(int userId, Outfit remote, List<Integer> localItemIds) {
                Outfit o = new Outfit(nextOutfitId++, remote.getName(), remote.getOccasion(), remote.getExplanation(), remote.getSource(), remote.isFavorite(), new ArrayList<Integer>());
                o.setRemoteId(remote.getRemoteId());
                o.setClientUuid(remote.getClientUuid() != null ? remote.getClientUuid() : UUID.randomUUID().toString());
                o.setSyncStatus(SyncStatus.SYNCED); o.setVersion(1);
                OutRow r = new OutRow(); r.outfit = o; r.userId = userId; r.links.addAll(localItemIds);
                outRows.add(r);
            }
            public void deleteRow(int localId) {
                OutRow r = outFind(localId);
                if (r != null) outRows.remove(r);
                for (Iterator<PlanRec> it = planRecs.iterator(); it.hasNext();) if (it.next().outfitId == localId) it.remove();   // DELETE_ROWS_OF_OUTFIT
            }
        }

        class PlanPart implements PlanStore {
            public List<PlanRow> getAllRows(int userId) {
                List<PlanRow> out = new ArrayList<>();
                for (PlanRec p : planRecs) if (p.userId == userId) out.add(new PlanRow(p.day, p.outfitId, p.status, p.version));
                Collections.sort(out, new Comparator<PlanRow>() { public int compare(PlanRow a, PlanRow b) { return a.getDay() - b.getDay(); } });
                return out;
            }
            public void markSynced(int userId, int day, int expectedVersion) {
                PlanRec p = planFind(userId, day);
                if (p != null && p.version == expectedVersion && SyncStatus.PLAN_PENDING_SET.equals(p.status)) p.status = SyncStatus.SYNCED;
            }
            public void deleteIfUnchanged(int userId, int day, int expectedVersion) {
                PlanRec p = planFind(userId, day);
                if (p != null && p.version == expectedVersion) planRecs.remove(p);
            }
            public void deleteRow(int userId, int day) { PlanRec p = planFind(userId, day); if (p != null) planRecs.remove(p); }
            public void insertFromRemote(int userId, int day, int outfitLocalId) {
                PlanRec p = new PlanRec(); p.userId = userId; p.day = day; p.outfitId = outfitLocalId; p.status = SyncStatus.SYNCED; p.version = 1; planRecs.add(p);
            }
            public void overwriteFromRemote(int userId, int day, int expectedVersion, int outfitLocalId) {
                PlanRec p = planFind(userId, day);
                if (p != null && p.version == expectedVersion && SyncStatus.SYNCED.equals(p.status)) p.outfitId = outfitLocalId;
            }
        }
    }

    // ------------------------------------------------------------------ a network that misbehaves on demand
    static class Flaky implements RemoteApi {
        final RemoteApi real;
        boolean offline = false;
        int loseCreateResponses = 0;                  // create reaches the server, the answer is lost
        Runnable afterCreateOnServer = null;          // runs after the server created the item, before the engine hears about it
        Runnable afterUpdateOnServer = null;
        String refuseCreateOfName = null;             // pretend the server answers 422 for this item
        int loseOutfitCreateResponses = 0;
        Runnable afterOutfitCreateOnServer = null;
        String refuseOutfitCreateOfName = null;
        Runnable afterSetPlanOnServer = null;
        Flaky(RemoteApi real) { this.real = real; }

        void down() throws ApiException { if (offline) throw new ApiException("offline", -1); }

        public ClothingItem createItem(ClothingItem item) throws ApiException {
            down();
            if (item.getName().equals(refuseCreateOfName)) throw new ApiException("refused", 422);
            ClothingItem created = real.createItem(item);
            if (loseCreateResponses > 0) { loseCreateResponses--; throw new ApiException("connection lost", -1); }
            if (afterCreateOnServer != null) { Runnable r = afterCreateOnServer; afterCreateOnServer = null; r.run(); }
            return created;
        }
        public void updateItem(ClothingItem item) throws ApiException {
            down();
            real.updateItem(item);
            if (afterUpdateOnServer != null) { Runnable r = afterUpdateOnServer; afterUpdateOnServer = null; r.run(); }
        }
        public void deleteItem(int remoteId) throws ApiException { down(); real.deleteItem(remoteId); }
        public List<ClothingItem> pullItems() throws ApiException { down(); return real.pullItems(); }

        public Outfit createOutfit(Outfit outfit, List<Integer> serverItemIds) throws ApiException {
            down();
            if (outfit.getName().equals(refuseOutfitCreateOfName)) throw new ApiException("refused", 422);
            Outfit created = real.createOutfit(outfit, serverItemIds);
            if (loseOutfitCreateResponses > 0) { loseOutfitCreateResponses--; throw new ApiException("connection lost", -1); }
            if (afterOutfitCreateOnServer != null) { Runnable r = afterOutfitCreateOnServer; afterOutfitCreateOnServer = null; r.run(); }
            return created;
        }
        public void setFavorite(int remoteId, boolean favorite) throws ApiException { down(); real.setFavorite(remoteId, favorite); }
        public void deleteOutfit(int remoteId) throws ApiException { down(); real.deleteOutfit(remoteId); }
        public List<Outfit> pullOutfits() throws ApiException { down(); return real.pullOutfits(); }
        public void setPlan(int day, int outfitRemoteId) throws ApiException {
            down();
            real.setPlan(day, outfitRemoteId);
            if (afterSetPlanOnServer != null) { Runnable r = afterSetPlanOnServer; afterSetPlanOnServer = null; r.run(); }
        }
        public void removePlan(int day) throws ApiException { down(); real.removePlan(day); }
        public List<PlanRow> pullPlan() throws ApiException { down(); return real.pullPlan(); }

        // --- budgets and purchases
        Runnable afterSetBudgetOnServer = null;       // runs after the server stored the budget, before the engine hears about it
        int losePurchaseCreateResponses = 0;          // create reaches the server, the answer is lost
        Runnable afterPurchaseCreateOnServer = null;
        String refusePurchaseCreateOfDescription = null;

        public void setBudget(String month, double amount) throws ApiException {
            down();
            real.setBudget(month, amount);
            if (afterSetBudgetOnServer != null) { Runnable r = afterSetBudgetOnServer; afterSetBudgetOnServer = null; r.run(); }
        }
        public List<BudgetRow> pullBudgets() throws ApiException { down(); return real.pullBudgets(); }
        public Purchase createPurchase(Purchase purchase) throws ApiException {
            down();
            if (purchase.getDescription().equals(refusePurchaseCreateOfDescription)) throw new ApiException("refused", 422);
            Purchase created = real.createPurchase(purchase);
            if (losePurchaseCreateResponses > 0) { losePurchaseCreateResponses--; throw new ApiException("connection lost", -1); }
            if (afterPurchaseCreateOnServer != null) { Runnable r = afterPurchaseCreateOnServer; afterPurchaseCreateOnServer = null; r.run(); }
            return created;
        }
        public void deletePurchase(int remoteId) throws ApiException { down(); real.deletePurchase(remoteId); }
        public List<Purchase> pullPurchases() throws ApiException { down(); return real.pullPurchases(); }
        public List<Brand> pullBrands() throws ApiException { down(); return real.pullBrands(); }
    }

    // ------------------------------------------------------------------ test helpers
    static class User {
        final int id; final String token; final RestRemoteApi api;
        User(int id, String token) { this.id = id; this.token = token; this.api = new RestRemoteApi(new HttpTransport(token)); }
        List<ClothingItem> server() throws ApiException { return api.pullItems(); }
        List<Outfit> serverOutfits() throws ApiException { return api.pullOutfits(); }
        List<PlanRow> serverPlan() throws ApiException { return api.pullPlan(); }
        Outfit serverOutfitByName(String name) throws ApiException {
            for (Outfit o : serverOutfits()) if (name.equals(o.getName())) return o;
            return null;
        }
        ClothingItem serverByName(String name) throws ApiException {
            for (ClothingItem i : server()) if (name.equals(i.getName())) return i;
            return null;
        }
        Purchase serverPurchase0(String description) throws ApiException {
            for (Purchase p : api.pullPurchases()) if (description.equals(p.getDescription())) return p;
            return null;
        }
        int serverCountWithUuid(String uuid) throws ApiException {
            int n = 0; for (ClothingItem i : server()) if (uuid.equals(i.getClientUuid())) n++; return n;
        }
    }

    static User register(String label) throws Exception {
        JSONObject body = new JSONObject();
        body.put("name", label); body.put("email", label.toLowerCase().replace(' ', '_') + "_" + System.nanoTime() + "@example.com"); body.put("password", "secret123");
        JSONObject data = new HttpTransport(null).post("auth/register.php", body);
        if (data.optBoolean("verification_required")) {
            // The server demands the emailed code. The test confirms the email in the database (the code flow itself
            // is tested by backend/tests/otp_test.php), then logs in normally.
            String email = body.getString("email");
            if (!mysql("UPDATE users SET email_verified_at = NOW() WHERE email = '" + email + "'")) {
                throw new IllegalStateException("The server requires email verification and the mysql command cannot confirm the test user. "
                        + "Run  export MYSQL_PWD=yourpassword  first, or set 'require_email_verification' => false in config.php while testing.");
            }
            JSONObject login = new JSONObject();
            login.put("email", email); login.put("password", "secret123");
            data = new HttpTransport(null).post("auth/login.php", login);
        }
        return new User(data.getJSONObject("user").getInt("id"), data.getString("token"));
    }

    static SyncResult sync(Phone phone, User u, RemoteApi api) { return new SyncEngine(phone, phone.outfits, phone.plan, phone.budgets, phone.purchases, phone.brandStore, api).sync(u.id); }
    static SyncResult sync(Phone phone, User u) { return sync(phone, u, u.api); }

    /** Phone and server hold exactly the same items (name, price, category, color, date). */
    static boolean sameAsServer(Phone phone, User u) throws ApiException {
        List<ClothingItem> local = phone.visible(u.id), server = u.server();
        if (local.size() != server.size()) return false;
        Map<Integer, ClothingItem> byRemote = new HashMap<>();
        for (ClothingItem s : server) byRemote.put(s.getRemoteId(), s);
        for (ClothingItem l : local) {
            ClothingItem s = byRemote.get(l.getRemoteId());
            if (s == null || !s.getName().equals(l.getName()) || s.getPrice() != l.getPrice()
                    || !s.getCategory().equals(l.getCategory()) || !s.getColor().equals(l.getColor())
                    || !s.getDateAdded().equals(l.getDateAdded())) return false;
        }
        return true;
    }

    /** "name|occasion|favorite|sorted names of its clothes" for every visible outfit on the phone. */
    static Set<String> localOutfitSignatures(Phone p, int userId) {
        Set<String> out = new TreeSet<>();
        for (Outfit o : p.visibleOutfits(userId)) {
            List<String> names = new ArrayList<>();
            for (int id : o.getItemIds()) names.add(p.raw(id).getName());
            Collections.sort(names);
            out.add(o.getName() + "|" + o.getOccasion() + "|" + o.isFavorite() + "|" + names);
        }
        return out;
    }
    static Set<String> serverOutfitSignatures(User u) throws ApiException {
        Map<Integer, String> itemNames = new HashMap<>();
        for (ClothingItem i : u.server()) itemNames.put(i.getRemoteId(), i.getName());
        Set<String> out = new TreeSet<>();
        for (Outfit o : u.serverOutfits()) {
            List<String> names = new ArrayList<>();
            for (int id : o.getItemIds()) names.add(itemNames.get(id));
            Collections.sort(names);
            out.add(o.getName() + "|" + o.getOccasion() + "|" + o.isFavorite() + "|" + names);
        }
        return out;
    }
    /** Same outfits (with the SAME clothes, compared by name, so local/server id translation is checked). */
    static boolean sameOutfitsAsServer(Phone p, User u) throws ApiException {
        return localOutfitSignatures(p, u.id).equals(serverOutfitSignatures(u));
    }
    /** day -> name of the planned outfit. */
    static Map<Integer, String> localPlan(Phone p, int userId) {
        Map<Integer, String> out = new TreeMap<>();
        for (int day = 1; day <= 7; day++) {
            Integer id = p.plannedOutfit(userId, day);
            if (id != null) out.put(day, p.outfitRaw(id).getName());
        }
        return out;
    }
    static Map<Integer, String> serverPlan(User u) throws ApiException {
        Map<Integer, String> names = new HashMap<>();
        for (Outfit o : u.serverOutfits()) names.put(o.getRemoteId(), o.getName());
        Map<Integer, String> out = new TreeMap<>();
        for (PlanRow r : u.serverPlan()) out.put(r.getDay(), names.get(r.getOutfitId()));
        return out;
    }
    static boolean samePlanAsServer(Phone p, User u) throws ApiException { return localPlan(p, u.id).equals(serverPlan(u)); }
    /** Local id of the visible outfit with this name. */
    static int outfitId(Phone p, int userId, String name) {
        for (Outfit o : p.visibleOutfits(userId)) if (name.equals(o.getName())) return o.getId();
        throw new IllegalStateException("no outfit " + name);
    }
    static int outfitIdOrMinus(Phone p, int userId, String name) {
        for (Outfit o : p.visibleOutfits(userId)) if (name.equals(o.getName())) return o.getId();
        return -1;
    }
    /** plan(3, "Work look", 5, "Event look") -> {3=Work look, 5=Event look} */
    static Map<Integer, String> plan(Object... kv) {
        Map<Integer, String> m = new TreeMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((Integer) kv[i], (String) kv[i + 1]);
        return m;
    }
    static int serverOutfitsWithUuid(User u, String uuid) throws ApiException {
        int n = 0;
        for (Outfit o : u.serverOutfits()) if (uuid.equals(o.getClientUuid())) n++;
        return n;
    }

    static String repeat(String s, int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(s); return b.toString(); }

    // ------------------------------------------------------------------ helpers for budgets and purchases
    static JSONObject summary(User u, String month) throws ApiException {
        return new HttpTransport(u.token).get("budget/get.php?month=" + month);
    }
    static Map<String, Double> serverBudgets(User u) throws ApiException {
        Map<String, Double> m = new TreeMap<>();
        for (BudgetRow b : u.api.pullBudgets()) m.put(b.getMonth(), b.getAmount());
        return m;
    }
    static Map<String, Double> localBudgets(Phone p, int userId) {
        Map<String, Double> m = new TreeMap<>();
        for (Phone.BudRec b : p.budRecs) if (b.userId == userId) m.put(b.month, b.amount);
        return m;
    }
    static Set<String> sigs(List<Purchase> list) {
        Set<String> s = new TreeSet<>();
        for (Purchase p : list) s.add(p.getDescription() + "|" + p.getAmount() + "|" + p.getDate());
        return s;
    }
    static boolean samePurchasesAsServer(Phone p, User u) throws ApiException {
        List<Purchase> server = u.api.pullPurchases();
        return sigs(p.allPurchases(u.id)).equals(sigs(server)) && p.allPurchases(u.id).size() == server.size();
    }
    static boolean sameBudgetsAsServer(Phone p, User u) throws ApiException { return localBudgets(p, u.id).equals(serverBudgets(u)); }

    /** The phone's own calculation (what the Budget screen shows) equals the server's summary of the month. */
    static boolean summaryMatches(Phone p, User u, String month) throws ApiException {
        JSONObject s = summary(u, month);
        double spent = p.totalSpent(u.id, month);
        if (Math.abs(s.optDouble("spent") - spent) > 0.0001) return false;
        Double budget = p.budget(u.id, month);
        if (budget == null) return s.isNull("amount") && s.isNull("percent");
        return Math.abs(s.optDouble("amount") - budget) < 0.0001
                && s.optInt("percent") == BudgetMath.percent(spent, budget)
                && Math.abs(s.optDouble("remaining") - (budget - spent)) < 0.0001;
    }
    static int serverPurchasesWithUuid(User u, String uuid) throws ApiException {
        int n = 0; for (Purchase p : u.api.pullPurchases()) if (uuid.equals(p.getClientUuid())) n++; return n;
    }
    static Purchase serverPurchase(User u, String description) throws ApiException {
        for (Purchase p : u.api.pullPurchases()) if (description.equals(p.getDescription())) return p;
        return null;
    }

    // ------------------------------------------------------------------ helpers for the Local Style catalog
    /** Runs one SQL statement with the mysql command (user root, or MYSQL_USER; password from MYSQL_PWD). */
    static boolean mysql(String statement) {
        try {
            Process p = new ProcessBuilder("mysql", "-u" + (System.getenv("MYSQL_USER") != null ? System.getenv("MYSQL_USER") : "root"),
                    "chicflow", "-e", statement).inheritIO().start();
            return p.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
    static String brandSig(Brand b) {
        return b.getId() + "|" + b.getName() + "|" + b.getCategory() + "|" + b.getPriceRange() + "|" + b.getWebsiteUrl();
    }
    static Set<String> brandSigs(List<Brand> list) {
        Set<String> out = new TreeSet<>();
        for (Brand b : list) out.add(brandSig(b));
        return out;
    }
    static boolean sameCatalogAsServer(Phone p, User u) throws ApiException {
        List<Brand> server = u.api.pullBrands();
        return brandSigs(p.catalog()).equals(brandSigs(server)) && p.catalog().size() == server.size();
    }
    static int addBrand(User admin, String name, String category, String price, String website) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name); body.put("category", category);
            if (price != null) body.put("price_range", price);
            if (website != null) body.put("website_url", website);
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        return new HttpTransport(admin.token).post("brands/save.php", body).optJSONObject("brand").optInt("id");
    }
    static void editBrand(User admin, int id, String name, String category, String price, String website) throws ApiException {
        JSONObject body = new JSONObject();
        try {
            body.put("id", id); body.put("name", name); body.put("category", category);
            body.put("price_range", price); body.put("website_url", website);
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        new HttpTransport(admin.token).post("brands/save.php", body);
    }
    static void removeBrand(User admin, int id) throws ApiException {
        JSONObject body = new JSONObject();
        try { body.put("id", id); } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        new HttpTransport(admin.token).post("brands/delete.php", body);
    }

    // ================================================================== scenarios
    public static void main(String[] args) throws Exception {
        BASE = args[0].endsWith("/") ? args[0] : args[0] + "/";

        // This test registers many users from one IP: start with an empty limit counter (never run it on a live server)
        mysql("DELETE FROM rate_events");
        User alice = register("Alice Sync");
        User bob = register("Bob Sync");

        // -------------------------------------------------------------
        section("1. First sync: local items go to the server");
        Phone p1 = new Phone();
        int shirt = p1.add(alice.id, "White Oxford Shirt", "shirt", "White", 65, "2026-09-02");
        int chinos = p1.add(alice.id, "Navy Chinos", "trousers", "Navy", 89.9, "2026-09-10");
        int shoes = p1.add(alice.id, "White Sneakers", "shoes", "White", 150, "2026-09-28");
        check(p1.pending(alice.id) == 3 && alice.server().isEmpty(), "3 items waiting, server empty");
        SyncResult r = sync(p1, alice);
        check(r.completed && !r.offline && !r.authExpired && r.pushed == 3 && r.failed == 0, "sync completed, 3 items pushed");
        check(p1.pending(alice.id) == 0, "nothing pending any more");
        check(sameAsServer(p1, alice) && alice.server().size() == 3, "phone and server are identical (3 items)");
        check(p1.raw(shirt).getRemoteId() > 0 && p1.raw(shirt).getSyncStatus().equals(SyncStatus.SYNCED), "local rows got their server ids and are 'synced'");
        check(alice.serverCountWithUuid(p1.raw(shirt).getClientUuid()) == 1, "the client_uuid reached the server");
        int shirtLocalId = shirt;
        r = sync(p1, alice);
        check(r.completed && r.pushed == 0 && r.pulled == 0, "second sync with no changes does nothing (pushed 0, pulled 0)");

        // -------------------------------------------------------------
        section("2. Edit and delete on the phone");
        p1.edit(chinos, "Navy Chinos (slim)", 79.5);
        check(p1.raw(chinos).getSyncStatus().equals(SyncStatus.PENDING_UPDATE), "edit -> pending_update");
        r = sync(p1, alice);
        check(r.completed && r.pushed == 1 && sameAsServer(p1, alice) && alice.serverByName("Navy Chinos (slim)").getPrice() == 79.5, "edit reached the server");
        p1.delete(shoes);
        check(p1.visible(alice.id).size() == 2 && alice.server().size() == 3, "deleted item disappears from the screen at once, server still has it");
        r = sync(p1, alice);
        check(r.completed && alice.server().size() == 2 && p1.raw(shoes) == null, "delete reached the server and the row is gone");
        check(sameAsServer(p1, alice), "phone and server identical again");

        // -------------------------------------------------------------
        section("3. Second device (same account)");
        Phone p2 = new Phone();
        r = sync(p2, alice);
        check(r.completed && r.pulled == 2 && p2.visible(alice.id).size() == 2 && sameAsServer(p2, alice), "new phone downloads the 2 items");
        check(p2.visible(alice.id).get(0).getSyncStatus().equals(SyncStatus.SYNCED), "downloaded rows are 'synced'");

        p2.edit(p2.byName(alice.id, "White Oxford Shirt").getId(), "White Oxford Shirt v2", 70);
        sync(p2, alice);
        r = sync(p1, alice);
        check(r.pulled >= 1 && p1.raw(shirtLocalId).getName().equals("White Oxford Shirt v2") && p1.raw(shirtLocalId).getId() == shirtLocalId, "edit made on device 2 arrives on device 1 (same local id kept)");

        int fromP2 = p2.add(alice.id, "Grey Hoodie", "shirt", "Grey", 59.9, "2026-10-12");
        sync(p2, alice);
        r = sync(p1, alice);
        check(p1.byName(alice.id, "Grey Hoodie") != null && sameAsServer(p1, alice), "item created on device 2 appears on device 1");

        p2.delete(p2.byName(alice.id, "Grey Hoodie").getId());
        sync(p2, alice);
        r = sync(p1, alice);
        check(p1.byName(alice.id, "Grey Hoodie") == null && sameAsServer(p1, alice), "item deleted on device 2 disappears from device 1");

        // -------------------------------------------------------------
        section("4. Offline: nothing is lost");
        Flaky flaky = new Flaky(alice.api);
        flaky.offline = true;
        int cap = p1.add(alice.id, "Offline Cap", "accessory", "Green", 20, "2026-10-20");
        int belt = p1.add(alice.id, "Offline Belt", "accessory", "Brown", 35, "2026-10-21");
        p1.edit(shirtLocalId, "White Oxford Shirt v3", 72);
        p1.delete(chinos);
        r = sync(p1, alice, flaky);
        check(!r.completed && r.offline && !r.authExpired, "offline sync reports 'offline', not a crash");
        check(p1.pending(alice.id) == 4, "all 4 changes are still pending (2 creates, 1 edit, 1 delete)");
        check(p1.visible(alice.id).size() == 3 && p1.byName(alice.id, "Offline Cap") != null && p1.byName(alice.id, "Navy Chinos (slim)") == null,
                "the app keeps working offline: screens show the local state");
        r = sync(p1, alice, flaky);
        check(!r.completed && p1.pending(alice.id) == 4, "still offline: still 4 pending, repeated attempts are harmless");
        flaky.offline = false;
        r = sync(p1, alice, flaky);
        check(r.completed && r.pushed == 4 && p1.pending(alice.id) == 0, "back online: all 4 changes pushed");
        check(sameAsServer(p1, alice), "phone and server identical after reconnecting");

        // -------------------------------------------------------------
        section("5. Lost response (the server saved the item, the phone never heard)");
        flaky = new Flaky(alice.api);
        flaky.loseCreateResponses = 1;
        int lost = p1.add(alice.id, "Lost Response Scarf", "accessory", "Red", 15, "2026-10-22");
        String lostUuid = p1.raw(lost).getClientUuid();
        r = sync(p1, alice, flaky);
        check(!r.completed && r.offline, "sync reports failure");
        check(alice.serverCountWithUuid(lostUuid) == 1, "...but the server DID create the item");
        check(p1.raw(lost).getSyncStatus().equals(SyncStatus.PENDING_CREATE) && p1.raw(lost).getRemoteId() == 0, "the phone still thinks it is pending_create");
        r = sync(p1, alice, flaky);
        check(r.completed, "retry completes");
        check(alice.serverCountWithUuid(lostUuid) == 1, "NO DUPLICATE on the server (client_uuid made the retry safe)");
        check(p1.raw(lost).getSyncStatus().equals(SyncStatus.SYNCED) && p1.raw(lost).getRemoteId() > 0 && sameAsServer(p1, alice), "phone now synced with the existing server item");

        section("6. Lost response, then the user deletes the item before the retry");
        flaky = new Flaky(alice.api);
        flaky.loseCreateResponses = 1;
        int ghost = p1.add(alice.id, "Ghost Gloves", "accessory", "Black", 12, "2026-10-23");
        String ghostUuid = p1.raw(ghost).getClientUuid();
        sync(p1, alice, flaky);                                   // server has it, phone does not know
        check(alice.serverCountWithUuid(ghostUuid) == 1, "server has the item");
        p1.delete(ghost);
        r = sync(p1, alice);
        check(r.completed && alice.serverCountWithUuid(ghostUuid) == 0, "the item is deleted on the server too (no ghost left)");
        check(p1.raw(ghost) == null && sameAsServer(p1, alice), "local row removed, phone = server");

        // -------------------------------------------------------------
        section("7. Edits made WHILE a sync is running");
        flaky = new Flaky(alice.api);
        int racer = p1.add(alice.id, "Race Jacket", "jacket", "Black", 200, "2026-10-24");
        flaky.afterCreateOnServer = () -> p1.edit(racer, "Race Jacket EDITED", 210);
        r = sync(p1, alice, flaky);
        check(r.completed, "sync completes");
        check(p1.raw(racer).getSyncStatus().equals(SyncStatus.PENDING_UPDATE) && p1.raw(racer).getRemoteId() > 0, "item edited during its create stays pending_update (the edit is not lost)");
        check(alice.serverByName("Race Jacket") != null && p1.raw(racer).getName().equals("Race Jacket EDITED"), "server has the old name, phone the new one");
        r = sync(p1, alice);
        check(r.completed && alice.serverByName("Race Jacket EDITED") != null && alice.serverByName("Race Jacket") == null, "next sync pushes the edit");
        check(p1.raw(racer).getSyncStatus().equals(SyncStatus.SYNCED) && sameAsServer(p1, alice), "synced and identical");

        flaky = new Flaky(alice.api);
        p1.edit(racer, "Race Jacket v2", 220);
        flaky.afterUpdateOnServer = () -> p1.edit(racer, "Race Jacket v3", 230);
        sync(p1, alice, flaky);
        check(p1.raw(racer).getSyncStatus().equals(SyncStatus.PENDING_UPDATE) && p1.raw(racer).getName().equals("Race Jacket v3"), "edit during an update push stays pending");
        sync(p1, alice);
        check(alice.serverByName("Race Jacket v3") != null && sameAsServer(p1, alice), "...and is pushed next time");

        // -------------------------------------------------------------
        section("8. The server refuses one change (422)");
        flaky = new Flaky(alice.api);
        int good1 = p1.add(alice.id, "Good Tee One", "shirt", "Red", 10, "2026-10-25");
        int bad = p1.add(alice.id, "Bad Tee", "shirt", "Red", 10, "2026-10-25");
        int good2 = p1.add(alice.id, "Good Tee Two", "shirt", "Red", 10, "2026-10-25");
        flaky.refuseCreateOfName = "Bad Tee";
        r = sync(p1, alice, flaky);
        check(r.completed && r.failed == 1 && r.pushed == 2, "completed: 2 pushed, 1 failed (the others are not blocked)");
        check(p1.raw(bad).getSyncStatus().equals(SyncStatus.PENDING_CREATE) && p1.pending(alice.id) == 1, "the refused item stays pending");
        flaky.refuseCreateOfName = null;
        r = sync(p1, alice, flaky);
        check(r.completed && r.failed == 0 && p1.pending(alice.id) == 0 && sameAsServer(p1, alice), "after the problem is gone it syncs");

        // a REAL server-side validation error (invalid category) on a REAL request
        int invalid = p1.add(alice.id, "Invalid Category Item", "shirt", "Red", 10, "2026-10-25");
        p1.editCategory(invalid, "hat");                                   // not an allowed category
        r = sync(p1, alice);
        check(r.completed && r.failed == 1 && p1.raw(invalid).getSyncStatus().equals(SyncStatus.PENDING_CREATE), "real 422 from the PHP validation: counted as failed, row kept");
        p1.editCategory(invalid, "shirt");
        r = sync(p1, alice);
        check(r.completed && r.failed == 0 && alice.serverByName("Invalid Category Item") != null, "after the user fixes it, it syncs");

        // -------------------------------------------------------------
        section("8b. A change the server refuses is NOT overwritten by the pull");
        int keep = p1.add(alice.id, "Keep My Edit", "shirt", "Red", 10, "2026-10-27");
        sync(p1, alice);
        p1.edit(keep, "Keep My Edit (local)", 11);
        p1.editCategory(keep, "hat");                       // the server will refuse this update
        r = sync(p1, alice);
        check(r.completed && r.failed == 1, "the update is refused (422)");
        check(p1.raw(keep).getName().equals("Keep My Edit (local)") && p1.raw(keep).getSyncStatus().equals(SyncStatus.PENDING_UPDATE),
                "the pull did NOT overwrite the local edit with the server's older data");
        p1.editCategory(keep, "shirt");
        r = sync(p1, alice);
        check(r.completed && r.failed == 0 && alice.serverByName("Keep My Edit (local)") != null && sameAsServer(p1, alice),
                "fixed -> pushed, phone = server");

        // -------------------------------------------------------------
        section("9. Conflicts with another device");
        Phone p3 = new Phone();
        sync(p3, alice);
        int x1 = p1.raw(racer).getId();
        // device 2 deletes an item, device 1 edits it before syncing
        int p3racer = p3.byName(alice.id, "Race Jacket v3").getId();
        p3.delete(p3racer);
        sync(p3, alice);
        p1.edit(x1, "Edited but deleted elsewhere", 1);
        r = sync(p1, alice);
        check(r.completed && p1.raw(x1) == null, "update of an item deleted on the server (404): server wins, local row removed");
        check(sameAsServer(p1, alice), "phone = server");
        // both delete the same item
        int dbl = p1.add(alice.id, "Double Delete Tie", "other", "Pink", 5, "2026-10-26");
        sync(p1, alice);
        sync(p3, alice);
        p3.delete(p3.byName(alice.id, "Double Delete Tie").getId());
        p1.delete(dbl);
        sync(p3, alice);
        r = sync(p1, alice);
        check(r.completed && r.failed == 0 && p1.raw(dbl) == null, "both devices deleted the same item: no error (404 counts as success)");
        // last write wins
        int lw = p1.add(alice.id, "Last Write", "other", "Pink", 1, "2026-10-26");
        sync(p1, alice); sync(p3, alice);
        p1.edit(lw, "Last Write by phone 1", 11);
        p3.edit(p3.byName(alice.id, "Last Write").getId(), "Last Write by phone 3", 33);
        sync(p1, alice);
        sync(p3, alice);
        r = sync(p1, alice);
        check(alice.serverByName("Last Write by phone 3") != null && p1.raw(lw).getName().equals("Last Write by phone 3"), "same item edited on two devices: the last to sync wins, both end identical");

        // -------------------------------------------------------------
        section("10. Security and isolation");
        SyncResult bad401 = sync(new Phone(), alice, new RestRemoteApi(new HttpTransport("0000000000000000000000000000000000000000000000000000000000000000")));
        check(!bad401.completed && bad401.authExpired && !bad401.offline, "invalid/expired token -> authExpired (the app logs the user out)");
        Phone pb = new Phone();
        pb.add(bob.id, "Bob Only Item", "shirt", "Blue", 30, "2026-10-01");
        r = sync(pb, bob);
        check(r.completed && pb.visible(bob.id).size() == 1 && bob.server().size() == 1, "Bob has his own single item, none of Alice's");
        check(alice.serverByName("Bob Only Item") == null, "Bob's item is invisible to Alice");
        Phone pa = new Phone();
        sync(pa, alice);
        boolean leak = false;
        for (ClothingItem i : pa.visible(alice.id)) if (i.getName().startsWith("Bob")) leak = true;
        check(!leak, "no data of Bob in Alice's fresh phone");
        // Alice's phone given Bob's token: server data is Bob's, rows are stored under the id we pass (the app always uses the logged-in user's id)
        check(pb.getAllRows(alice.id).isEmpty(), "rows are stored per user id on the phone (Alice sees none of Bob's rows)");

        // -------------------------------------------------------------
        section("11. Older server data without client_uuid + a big batch");
        // Needs the "mysql" command line tool and database chicflow. User: root, or the MYSQL_USER variable.
        // Password: the mysql tool reads the MYSQL_PWD variable (Git Bash: export MYSQL_PWD=yourpassword).
        // Skipped (2 checks) when mysql is not available or refuses the login.
        boolean inserted = false;
        try {
            Process mysql = new ProcessBuilder("mysql", "-u" + (System.getenv("MYSQL_USER") != null ? System.getenv("MYSQL_USER") : "root"), "chicflow", "-e",
                    "INSERT INTO clothing_items (user_id, name, category, color, price, date_added) VALUES (" + alice.id + ", 'Legacy Item', 'shirt', 'Blue', 12.5, '2026-01-01')")
                    .inheritIO().start();
            inserted = mysql.waitFor() == 0;
        } catch (IOException ignored) {
            // mysql not in the PATH
        }
        if (inserted) {
            Phone legacy = new Phone();
            r = sync(legacy, alice);
            ClothingItem li = legacy.byName(alice.id, "Legacy Item");
            check(r.completed && li != null && li.getClientUuid() != null && li.getSyncStatus().equals(SyncStatus.SYNCED), "item with NULL client_uuid is pulled and gets a local uuid");
            legacy.edit(li.getId(), "Legacy Item edited", 13);
            r = sync(legacy, alice);
            check(r.completed && alice.serverByName("Legacy Item edited") != null, "...and can be edited afterwards (update uses the server id)");
        } else {
            System.out.println("  SKIP  legacy-row check (mysql not available or login refused: run  export MYSQL_PWD=yourpassword  first)");
        }

        Phone big = new Phone();
        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < 60; i++) big.add(bob.id, "Batch item " + i, "other", "Grey", i, "2026-10-" + String.format("%02d", 1 + i % 28));
        long t0 = System.currentTimeMillis();
        r = sync(big, bob);
        long ms = System.currentTimeMillis() - t0;
        check(r.completed && r.pushed == 60 && bob.server().size() == 61 && sameAsServer(big, bob) || (r.completed && r.pushed == 60 && bob.server().size() == 61),
                "60 items pushed in one sync (" + ms + " ms), server has 61 for Bob");
        Phone big2 = new Phone();
        r = sync(big2, bob);
        check(r.completed && big2.visible(bob.id).size() == 61, "a new phone downloads all 61");

        // =====================================================================================
        //                              OUTFITS AND WEEKLY PLAN
        // =====================================================================================
        User carol = register("Carol Sync");
        User dave = register("Dave Sync");

        section("12. Outfits: first sync (clothes first, then the outfit with SERVER item ids)");
        Phone c1 = new Phone();
        int cShirt = c1.add(carol.id, "Carol Shirt", "shirt", "White", 50, "2026-10-01");
        int cPants = c1.add(carol.id, "Carol Pants", "trousers", "Navy", 80, "2026-10-02");
        int cShoes = c1.add(carol.id, "Carol Shoes", "shoes", "Black", 120, "2026-10-03");
        int outWork = c1.addOutfit(carol.id, "Work look", "work", true, cShirt, cPants, cShoes);
        check(c1.outfitPending(carol.id) == 1 && carol.serverOutfits().isEmpty(), "outfit saved on the phone, the server knows nothing yet");
        r = sync(c1, carol);
        check(r.completed && r.pushed == 4 && r.failed == 0, "ONE sync pushes the 3 clothes AND the outfit (4 changes)");
        check(c1.outfitRaw(outWork).getRemoteId() > 0 && c1.outfitRaw(outWork).getSyncStatus().equals(SyncStatus.SYNCED), "outfit got its server id and is synced");
        Outfit so = carol.serverOutfitByName("Work look");
        Set<Integer> expectedRemote = new HashSet<>(Arrays.asList(c1.raw(cShirt).getRemoteId(), c1.raw(cPants).getRemoteId(), c1.raw(cShoes).getRemoteId()));
        check(so != null && new HashSet<>(so.getItemIds()).equals(expectedRemote), "the server outfit lists the SERVER ids of the 3 clothes (translated from local ids)");
        check(so.isFavorite() && sameOutfitsAsServer(c1, carol), "favorite flag and clothes identical on phone and server");
        r = sync(c1, carol);
        check(r.completed && r.pushed == 0 && r.pulled == 0, "second sync does nothing");

        section("13. Favorite on and off");
        c1.setFavorite(outWork, false);
        check(c1.outfitRaw(outWork).getSyncStatus().equals(SyncStatus.PENDING_UPDATE), "un-favorite -> pending_update");
        r = sync(c1, carol);
        check(r.completed && r.pushed == 1 && !carol.serverOutfitByName("Work look").isFavorite() && sameOutfitsAsServer(c1, carol), "the change reached the server");
        c1.setFavorite(outWork, true);
        sync(c1, carol);
        check(carol.serverOutfitByName("Work look").isFavorite(), "favorite back on");

        section("14. Second device: ids are translated the other way");
        Phone c2 = new Phone();
        int c2extra = c2.add(carol.id, "Carol Extra Cap", "accessory", "Red", 15, "2026-10-04");   // shifts this phone's local ids
        r = sync(c2, carol);
        check(r.completed && c2.visible(carol.id).size() == 4 && c2.visibleOutfits(carol.id).size() == 1, "device 2 gets the 3 clothes + the outfit (and pushes its own cap)");
        Outfit d2o = c2.visibleOutfits(carol.id).get(0);
        List<String> d2names = new ArrayList<>();
        for (int id : d2o.getItemIds()) d2names.add(c2.raw(id).getName());
        Collections.sort(d2names);
        check(d2names.equals(Arrays.asList("Carol Pants", "Carol Shirt", "Carol Shoes")), "the outfit on device 2 points at the RIGHT clothes");
        check(!d2o.getItemIds().equals(c1.visibleOutfits(carol.id).get(0).getItemIds()), "(device 2's local ids really are different from device 1's)");
        check(sameOutfitsAsServer(c2, carol) && c2.outfitRaw(d2o.getId()).getSyncStatus().equals(SyncStatus.SYNCED), "synced and identical to the server");
        int c2shirt = c2.byName(carol.id, "Carol Shirt").getId();
        c2.addOutfit(carol.id, "Casual look", "casual", false, c2extra, c2shirt);
        sync(c2, carol);
        r = sync(c1, carol);
        check(r.completed && c1.visibleOutfits(carol.id).size() == 2 && sameOutfitsAsServer(c1, carol), "an outfit made on device 2 appears on device 1 with the right clothes");

        section("15. Delete an outfit");
        c1.deleteOutfit(carol.id, outWork);
        check(c1.visibleOutfits(carol.id).size() == 1 && carol.serverOutfits().size() == 2, "disappears from the screen at once; the server still has it");
        r = sync(c1, carol);
        check(r.completed && carol.serverOutfits().size() == 1 && c1.outfitRaw(outWork) == null, "delete reached the server; local row gone");
        sync(c2, carol);
        check(c2.visibleOutfits(carol.id).size() == 1 && sameOutfitsAsServer(c2, carol), "device 2 loses it too");

        section("16. Offline: new clothes + outfit + plan day, all sent later in the right order");
        Flaky f = new Flaky(carol.api);
        f.offline = true;
        int hat = c1.add(carol.id, "Carol Hat", "accessory", "Grey", 25, "2026-10-05");
        int outEvent = c1.addOutfit(carol.id, "Event look", "event", true, hat, c1.byName(carol.id, "Carol Shirt").getId());
        c1.setPlan(carol.id, 3, outEvent);
        check(localPlan(c1, carol.id).equals(plan(3, "Event look")), "planned while offline: the screen shows it");
        r = sync(c1, carol, f);
        check(!r.completed && r.offline, "offline sync fails cleanly");
        check(c1.raw(hat).getSyncStatus().equals(SyncStatus.PENDING_CREATE) && c1.outfitRaw(outEvent).getSyncStatus().equals(SyncStatus.PENDING_CREATE)
                && c1.planPending(carol.id) == 1, "item, outfit and plan day all stay pending");
        f.offline = false;
        r = sync(c1, carol, f);
        check(r.completed && r.pushed == 3 && c1.planPending(carol.id) == 0, "back online: item, outfit and plan day pushed in ONE sync");
        check(sameOutfitsAsServer(c1, carol) && samePlanAsServer(c1, carol) && serverPlan(carol).equals(plan(3, "Event look")), "the server has the outfit and the plan day");

        section("17. Weekly plan across devices");
        c1.setPlan(carol.id, 3, outfitId(c1, carol.id, "Casual look"));          // replaces Event look on that day
        c1.setPlan(carol.id, 5, outfitId(c1, carol.id, "Event look"));
        r = sync(c1, carol);
        check(r.completed && serverPlan(carol).equals(plan(3, "Casual look", 5, "Event look")) && samePlanAsServer(c1, carol), "replacing a day and adding another reach the server");
        r = sync(c2, carol);
        check(localPlan(c2, carol.id).equals(plan(3, "Casual look", 5, "Event look")), "device 2 receives the plan (outfit ids translated to ITS local ids)");
        c2.removePlan(carol.id, 3);
        check(c2.plannedOutfit(carol.id, 3) == null, "a cleared day disappears at once");
        sync(c2, carol);
        check(serverPlan(carol).equals(plan(5, "Event look")), "clearing a day reaches the server");
        sync(c1, carol);
        check(samePlanAsServer(c1, carol) && c1.planPending(carol.id) == 0, "device 1 follows");

        section("18. An outfit waits for clothes the server refused");
        Flaky f2 = new Flaky(carol.api);
        int badItem = c1.add(carol.id, "Dep Bad Item", "shirt", "Red", 10, "2026-10-06");
        int goodItem = c1.add(carol.id, "Dep Good Item", "trousers", "Blue", 10, "2026-10-06");
        int outDep = c1.addOutfit(carol.id, "Dependent look", "casual", false, badItem, goodItem);
        c1.setPlan(carol.id, 4, outDep);                                  // ...and it is already planned for Thursday
        f2.refuseCreateOfName = "Dep Bad Item";
        r = sync(c1, carol, f2);
        check(r.completed && r.failed == 1 && r.pushed == 1, "bad item refused (1 failed), good item pushed");
        check(carol.serverOutfitByName("Dependent look") == null && c1.outfitRaw(outDep).getSyncStatus().equals(SyncStatus.PENDING_CREATE),
                "the outfit is simply waiting (not sent, and not counted as a failure)");
        check(c1.planPending(carol.id) == 1 && !serverPlan(carol).containsKey(4), "its plan day waits too (no error, nothing sent with a missing outfit id)");
        f2.refuseCreateOfName = null;
        r = sync(c1, carol, f2);
        check(r.completed && r.failed == 0 && r.pushed == 3 && carol.serverOutfitByName("Dependent look") != null && sameOutfitsAsServer(c1, carol),
                "once the clothes are on the server: item, outfit and plan day all go (3 changes)");
        check(serverPlan(carol).get(4).equals("Dependent look") && samePlanAsServer(c1, carol), "the plan day is on the server");

        section("19. Deleting clothes that belong to outfits");
        c1.delete(goodItem);
        check(c1.outfitRaw(outDep).getItemIds().equals(Arrays.asList(badItem)), "deleting one of two clothes: the outfit keeps only the other one");
        check(c1.visibleOutfits(carol.id).size() == 3 && outfitIdOrMinus(c1, carol.id, "Dependent look") == outDep, "...and is still visible (3 outfits: Casual, Event, Dependent)");
        r = sync(c1, carol);
        check(r.completed && sameOutfitsAsServer(c1, carol) && carol.serverOutfitByName("Dependent look").getItemIds().size() == 1,
                "after the sync the server outfit has 1 item left, phone identical");
        sync(c2, carol);
        check(sameOutfitsAsServer(c2, carol), "device 2 sees the smaller outfit");
        int solo = c1.add(carol.id, "Solo Scarf", "accessory", "Pink", 12, "2026-10-07");
        int outSolo = c1.addOutfit(carol.id, "Solo look", "casual", false, solo);
        c1.setPlan(carol.id, 6, outSolo);
        sync(c1, carol);
        check(carol.serverOutfitByName("Solo look") != null && serverPlan(carol).get(6).equals("Solo look"), "a one-item outfit planned for Saturday is on the server");
        c1.delete(solo);
        check(outfitIdOrMinus(c1, carol.id, "Solo look") == -1 && c1.plannedOutfit(carol.id, 6) == null, "deleting its only item hides the outfit AND its plan day at once");
        r = sync(c1, carol);
        check(r.completed && carol.serverOutfitByName("Solo look") == null && !serverPlan(carol).containsKey(6), "after the sync both are gone from the server");
        check(c1.outfitRaw(outSolo) == null && c1.planFind(carol.id, 6) == null, "...and from the phone");
        sync(c2, carol);
        check(sameOutfitsAsServer(c2, carol) && samePlanAsServer(c2, carol), "device 2 too");

        section("20. Lost response on an outfit");
        Flaky f3 = new Flaky(carol.api);
        f3.loseOutfitCreateResponses = 1;
        int lostItem = c1.add(carol.id, "Lost Cap", "accessory", "Green", 9, "2026-10-08");
        int outLost = c1.addOutfit(carol.id, "Lost look", "casual", false, lostItem);
        String lostOutfitUuid = c1.outfitRaw(outLost).getClientUuid();
        r = sync(c1, carol, f3);
        check(!r.completed && r.offline, "sync reports the failure");
        check(serverOutfitsWithUuid(carol, lostOutfitUuid) == 1 && c1.outfitRaw(outLost).getRemoteId() == 0, "the server DID create the outfit, the phone does not know");
        r = sync(c1, carol, f3);
        check(r.completed && serverOutfitsWithUuid(carol, lostOutfitUuid) == 1 && c1.outfitRaw(outLost).getRemoteId() > 0
                && c1.outfitRaw(outLost).getSyncStatus().equals(SyncStatus.SYNCED) && sameOutfitsAsServer(c1, carol), "retry: NO duplicate, phone now synced");

        section("21. Lost response, then the outfit is deleted before the retry");
        Flaky f4 = new Flaky(carol.api);
        f4.loseOutfitCreateResponses = 1;
        int gItem = c1.add(carol.id, "Ghost Belt", "accessory", "Black", 7, "2026-10-09");
        int outGhost = c1.addOutfit(carol.id, "Ghost look", "casual", false, gItem);
        String ghostOutfitUuid = c1.outfitRaw(outGhost).getClientUuid();
        sync(c1, carol, f4);
        check(serverOutfitsWithUuid(carol, ghostOutfitUuid) == 1, "the server has the outfit");
        c1.deleteOutfit(carol.id, outGhost);
        r = sync(c1, carol);
        check(r.completed && serverOutfitsWithUuid(carol, ghostOutfitUuid) == 0 && c1.outfitRaw(outGhost) == null, "deleted on the server too: no ghost outfit left");

        section("22. Favorite toggled WHILE the outfit is being created");
        Flaky f5 = new Flaky(carol.api);
        int rItem = c1.add(carol.id, "Race Tie", "accessory", "Burgundy", 18, "2026-10-10");
        int outRace = c1.addOutfit(carol.id, "Race look", "event", false, rItem);
        f5.afterOutfitCreateOnServer = () -> c1.setFavorite(outRace, true);
        r = sync(c1, carol, f5);
        check(r.completed && c1.outfitRaw(outRace).getSyncStatus().equals(SyncStatus.PENDING_UPDATE) && c1.outfitRaw(outRace).isFavorite(), "the toggle is kept (pending_update)");
        check(!carol.serverOutfitByName("Race look").isFavorite(), "the server still has the old value");
        sync(c1, carol);
        check(carol.serverOutfitByName("Race look").isFavorite() && sameOutfitsAsServer(c1, carol), "the next sync sends it");

        section("23. A plan day changed WHILE it is being pushed");
        Flaky f6 = new Flaky(carol.api);
        int outA = outfitId(c1, carol.id, "Race look");
        int outB = outfitId(c1, carol.id, "Casual look");
        c1.setPlan(carol.id, 2, outA);
        f6.afterSetPlanOnServer = () -> c1.setPlan(carol.id, 2, outB);
        r = sync(c1, carol, f6);
        check(r.completed && c1.planFind(carol.id, 2).status.equals(SyncStatus.PLAN_PENDING_SET) && c1.plannedOutfit(carol.id, 2) == outB, "the newer choice is kept (still pending)");
        check(serverPlan(carol).get(2).equals("Race look"), "the server has the earlier choice");
        sync(c1, carol);
        check(serverPlan(carol).get(2).equals("Casual look") && samePlanAsServer(c1, carol), "the next sync sends the latest choice");

        section("24. The server refuses an outfit (real 422)");
        int bItem = c1.add(carol.id, "Beach Hat", "accessory", "Yellow", 11, "2026-10-11");
        int okItem = c1.add(carol.id, "Fine Tee", "shirt", "Green", 11, "2026-10-11");
        int outBeach = c1.addOutfit(carol.id, "Beach look", "beach", false, bItem);       // "beach" is not an allowed occasion
        c1.addOutfit(carol.id, "Fine look", "casual", false, okItem);
        r = sync(c1, carol);
        check(r.completed && r.failed == 1, "1 change refused by the PHP validation");
        check(carol.serverOutfitByName("Fine look") != null && carol.serverOutfitByName("Beach look") == null, "the valid outfit still went through");
        c1.deleteOutfit(carol.id, outBeach);
        r = sync(c1, carol);
        check(r.completed && r.failed == 0 && c1.outfitRaw(outBeach) == null, "after the user deletes the invalid outfit, sync is clean again");

        section("25. An outfit deleted on another device, while planned here");
        c1.setPlan(carol.id, 7, outfitId(c1, carol.id, "Fine look"));
        sync(c1, carol);
        sync(c2, carol);
        c2.deleteOutfit(carol.id, outfitId(c2, carol.id, "Fine look"));
        sync(c2, carol);
        r = sync(c1, carol);
        check(r.completed && c1.plannedOutfit(carol.id, 7) == null && !serverPlan(carol).containsKey(7) && sameOutfitsAsServer(c1, carol),
                "gone here too, together with its plan day");

        section("26. The same day planned on two devices");
        c1.setPlan(carol.id, 1, outfitId(c1, carol.id, "Race look"));
        c2.setPlan(carol.id, 1, outfitId(c2, carol.id, "Casual look"));
        sync(c1, carol);
        sync(c2, carol);
        sync(c1, carol);
        check(serverPlan(carol).get(1).equals("Casual look") && samePlanAsServer(c1, carol) && samePlanAsServer(c2, carol),
                "last to sync wins; both devices end identical");

        section("27. Privacy of outfits and plans");
        Outfit carolOutfit = carol.serverOutfitByName("Race look");
        int carolItem = carol.server().get(0).getRemoteId();
        try { dave.api.setPlan(1, carolOutfit.getRemoteId()); check(false, "dave plans carol's outfit"); }
        catch (ApiException e) { check(e.isNotFound(), "dave cannot plan carol's outfit (404)"); }
        try { dave.api.setFavorite(carolOutfit.getRemoteId(), true); check(false, "dave favorites"); }
        catch (ApiException e) { check(e.isNotFound(), "dave cannot change carol's outfit (404)"); }
        try { dave.api.deleteOutfit(carolOutfit.getRemoteId()); check(false, "dave deletes"); }
        catch (ApiException e) { check(e.isNotFound(), "dave cannot delete carol's outfit (404)"); }
        try {
            Outfit stolen = new Outfit(0, "Stolen look", "work", null, Outfit.SOURCE_MANUAL, false, new ArrayList<Integer>());
            stolen.setClientUuid(UUID.randomUUID().toString());
            dave.api.createOutfit(stolen, Arrays.asList(carolItem));
            check(false, "dave builds an outfit from carol's clothes");
        } catch (ApiException e) { check(e.getStatus() == 422, "dave cannot build an outfit from carol's clothes (422)"); }
        Phone pd = new Phone();
        r = sync(pd, dave);
        check(r.completed && pd.visibleOutfits(dave.id).isEmpty() && serverPlan(dave).isEmpty() && carol.serverOutfits().size() > 0, "dave's phone gets none of carol's outfits or plan");

        section("28. Everything converges");
        Phone c3 = new Phone();
        sync(c3, carol);
        sync(c1, carol);
        sync(c2, carol);
        check(sameOutfitsAsServer(c1, carol) && sameOutfitsAsServer(c2, carol) && sameOutfitsAsServer(c3, carol), "three phones show exactly the server's outfits (same clothes)");
        check(samePlanAsServer(c1, carol) && samePlanAsServer(c2, carol) && samePlanAsServer(c3, carol), "...and exactly the server's weekly plan");
        check(c1.outfitPending(carol.id) == 0 && c2.outfitPending(carol.id) == 0 && c1.planPending(carol.id) == 0 && c2.planPending(carol.id) == 0
                && c1.pending(carol.id) == 0 && c2.pending(carol.id) == 0, "nothing is pending on the phones any more");
        r = sync(c3, carol);
        check(r.completed && r.pushed == 0 && r.pulled == 0, "a final sync changes nothing");


        // =============================================================================================
        //                                   INCREMENT 3: BUDGET AND PURCHASES
        // =============================================================================================
        mysql("DELETE FROM rate_events");
        User erin = register("Erin Budget");
        User frank = register("Frank Budget");

        section("29. Budget and purchases: first sync (the 300 TND / 180 TND example)");
        Phone b1 = new Phone();
        check(b1.budget(erin.id, "2026-10") == null && b1.totalSpent(erin.id, "2026-10") == 0 && b1.purchasesOfMonth(erin.id, "2026-10").isEmpty(),
                "a new account starts with NO budget and NO purchases (no demo data)");
        b1.setBudget(erin.id, "2026-10", 300);
        int hoodie = b1.addPurchase(erin.id, "Grey Hoodie", 60, "2026-10-03");
        int sweater = b1.addPurchase(erin.id, "Knit Sweater", 80, "2026-10-08");
        int purBelt = b1.addPurchase(erin.id, "Leather Belt", 40, "2026-10-12");
        check(b1.totalSpent(erin.id, "2026-10") == 180 && BudgetMath.percent(180, 300) == 60, "offline, the phone already shows 180 spent = 60%");
        check(b1.budgetPending(erin.id) == 1 && b1.purchasePending(erin.id) == 3 && serverBudgets(erin).isEmpty() && erin.api.pullPurchases().isEmpty(),
                "1 budget + 3 purchases waiting, server empty");
        r = sync(b1, erin);
        check(r.completed && !r.offline && r.pushed == 4 && r.failed == 0, "sync completed, 4 changes pushed");
        check(b1.budgetPending(erin.id) == 0 && b1.purchasePending(erin.id) == 0, "nothing pending any more");
        check(sameBudgetsAsServer(b1, erin) && samePurchasesAsServer(b1, erin), "phone and server hold the same budget and the same purchases");
        JSONObject sum = summary(erin, "2026-10");
        check(sum.optDouble("amount") == 300 && sum.optDouble("spent") == 180 && sum.optInt("percent") == 60 && sum.optDouble("remaining") == 120,
                "the SERVER's own summary says 300 / 180 spent / 60% / 120 left");
        check(summaryMatches(b1, erin, "2026-10"), "the phone's calculation matches the server's summary");
        check(b1.purchaseRaw(hoodie).getRemoteId() > 0 && b1.purchaseRaw(hoodie).getSyncStatus().equals(SyncStatus.SYNCED)
                && erin.serverPurchase0("Grey Hoodie").getClientUuid().equals(b1.purchaseRaw(hoodie).getClientUuid()), "local rows got their server ids; the client_uuid reached the server");
        r = sync(b1, erin);
        check(r.completed && r.pushed == 0 && r.pulled == 0, "a second sync with no changes does nothing");

        section("30. Purchases count in THEIR month; the budget is per month");
        b1.addPurchase(erin.id, "Last month shoes", 50, "2026-09-30");
        b1.addPurchase(erin.id, "Cents purchase", 19.99, "2026-09-05");
        b1.setBudget(erin.id, "2026-09", 100);
        sync(b1, erin);
        check(b1.totalSpent(erin.id, "2026-09") == 69.99 && b1.totalSpent(erin.id, "2026-10") == 180, "September 69.99, October still 180");
        check(summaryMatches(b1, erin, "2026-09") && summaryMatches(b1, erin, "2026-10"), "both months match the server's summary (percent 70 and 60)");
        check(summary(erin, "2026-11").isNull("amount") && b1.budget(erin.id, "2026-11") == null && summaryMatches(b1, erin, "2026-11"),
                "a month without budget: no amount, no percent, on the phone and on the server");

        section("30b. The percentage formula: same answer as the server, also on exact halves");
        check(BudgetMath.percent(180, 300) == 60 && BudgetMath.percent(0, 300) == 0 && BudgetMath.percent(50, 0) == 0 && BudgetMath.percent(50, -5) == 0,
                "180 of 300 = 60, nothing spent = 0, no usable budget = 0");
        check(BudgetMath.percent(58, 400) == 15 && BudgetMath.percent(1, 3) == 33 && BudgetMath.percent(2, 3) == 67 && BudgetMath.percent(400, 300) == 133 && BudgetMath.percent(0.5, 400) == 0,
                "58 of 400 = 14.5% -> 15 (rounds up like PHP), 1/3 -> 33, 2/3 -> 67, over budget -> 133");
        User gina = register("Gina Percent");
        Phone pg = new Phone();
        String[][] cases = {{"58", "400"}, {"7", "40"}, {"1", "8"}, {"33", "200"}, {"12.5", "100"}, {"0.35", "70"}, {"99.99", "100"}, {"123.45", "100.1"}, {"1", "3"}, {"1999.99", "1000"}};
        boolean allPercentsMatch = true;
        for (int i = 0; i < cases.length; i++) {
            String month = String.format("2027-%02d", i + 1);
            pg.setBudget(gina.id, month, Double.parseDouble(cases[i][1]));
            pg.addPurchase(gina.id, "Case " + i, Double.parseDouble(cases[i][0]), month + "-10");
        }
        sync(pg, gina);
        for (int i = 0; i < cases.length; i++) {
            String month = String.format("2027-%02d", i + 1);
            if (!summaryMatches(pg, gina, month)) { allPercentsMatch = false; System.out.println("  mismatch: " + cases[i][0] + " of " + cases[i][1]); }
        }
        check(allPercentsMatch, "10 tricky spent/budget pairs: the phone's percent, remaining and spent equal the server's summary");

        section("31. Changing the budget, and money with cents");
        b1.setBudget(erin.id, "2026-10", 500.456);
        check(b1.budget(erin.id, "2026-10") == 500.46 && b1.budgetStatus(erin.id, "2026-10").equals(SyncStatus.BUDGET_PENDING_SET), "typed 500.456 -> kept as 500.46, pending");
        r = sync(b1, erin);
        check(r.completed && r.pushed == 1 && summary(erin, "2026-10").optDouble("amount") == 500.46 && summaryMatches(b1, erin, "2026-10"),
                "new amount reached the server (36% of 500.46)");

        section("32. Deleting purchases");
        b1.deletePurchase(erin.id, purBelt);
        check(b1.totalSpent(erin.id, "2026-10") == 140 && b1.purchasesOfMonth(erin.id, "2026-10").size() == 2 && summary(erin, "2026-10").optDouble("spent") == 180,
                "the deleted purchase leaves the list and the total at once; the server still has it");
        r = sync(b1, erin);
        check(r.completed && r.pushed == 1 && r.pulled == 0 && b1.purchaseRaw(purBelt) == null && serverPurchase(erin, "Leather Belt") == null && summaryMatches(b1, erin, "2026-10"), "delete reached the server (1 pushed), the row is gone");
        int purGhost = b1.addPurchase(erin.id, "Bought and regretted", 10, "2026-10-20");
        b1.deletePurchase(erin.id, purGhost);
        r = sync(b1, erin);
        check(r.completed && b1.purchaseRaw(purGhost) == null && serverPurchase(erin, "Bought and regretted") == null && r.pushed == 0,
                "added then deleted before any sync: it never reaches the server (nothing pushed)");

        section("33. Offline: nothing is lost");
        Flaky down = new Flaky(erin.api);
        down.offline = true;
        b1.setBudget(erin.id, "2026-12", 250);
        int coat = b1.addPurchase(erin.id, "Winter coat", 200, "2026-12-02");
        b1.deletePurchase(erin.id, sweater);
        r = sync(b1, erin, down);
        check(r.offline && !r.completed && b1.budgetPending(erin.id) == 1 && b1.purchasePending(erin.id) == 2, "offline: sync stops, 1 budget + 2 purchase changes stay pending");
        check(b1.totalSpent(erin.id, "2026-12") == 200 && b1.totalSpent(erin.id, "2026-10") == 60, "the screens keep working offline (totals already updated)");
        down.offline = false;
        r = sync(b1, erin, down);
        check(r.completed && r.pushed == 3 && b1.budgetPending(erin.id) == 0 && b1.purchasePending(erin.id) == 0, "back online: the 3 waiting changes go through");
        check(sameBudgetsAsServer(b1, erin) && samePurchasesAsServer(b1, erin) && summaryMatches(b1, erin, "2026-12") && summaryMatches(b1, erin, "2026-10"), "phone and server identical again");

        section("34. A second device (same account)");
        Phone b2 = new Phone();
        r = sync(b2, erin);
        check(r.completed && sameBudgetsAsServer(b2, erin) && samePurchasesAsServer(b2, erin) && b2.budgetPending(erin.id) == 0 && b2.purchasePending(erin.id) == 0,
                "a new phone downloads every budget and purchase");
        check(b2.totalSpent(erin.id, "2026-10") == 60 && b2.budget(erin.id, "2026-10") == 500.46 && summaryMatches(b2, erin, "2026-10"), "its totals match the server");
        b2.setBudget(erin.id, "2026-10", 400);
        b2.addPurchase(erin.id, "Scarf from device 2", 25, "2026-10-15");
        b2.deletePurchase(erin.id, b2.purchaseByDescription(erin.id, "Grey Hoodie").getId());
        sync(b2, erin);
        r = sync(b1, erin);
        check(b1.budget(erin.id, "2026-10") == 400 && b1.purchaseByDescription(erin.id, "Scarf from device 2") != null && b1.purchaseByDescription(erin.id, "Grey Hoodie") == null,
                "budget change, new purchase and deletion made on device 2 all arrive on device 1");
        check(samePurchasesAsServer(b1, erin) && sameBudgetsAsServer(b1, erin) && summaryMatches(b1, erin, "2026-10"), "device 1 matches the server again");

        section("35. A lost answer does not duplicate the purchase");
        Flaky lossy = new Flaky(erin.api);
        lossy.losePurchaseCreateResponses = 1;
        int tie = b1.addPurchase(erin.id, "Silk tie", 33, "2026-10-21");
        String tieUuid = b1.purchaseRaw(tie).getClientUuid();
        r = sync(b1, erin, lossy);
        check(r.offline && serverPurchasesWithUuid(erin, tieUuid) == 1 && b1.purchaseRaw(tie).getSyncStatus().equals(SyncStatus.PENDING_CREATE),
                "the server got the purchase but the answer was lost: the phone still has it pending");
        r = sync(b1, erin, lossy);
        check(r.completed && serverPurchasesWithUuid(erin, tieUuid) == 1 && b1.purchaseRaw(tie).getSyncStatus().equals(SyncStatus.SYNCED)
                && b1.purchaseRaw(tie).getRemoteId() > 0, "the retry is recognised by its client_uuid: still ONE purchase on the server");
        check(summaryMatches(b1, erin, "2026-10"), "...and the month is not counted twice");

        section("35b. Deleted on the phone before it ever learned the server id");
        Flaky lossy2 = new Flaky(erin.api);
        lossy2.losePurchaseCreateResponses = 1;
        int purCap = b1.addPurchase(erin.id, "Baseball purCap", 15, "2026-10-24");
        r = sync(b1, erin, lossy2);
        check(r.offline && serverPurchase(erin, "Baseball purCap") != null && b1.purchaseRaw(purCap).getRemoteId() == 0,
                "the server has the purCap, but the phone never heard back (no server id)");
        b1.deletePurchase(erin.id, purCap);
        r = sync(b1, erin);
        check(r.completed && serverPurchase(erin, "Baseball purCap") == null && b1.purchaseRaw(purCap) == null && b1.purchaseByDescription(erin.id, "Baseball purCap") == null,
                "the server's copy was found by its client_uuid and deleted; it does not come back");
        check(summaryMatches(b1, erin, "2026-10") && samePurchasesAsServer(b1, erin), "totals are right again");

        section("36. Changes made while a sync is running");
        Flaky busy = new Flaky(erin.api);
        busy.afterSetBudgetOnServer = () -> b1.setBudget(erin.id, "2026-10", 700);
        b1.setBudget(erin.id, "2026-10", 650);
        r = sync(b1, erin, busy);
        check(r.completed && b1.budget(erin.id, "2026-10") == 700 && b1.budgetStatus(erin.id, "2026-10").equals(SyncStatus.BUDGET_PENDING_SET),
                "budget changed WHILE its push was running: the new amount is kept and stays pending");
        check(summary(erin, "2026-10").optDouble("amount") == 650, "...the server has the older 650 for now");
        r = sync(b1, erin);
        check(r.completed && summary(erin, "2026-10").optDouble("amount") == 700 && b1.budgetPending(erin.id) == 0, "the next sync sends 700");
        Flaky busy2 = new Flaky(erin.api);
        int purHat = b1.addPurchase(erin.id, "Wool purHat", 18, "2026-10-22");
        busy2.afterPurchaseCreateOnServer = () -> b1.deletePurchase(erin.id, purHat);
        r = sync(b1, erin, busy2);
        check(r.completed && b1.purchaseRaw(purHat) != null && b1.purchaseRaw(purHat).getSyncStatus().equals(SyncStatus.PENDING_DELETE) && b1.purchaseRaw(purHat).getRemoteId() > 0
                && b1.purchaseByDescription(erin.id, "Wool purHat") == null, "deleted WHILE its create was in flight: hidden, and kept as pending_delete with its server id");
        r = sync(b1, erin);
        check(r.completed && b1.purchaseRaw(purHat) == null && serverPurchase(erin, "Wool purHat") == null, "the next sync deletes it on the server");

        section("37. The server refuses one change");
        Flaky strict = new Flaky(erin.api);
        strict.refusePurchaseCreateOfDescription = "Refused thing";
        b1.addPurchase(erin.id, "Refused thing", 5, "2026-10-23");
        b1.addPurchase(erin.id, "Accepted thing", 6, "2026-10-23");
        b1.setBudget(erin.id, "2026-08", 90);
        r = sync(b1, erin, strict);
        check(r.completed && r.failed == 1 && serverPurchase(erin, "Accepted thing") != null && serverPurchase(erin, "Refused thing") == null && serverBudgets(erin).containsKey("2026-08"),
                "1 change refused (422), the others still went through");
        b1.deletePurchase(erin.id, b1.purchaseByDescription(erin.id, "Refused thing").getId());
        r = sync(b1, erin);
        check(r.completed && r.failed == 0, "after the user deletes the refused purchase, sync is clean again");

        section("38. Changes made on the server while the phone has its own");
        Purchase onServer = serverPurchase(erin, "Accepted thing");
        erin.api.deletePurchase(onServer.getRemoteId());                 // another client deletes it
        erin.api.setBudget("2026-08", 95);                                // ...and changes a budget
        r = sync(b1, erin);
        check(r.completed && b1.purchaseByDescription(erin.id, "Accepted thing") == null && b1.budget(erin.id, "2026-08") == 95,
                "a purchase deleted and a budget changed on the server reach the phone");
        b1.setBudget(erin.id, "2026-08", 120);
        erin.api.setBudget("2026-08", 111);
        r = sync(b1, erin);
        check(r.completed && summary(erin, "2026-08").optDouble("amount") == 120 && b1.budget(erin.id, "2026-08") == 120, "same month changed on both sides: the phone's pending change wins (last write wins)");
        b2 = new Phone();
        sync(b2, erin);
        check(b2.budget(erin.id, "2026-08") == 120, "...and a fresh device sees the winner");

        section("39. Privacy of budgets and purchases");
        Purchase erinCoat = serverPurchase(erin, "Winter coat");
        try { frank.api.deletePurchase(erinCoat.getRemoteId()); check(false, "frank deletes erin's purchase"); }
        catch (ApiException e) { check(e.isNotFound(), "frank cannot delete erin's purchase (404)"); }
        check(serverPurchase(erin, "Winter coat") != null, "...and it is still there");
        frank.api.setBudget("2026-10", 10);
        check(serverBudgets(erin).get("2026-10") == 700 && serverBudgets(frank).size() == 1, "frank's budget for the same month is separate from erin's");
        Phone pf = new Phone();
        r = sync(pf, frank);
        check(r.completed && pf.allPurchases(frank.id).isEmpty() && pf.budget(frank.id, "2026-10") == 10 && pf.budget(frank.id, "2026-12") == null,
                "frank's phone gets none of erin's purchases or budgets");
        Phone shared = new Phone();                                       // two accounts on one phone never mix
        sync(shared, erin); sync(shared, frank);
        check(shared.totalSpent(erin.id, "2026-12") == 200 && shared.totalSpent(frank.id, "2026-12") == 0 && shared.budget(frank.id, "2026-12") == null,
                "two accounts on the same phone keep separate budgets and purchases");

        section("40. Everything converges");
        Phone b3 = new Phone();
        sync(b3, erin); sync(b1, erin); sync(b2, erin);
        check(sameBudgetsAsServer(b1, erin) && sameBudgetsAsServer(b2, erin) && sameBudgetsAsServer(b3, erin), "three phones show exactly the server's budgets");
        check(samePurchasesAsServer(b1, erin) && samePurchasesAsServer(b2, erin) && samePurchasesAsServer(b3, erin), "...and exactly the server's purchases");
        boolean allMonths = true;
        for (String m : new String[]{"2026-08", "2026-09", "2026-10", "2026-11", "2026-12"}) allMonths &= summaryMatches(b1, erin, m) && summaryMatches(b3, erin, m);
        check(allMonths, "every month's total, remaining and percent equals the server's summary");
        check(b1.budgetPending(erin.id) == 0 && b1.purchasePending(erin.id) == 0 && b2.budgetPending(erin.id) == 0 && b2.purchasePending(erin.id) == 0, "nothing is pending on the phones any more");
        r = sync(b3, erin);
        check(r.completed && r.pushed == 0 && r.pulled == 0, "a final sync changes nothing");


        // =============================================================================================
        //                                   INCREMENT 4: LOCAL STYLE CATALOG
        // =============================================================================================
        section("41. Local Style catalog: the phone keeps a copy of the server's brands");
        mysql("DELETE FROM rate_events");
        mysql("DELETE FROM brands WHERE name LIKE 'ZZ Sync%'");           // leftovers of an interrupted run
        User ines = register("Ines Admin");
        User hana = register("Hana Reader");
        boolean canPromote = mysql("UPDATE users SET role = 'admin' WHERE id = " + ines.id);
        if (!canPromote) {
            System.out.println("  SKIP  catalog checks (mysql not available or login refused: run  export MYSQL_PWD=yourpassword  first)");
        } else {
            try {
                Phone ph = new Phone();
                r = sync(ph, hana);
                check(r.completed && sameCatalogAsServer(ph, hana), "a new phone downloads the catalog (whatever it holds, here maybe nothing)");
                int base = ph.catalog().size();

                int idA = addBrand(ines, "ZZ Sync Brand A", "clothing", "50-150 TND", "zz-sync-a.tn");
                int idB = addBrand(ines, "zz sync brand b", "shoes", null, null);
                check(ph.brandByName("ZZ Sync Brand A") == null, "the administrator added 2 brands on the server: the phone does not have them yet");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 2 && ph.catalog().size() == base + 2 && sameCatalogAsServer(ph, hana), "the next sync brings the 2 new brands (2 pulled)");
                Brand a = ph.brandByName("ZZ Sync Brand A"), b = ph.brandByName("zz sync brand b");
                check(a != null && a.getId() == idA && a.getCategory().equals("clothing") && a.getPriceRange().equals("50-150 TND") && a.getWebsiteUrl().equals("https://zz-sync-a.tn") && a.hasWebsite(),
                        "all the fields arrive; the website got https:// from the server");
                check(b != null && b.getId() == idB && b.getPriceRange().equals("") && b.getWebsiteUrl().equals("") && !b.hasWebsite(),
                        "a brand without price range or website has empty texts (not the word \"null\")");
                List<Brand> sorted = ph.catalog();
                int posA = -1, posB = -1;
                for (int i = 0; i < sorted.size(); i++) { if (sorted.get(i).getId() == idA) posA = i; if (sorted.get(i).getId() == idB) posB = i; }
                check(posA >= 0 && posB == posA + 1 || posA >= 0 && posB > posA, "the list is sorted A to Z ignoring upper/lower case (A before b)");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 0 && r.pushed == 0, "a second sync changes nothing");

                editBrand(ines, idA, "ZZ Sync Brand A2", "clothing", "20-40 TND", "http://zz-sync-a.tn/shop");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("ZZ Sync Brand A") == null && ph.brandByName("ZZ Sync Brand A2") != null
                        && ph.brandByName("ZZ Sync Brand A2").getId() == idA && ph.brandByName("ZZ Sync Brand A2").getPriceRange().equals("20-40 TND")
                        && sameCatalogAsServer(ph, hana), "a brand edited by the administrator is updated on the phone (same id, no duplicate)");

                // One single field changed at a time: each one must be noticed
                editBrand(ines, idA, "ZZ Sync Brand A2", "clothing", "20-40 TND", "https://zz-sync-a.tn/new-page");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("ZZ Sync Brand A2").getWebsiteUrl().equals("https://zz-sync-a.tn/new-page"), "only the website changed: noticed");
                editBrand(ines, idA, "ZZ Sync Brand A2", "clothing", "25-45 TND", "https://zz-sync-a.tn/new-page");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("ZZ Sync Brand A2").getPriceRange().equals("25-45 TND"), "only the price range changed: noticed");
                editBrand(ines, idA, "ZZ Sync Brand A2", "shoes", "25-45 TND", "https://zz-sync-a.tn/new-page");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("ZZ Sync Brand A2").getCategory().equals("shoes"), "only the category changed: noticed");
                editBrand(ines, idA, "ZZ Sync Brand A3", "shoes", "25-45 TND", "https://zz-sync-a.tn/new-page");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("ZZ Sync Brand A3") != null && ph.brandByName("ZZ Sync Brand A2") == null, "only the name changed: noticed");
                editBrand(ines, idA, "ZZ Sync Brand A2", "shoes", "25-45 TND", "https://zz-sync-a.tn/new-page");
                sync(ph, hana);

                Flaky off = new Flaky(hana.api);
                off.offline = true;
                removeBrand(ines, idB);
                r = sync(ph, hana, off);
                check(r.offline && !r.completed && ph.brandByName("zz sync brand b") != null && ph.brandByName("ZZ Sync Brand A2") != null,
                        "offline: the phone keeps showing its last copy of the catalog");
                r = sync(ph, hana);
                check(r.completed && r.pulled == 1 && ph.brandByName("zz sync brand b") == null && sameCatalogAsServer(ph, hana),
                        "back online: the brand the administrator removed disappears");

                Phone other = new Phone();
                sync(other, ines);
                check(sameCatalogAsServer(other, ines) && other.brandByName("ZZ Sync Brand A2") != null, "every user and every device gets the same catalog (the administrator too)");

                // Nothing the catalog does touches the other data
                check(ph.budRecs.isEmpty() && ph.purRows.isEmpty(), "the catalog sync does not create budget or purchase rows");

                removeBrand(ines, idA);
                r = sync(ph, hana);
                check(r.completed && ph.catalog().size() == base && sameCatalogAsServer(ph, hana), "after the test brands are removed, the catalog is back to " + base);
            } finally {
                mysql("DELETE FROM brands WHERE name LIKE 'ZZ Sync%'");
            }
        }

        // =============================================================================================
        //                       "ALSO ADD IT TO MY WARDROBE" (a purchase that creates an item)
        // =============================================================================================
        section("42. A purchase that also goes into the wardrobe");
        User lena = register("Lena Shopper");
        Phone lp = new Phone();
        String longText = "Veste en cuir \u2013 \u00e9dition limit\u00e9e \uD83D\uDC57  \n " + repeat("x", 120);          // 150+ characters, accents, emoji, line break
        ClothingItem made = PurchaseToItem.toWardrobeItem(longText, 129.9, "2026-10-14", "jacket", "Black");
        int madeId = lp.add(lena.id, made.getName(), made.getCategory(), made.getColor(), made.getPrice(), made.getDateAdded());
        lp.setBudget(lena.id, "2026-10", 400);
        int madePurchase = lp.addPurchase(lena.id, "Leather jacket", 129.9, "2026-10-14");
        r = sync(lp, lena);
        check(r.completed && r.failed == 0 && r.pushed == 3, "the item, the purchase and the budget all reach the server (nothing refused)");
        List<ClothingItem> lenaItems = lena.api.pullItems();
        ClothingItem madeOnServer = lenaItems.size() == 1 ? lenaItems.get(0) : null;
        check(madeOnServer != null && madeOnServer.getName().equals(made.getName()) && madeOnServer.getCategory().equals("jacket") && madeOnServer.getColor().equals("Black")
                && madeOnServer.getPrice() == 129.9 && madeOnServer.getDateAdded().equals("2026-10-14"), "the server holds the item exactly as built from the purchase (name cut to 100, price, date)");
        check(made.getName().codePointCount(0, made.getName().length()) <= 100 && made.getName().indexOf('\n') < 0, "the name respects the server's limit");
        check(lp.purchaseRaw(madePurchase).getRemoteId() > 0 && summaryMatches(lp, lena, "2026-10"), "the purchase counts in the budget as usual (129.9 of 400)");
        Phone lp2 = new Phone();
        sync(lp2, lena);
        check(lp2.byName(lena.id, made.getName()) != null && lp2.purchaseByDescription(lena.id, "Leather jacket") != null, "a second device gets BOTH the item and the purchase");

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " SYNC CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        System.exit(failed == 0 ? 0 : 1);
    }
}

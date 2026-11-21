import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.network.AiProblem;
import com.chicflow.tunisia.network.AiSuggestion;
import com.chicflow.tunisia.utils.AiOutfitResolver;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Tests of the app's side of the AI feature (plain Java, no phone needed):
 *  - AiSuggestion.fromJson reads the server's answer
 *  - AiOutfitResolver turns server ids into the phone's clothes and refuses anything strange
 * The JSON below was captured from the real ai/suggest.php endpoint (see backend/tests/ai_test.php).
 */
public class AiClientTest {

    static int passed = 0, failed = 0;

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }

    /** A wardrobe: local ids 1.. , server ids 221.. (the two never match, as on a real phone). */
    static List<ClothingItem> wardrobe() {
        List<ClothingItem> list = new ArrayList<>();
        String[][] rows = {{"White Oxford Shirt", "shirt"}, {"Navy Chinos", "trousers"}, {"Brown Leather Shoes", "shoes"}, {"Grey Jacket", "jacket"}};
        for (int i = 0; i < rows.length; i++) {
            ClothingItem item = new ClothingItem(i + 1, rows[i][0], rows[i][1], "White", 0, null, "2026-10-01");
            item.setRemoteId(221 + i);
            list.add(item);
        }
        ClothingItem pending = new ClothingItem(9, "Not synced yet", "shirt", "Red", 0, null, "2026-10-01");   // remote id 0
        list.add(pending);
        return list;
    }

    static AiSuggestion parse(String json) throws Exception {
        return AiSuggestion.fromJson(new JSONObject(json).optJSONObject("data"));
    }

    static String suggestion(String ids, String extra) {
        return "{\"success\":true,\"data\":{\"suggestion\":{\"name\":\"Fake outfit\",\"occasion\":\"work\",\"item_ids\":" + ids
                + ",\"explanation\":\"Because the colors match.\",\"source\":\"ai\"" + extra + "}}}";
    }

    public static void main(String[] args) throws Exception {
        System.out.println("\n== Reading the server answer ==");
        String real = "{\"success\":true,\"data\":{\"suggestion\":{\"name\":\"Fake outfit\",\"occasion\":\"work\",\"item_ids\":[221,222,223],"
                + "\"explanation\":\"Because the colors match.\",\"source\":\"ai\"}}}";
        AiSuggestion s = parse(real);
        check(s != null && s.name.equals("Fake outfit") && s.occasion.equals("work") && s.serverItemIds.equals(Arrays.asList(221, 222, 223))
                && s.explanation.equals("Because the colors match."), "the real server answer is read correctly");
        check(parse(suggestion("[221,222]", "")) != null, "a shorter list is fine");
        check(parse("{\"success\":true,\"data\":{}}") == null && parse("{\"success\":true}") == null, "no suggestion -> null");
        check(parse(suggestion("\"221,222\"", "")) == null && parse(suggestion("null", "")) == null, "item_ids not a list -> null");
        check(parse(suggestion("[221,\"x\"]", "")) == null && parse(suggestion("[221,0]", "")) == null && parse(suggestion("[221,-5]", "")) == null, "an id that is not a positive number -> null");
        check(parse(real.replace("\"source\":\"ai\"", "\"source\":\"rules\"")) == null && parse(real.replace(",\"source\":\"ai\"", "")) == null, "a source that is not \"ai\" -> null");
        check(parse(real.replace("\"name\":\"Fake outfit\"", "\"name\":\"  \"")) == null, "a blank name -> null");
        check(parse(real.replace(",\"explanation\":\"Because the colors match.\"", "")).explanation.equals(""), "a missing explanation becomes empty");
        check(AiSuggestion.fromJson(null) == null, "null data -> null");

        System.out.println("\n== Using the suggestion with the phone's clothes ==");
        List<ClothingItem> w = wardrobe();
        List<ClothingItem> pieces = AiOutfitResolver.resolve(s, "work", w);
        check(pieces != null && pieces.size() == 3 && pieces.get(0).getId() == 1 && pieces.get(1).getId() == 2 && pieces.get(2).getId() == 3,
                "server ids 221,222,223 become the phone's own items 1,2,3, in the AI's order");
        check(AiOutfitResolver.resolve(parse(suggestion("[223,221]", "")), "work", w).get(0).getId() == 3, "the order of the AI is kept");
        check(AiOutfitResolver.resolve(s, "casual", w) == null, "an outfit for another occasion than requested -> refused");
        check(AiOutfitResolver.resolve(parse(suggestion("[221,999]", "")), "work", w) == null, "one piece the phone does not have -> the whole suggestion is refused");
        check(AiOutfitResolver.resolve(parse(suggestion("[221,222]", "")), "work", new ArrayList<ClothingItem>(w.subList(1, 3))) == null, "a piece deleted from the phone meanwhile -> refused");
        check(AiOutfitResolver.resolve(parse(suggestion("[221,222,222]", "")), "work", w) == null, "the same piece twice -> refused");
        check(AiOutfitResolver.resolve(parse(suggestion("[221]", "")), "work", w) == null, "only 1 piece -> refused");
        List<ClothingItem> big = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            ClothingItem item = new ClothingItem(i + 1, "Piece " + i, "shirt", "White", 0, null, "2026-10-01");
            item.setRemoteId(301 + i);
            big.add(item);
        }
        check(AiOutfitResolver.resolve(parse(suggestion("[301,302,303,304,305,306]", "")), "work", big).size() == 6, "exactly 6 different pieces are fine");
        check(AiOutfitResolver.resolve(parse(suggestion("[301,302,303,304,305,306,307]", "")), "work", big) == null, "7 different pieces -> refused");
        check(AiOutfitResolver.resolve(parse(suggestion("[221,222,223,224]", "")), "work", w).size() == 4, "4 pieces are fine");
        List<ClothingItem> pendingOnly = new ArrayList<>();
        ClothingItem p1 = new ClothingItem(1, "A", "shirt", "Red", 0, null, "2026-10-01");
        ClothingItem p2 = new ClothingItem(2, "B", "trousers", "Red", 0, null, "2026-10-01");
        pendingOnly.add(p1); pendingOnly.add(p2);
        check(AiOutfitResolver.resolve(parse(suggestion("[1,2]", "")), "work", pendingOnly) == null, "local ids are never confused with server ids (items not synced have no server id)");
        check(AiOutfitResolver.resolve(null, "work", w) == null, "null suggestion -> null");

        System.out.println("\n== Which clothes can the AI use? ==");
        check(AiOutfitResolver.countKnownByServer(w) == 4, "only synced clothes count (4 of 5)");
        check(AiOutfitResolver.countKnownByServer(pendingOnly) == 0 && AiOutfitResolver.countKnownByServer(new ArrayList<ClothingItem>()) == 0, "nothing synced yet -> 0 (the app uses its own rules)");

        System.out.println("\n== Why the AI was not used ==");
        check(AiProblem.fromHttpStatus(-1) == AiProblem.OFFLINE && AiProblem.fromHttpStatus(0) == AiProblem.OFFLINE, "no connection (-1) -> OFFLINE");
        check(AiProblem.fromHttpStatus(503) == AiProblem.NOT_CONFIGURED, "503 (no key on the server) -> NOT_CONFIGURED");
        check(AiProblem.fromHttpStatus(429) == AiProblem.BUSY, "429 (busy, or this user's allowance is used up) -> BUSY");
        check(AiProblem.fromHttpStatus(422) == AiProblem.NOT_SYNCED, "422 (fewer than 2 clothes known by the server) -> NOT_SYNCED");
        check(AiProblem.fromHttpStatus(502) == AiProblem.SERVER_ERROR && AiProblem.fromHttpStatus(500) == AiProblem.SERVER_ERROR && AiProblem.fromHttpStatus(401) == AiProblem.SERVER_ERROR
                && AiProblem.fromHttpStatus(404) == AiProblem.SERVER_ERROR, "502, 500, 401, 404 -> SERVER_ERROR");
        check(AiProblem.values().length == 6, "six different reasons, each with its own sentence on the screen");

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " AI CLIENT CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        System.exit(failed == 0 ? 0 : 1);
    }
}

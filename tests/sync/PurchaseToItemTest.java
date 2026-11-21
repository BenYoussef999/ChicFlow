import com.chicflow.tunisia.models.ClothingItem;
import com.chicflow.tunisia.utils.PurchaseToItem;

/** "Also add it to my wardrobe": how a purchase becomes a clothing item (plain Java, no phone needed). */
public class PurchaseToItemTest {

    static int passed = 0, failed = 0;

    static void check(boolean ok, String label) {
        if (ok) { passed++; System.out.println("  PASS  " + label); }
        else { failed++; System.out.println("  FAIL  " + label); }
    }

    static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    public static void main(String[] args) {
        System.out.println("\n== Purchase -> wardrobe item ==");
        ClothingItem item = PurchaseToItem.toWardrobeItem("Grey Hoodie", 59.9, "2026-10-05", "shirt", "Grey");
        check(item.getId() == 0 && item.getName().equals("Grey Hoodie") && item.getCategory().equals("shirt") && item.getColor().equals("Grey")
                && item.getPrice() == 59.9 && item.getDateAdded().equals("2026-10-05") && item.getPhotoUrl() == null && item.getRemoteId() == 0,
                "name, category, color, price and date are copied; the item is new (no id yet, no photo)");
        check(PurchaseToItem.toWardrobeItem("  Blue   Jeans \n slim ", 1, "2026-10-05", "trousers", "Blue").getName().equals("Blue Jeans slim"), "spaces and line breaks are collapsed and trimmed");
        check(PurchaseToItem.toWardrobeItem("Veste en cuir \u2013 \u00e9dition limit\u00e9e", 1, "2026-10-05", "jacket", "Black").getName().equals("Veste en cuir \u2013 \u00e9dition limit\u00e9e"), "accents and dashes are kept");

        String exactly100 = repeat("a", 100);
        check(PurchaseToItem.toWardrobeItem(exactly100, 1, "2026-10-05", "other", "Red").getName().equals(exactly100), "100 characters: kept as is");
        String cut = PurchaseToItem.toWardrobeItem(repeat("b", 150), 1, "2026-10-05", "other", "Red").getName();
        check(cut.length() == 100 && cut.equals(repeat("b", 100)), "a 150-character purchase description is cut to 100 (the clothing name limit)");
        String emoji = "\uD83D\uDC57"; // a dress emoji: 2 Java chars, 1 character
        String emojiName = PurchaseToItem.toWardrobeItem(repeat(emoji, 120), 1, "2026-10-05", "other", "Red").getName();
        check(emojiName.codePointCount(0, emojiName.length()) == 100 && emojiName.equals(repeat(emoji, 100)), "emoji are counted as one character and never cut in half");
        String trailing = PurchaseToItem.toWardrobeItem(repeat("c", 99) + " " + repeat("d", 40), 1, "2026-10-05", "other", "Red").getName();
        check(trailing.equals(repeat("c", 99)), "a space left at the cut is removed");
        check(PurchaseToItem.toWardrobeItem(null, 1, "2026-10-05", "other", "Red").getName().equals(""), "null description -> empty name (the dialog never allows it)");
        check(PurchaseToItem.toWardrobeItem("Shoes", 999999, "2026-10-05", "shoes", "Black").getPrice() == 999999, "the highest price the server accepts is passed through");

        System.out.println("\n" + (failed == 0 ? "ALL " + passed + " PURCHASE-TO-ITEM CHECKS PASSED" : failed + " FAILED, " + passed + " passed"));
        System.exit(failed == 0 ? 0 : 1);
    }
}

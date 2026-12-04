package se.lecani.Receiptory;

import java.util.List;
import java.util.regex.Pattern;

final class ReceiptCategorizer {
    private static final Pattern SUPERMARKET = words("supermarket|grocery");
    private static final Pattern RESTAURANT = words(
            "restaurang|restaurant|pizzeria|cafe|bistro|diner|burger king|espresso house");
    private static final Pattern PREPARED_FOOD = words("pizza|espresso|latte|cappuccino|burger|taco|sushi");
    private static final Pattern TRANSPORT = words("circle k|okq8|preem|st1|shell|parking|parkering|uber|taxi");
    private static final Pattern HEALTH = words("apotek\\w*|pharmacy");
    private static final Pattern HARDWARE = words("hardware");

    private ReceiptCategorizer() {}

    static String merchantId(String displayName) {
        MerchantDirectory.Merchant merchant = MerchantDirectory.exact(ReceiptParser.key(displayName));
        return merchant == null ? "" : merchant.id;
    }

    static String suggest(String merchant, List<ReceiptItem> items) {
        return suggest(merchantId(merchant), merchant, items);
    }

    static String suggest(String merchantId, String merchant, List<ReceiptItem> items) {
        for (MerchantDirectory.Merchant entry : MerchantDirectory.ENTRIES) {
            if (entry.id.equals(merchantId) && !entry.category.isEmpty()) return entry.category;
        }
        String name = ReceiptParser.key(merchant);
        if (SUPERMARKET.matcher(name).find()) return "Supermarket";
        if (RESTAURANT.matcher(name).find()) return "Restaurant";
        if (TRANSPORT.matcher(name).find()) return "Transport";
        if (HEALTH.matcher(name).find()) return "Health";
        if (HARDWARE.matcher(name).find()) return "Hardware";
        int prepared = 0;
        for (ReceiptItem item : items) {
            if (item.kind == ReceiptItem.Kind.PRODUCT
                    && PREPARED_FOOD.matcher(ReceiptParser.key(item.name)).find() && ++prepared >= 2) {
                return "Restaurant";
            }
        }
        return "Other";
    }

    private static Pattern words(String alternatives) {
        return Pattern.compile("\\b(?:" + alternatives + ")\\b");
    }
}

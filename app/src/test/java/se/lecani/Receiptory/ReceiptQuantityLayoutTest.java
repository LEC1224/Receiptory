package se.lecani.Receiptory;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class ReceiptQuantityLayoutTest {
    @Test
    public void readsNumberedArticleWithEqualUnitAndLinePrice() {
        ReceiptExtraction result = parse("Blå färgrulle", "123456\t1 X\t30,00\t30,00", "TOTAL\t30,00");
        assertFalse(result.itemsNeedReview);
        ReceiptItem item = result.items.get(0);
        assertEquals("Blå färgrulle", item.name);
        assertEquals("123456", item.sku);
        assertQuantity(item, "1", 3000);
    }

    @Test
    public void repairsOneItemMarkOnlyWithAnArticleCodeAndExactAmount() {
        ReceiptExtraction result = parse("123456  Stålbricka", "|* 30,00\t30,00", "TOTAL\t30,00");
        assertFalse(result.itemsNeedReview);
        assertQuantity(result.items.get(0), "1", 3000);

        ReceiptExtraction mismatch = parse("123456  Stålbricka", "|* 29,00\t30,00", "TOTAL\t30,00");
        assertTrue(mismatch.items.isEmpty() || mismatch.items.get(0).quantity == null);
    }

    @Test
    public void restoresDigitAndRateSpellingOnlyWhenTheAmountChecksOut() {
        ReceiptExtraction result = parse("Te i lösvikt", "4 artiklar á", "12,9o\t51,60", "TOTAL\t51,60");
        assertFalse(result.itemsNeedReview);
        assertQuantity(result.items.get(0), "4", 1290);

        ReceiptExtraction weight = parse("Sallad", "0,346kg*49 95kr/ks\t17,28", "TOTAL\t17,28");
        assertFalse(weight.itemsNeedReview);
        assertQuantity(weight.items.get(0), "0.346", 4995);
        assertEquals("kg", weight.items.get(0).quantityUnit);
    }

    @Test
    public void depositQuantityCanLoseASpeckButNotARealDecimal() {
        ReceiptExtraction result = parse("+PANT FLASKA .2st*2,00\t4,00", "TOTAL\t4,00");
        assertFalse(result.itemsNeedReview);
        assertEquals(ReceiptItem.Kind.DEPOSIT, result.items.get(0).kind);
        assertQuantity(result.items.get(0), "2", 200);

        ReceiptExtraction half = parse("+PANT FLASKA 0.5st*2,00\t1,00", "TOTAL\t1,00");
        assertQuantity(half.items.get(0), "0.5", 200);
    }

    private static void assertQuantity(ReceiptItem item, String quantity, long price) {
        assertNotNull(item.rawName, item.quantity);
        assertEquals(quantity, item.quantity.stripTrailingZeros().toPlainString());
        assertEquals(Long.valueOf(price), item.unitPriceMinor);
    }

    private static ReceiptExtraction parse(String... rows) {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        int y = 100;
        for (String row : rows) {
            int x = 25;
            for (String column : row.split("\\t")) {
                int right = x + 7 * column.length();
                words.add(new ReceiptLayout.Word(column, x, y, right, y + 19));
                x = right + 34;
            }
            y += 31;
        }
        return ReceiptParser.parse(words, Locale.forLanguageTag("sv-SE"));
    }
}

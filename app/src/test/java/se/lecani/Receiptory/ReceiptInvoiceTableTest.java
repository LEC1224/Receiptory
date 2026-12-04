package se.lecani.Receiptory;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class ReceiptInvoiceTableTest {
    @Test
    public void tiltedTableSeparatesUnitPricesFeesAndSectionSummaries() {
        ReceiptInvoiceTable.Result table = ReceiptInvoiceTable.recover(invoice("39,60"), "kontantfaktura", 19800L);
        assertNotNull(table);
        assertEquals(19800L, table.total);
        assertEquals(4, table.items.size());
        assertEquals("Montering", table.items.get(0).name);
        assertEquals(8000L, table.items.get(0).amountMinor);
        assertEquals("2", table.items.get(0).quantity.toPlainString());
        assertEquals(Long.valueOf(4000), table.items.get(0).unitPriceMinor);
        assertEquals(7830L, table.items.get(1).amountMinor);
        assertEquals("7830", table.items.get(1).evidence.get(3).text);
        assertEquals(ReceiptItem.Kind.FEE, table.items.get(2).kind);
        assertEquals(ReceiptItem.Kind.TAX, table.items.get(3).kind);
        assertEquals(3960L, table.items.get(3).amountMinor);
    }

    @Test
    public void doesNotFillInvoiceRowsWhenPrintedChecksConflictOrContextIsMissing() {
        assertNull(ReceiptInvoiceTable.recover(invoice("39,50"), "kontantfaktura", 19800L));
        assertNull(ReceiptInvoiceTable.recover(invoice("39,60"), "kontantfaktura", 19900L));
        assertNull(ReceiptInvoiceTable.recover(invoice("39,60"), "kassakvitto", 19800L));
    }

    private static List<ReceiptLayout.Word> invoice(String tax) {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        row(words, 100, "0 Beskrivning", "200 Antal", "330 Pris", "455 Belopp");
        row(words, 126, "0 Jobb", "32 1");
        row(words, 152, "0 Montering", "223 2", "331 40,00", "458 80,00");
        row(words, 178, "0 Reservdel", "223 3", "331 26,10", "458 7830");
        row(words, 204, "304 Delsumma,", "388 SEK", "450 158,30");
        row(words, 230, "264 Delsumma", "336 inkl.", "372 moms", "450 197,88");
        row(words, 280, "0 Miljöavgift", "223 1", "340 0,10", "470 0,10");
        row(words, 306, "177 Totalt,", "232 SEK", "450 158,40");
        row(words, 332, "177 25%", "215 moms", "331 158,40", "454 " + tax);
        row(words, 358, "177 Totalt", "233 inkl.", "270 moms,", "326 SEK", "450 198,00");
        return words;
    }

    private static void row(List<ReceiptLayout.Word> words, float y, String... fields) {
        for (String field : fields) {
            String[] token = field.split(" ", 2);
            float x = Float.parseFloat(token[0]);
            float right = x + token[1].length() * 7;
            float tilted = y + (x + right) * .027f;
            words.add(new ReceiptLayout.Word(token[1], x, tilted - 8, right, tilted + 8));
        }
    }
}

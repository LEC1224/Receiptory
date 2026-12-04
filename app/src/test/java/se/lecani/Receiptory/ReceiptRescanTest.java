package se.lecani.Receiptory;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import static org.junit.Assert.*;
import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

public class ReceiptRescanTest {
    @Test public void fillingMissingTotalClearsTheOldArithmeticWarning() {
        Receipt saved = receipt(null);
        saved.itemsNeedReview = true;
        Receipt updated = ReceiptRescan.merge(saved, extraction(), false, 500);
        assertEquals(30.75, updated.total, .001);
        assertFalse(updated.itemsNeedReview);
        assertEquals("Edited store", updated.merchant);
        assertEquals("2026-11-10", updated.date);
        assertSame(saved.items.get(0), updated.items.get(0));
        assertNull(saved.total);
    }

    @Test public void fillMissingPreservesSavedValuesAndFlagsMismatchedItems() {
        Receipt saved = receipt(40.0);
        Receipt updated = ReceiptRescan.merge(saved, extraction(), false, 500);
        assertEquals(40.0, updated.total, .001);
        assertTrue(updated.itemsNeedReview);
        assertEquals("Edited store", updated.merchant);
        assertEquals("2026-11-10", updated.date);
    }

    @Test public void replaceUsesFreshDetailsAndRetainsReceiptIdentityPhotoAndCategory() {
        Receipt saved = receipt(40.0);
        saved.archived = true;
        Receipt updated = ReceiptRescan.merge(saved, extraction(), true, 500);
        assertEquals("Market", updated.merchant);
        assertEquals("2026-11-11", updated.date);
        assertEquals(30.75, updated.total, .001);
        assertEquals(2, updated.items.size());
        assertFalse(updated.itemsNeedReview);
        assertEquals(saved.id, updated.id);
        assertEquals(saved.photoPath, updated.photoPath);
        assertEquals(saved.categoryId, updated.categoryId);
        assertEquals(saved.createdAt, updated.createdAt);
        assertTrue(updated.archived);
        assertEquals(500, updated.aiScannedAt);
        assertEquals("TOTAL 30.75", updated.rawText);
    }

    @Test public void legacyPlaceholderNamesAreFilled() {
        Receipt saved = receipt(null);
        saved.merchant = "Unknown merchant";
        saved.date = "";
        Receipt updated = ReceiptRescan.merge(saved, extraction(), false, 500);
        assertEquals("Market", updated.merchant);
        assertEquals("2026-11-11", updated.date);
    }

    @Test public void improveUpdatesAutomaticStoreWithoutReplacingUserDateOrItems() {
        Receipt saved = receipt(30.75);
        saved.scanDetails.origins.put(MERCHANT, ReceiptScanDetails.Origin.SCAN);
        saved.scanDetails.edited(DATE);
        saved.scanDetails.edited(ITEMS);
        Receipt updated = ReceiptRescan.merge(saved, extraction(), ReceiptRescan.Mode.IMPROVE, 500);
        assertEquals("Market", updated.merchant);
        assertEquals(saved.date, updated.date);
        assertSame(saved.items.get(0), updated.items.get(0));
        assertEquals(saved.categoryId, updated.categoryId);
        assertFalse(updated.itemsNeedReview);
    }

    @Test public void missingOrConflictingNewValuesKeepExistingAutomaticValues() {
        Receipt saved = receipt(30.75);
        saved.scanDetails.apply(extraction(), MERCHANT);
        saved.scanDetails.apply(extraction(), TOTAL);
        EnumMap<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);
        issues.put(MERCHANT, "Check the store.");
        issues.put(TOTAL, "Conflicting totals.");
        ReceiptExtraction partial = new ReceiptExtraction("Garbled", "", null, "unreadable",
                Collections.emptyList(), true, "", "", Collections.emptyMap(), issues);
        Receipt updated = ReceiptRescan.merge(saved, partial, ReceiptRescan.Mode.IMPROVE, 500);
        assertEquals(saved.merchant, updated.merchant);
        assertEquals(saved.total, updated.total);
        assertEquals("Conflicting totals.", updated.scanDetails.issues.get(TOTAL));
    }

    @Test public void matchingTotalExcludesTenderAndInformationalRows() {
        Receipt saved = receipt(30.75);
        saved.items = Arrays.asList(new ReceiptItem("Goods", 30.75),
                new ReceiptItem("Card", "CARD 30.75", ReceiptItem.Kind.PAYMENT, null, "", null,
                        3075, "", "", Collections.emptyList(), ""));
        assertTrue(ReceiptRescan.reconciles(saved));
    }

    @Test public void sourceLocationProtectsOneEditedRowWhileOtherRowsImprove() {
        Receipt saved = receipt(30.75);
        saved.scanDetails.origins.put(ITEMS, ReceiptScanDetails.Origin.SCAN);
        ReceiptItem first = at("G00ds", 4000, .2f);
        ReceiptItem corrected = first.edited("Goods", 40, first.kind, null, "", null);
        saved.items = Arrays.asList(corrected, at("Discont", -925, .3f));
        ReceiptExtraction scan = new ReceiptExtraction("Market", "2026-11-10", 30.75, "new",
                Arrays.asList(at("Gooods", 4000, .201f), at("Discount", -925, .3f)), false);
        Receipt updated = ReceiptRescan.merge(saved, scan, ReceiptRescan.Mode.IMPROVE, 500);
        assertSame(corrected, updated.items.get(0));
        assertEquals("Discount", updated.items.get(1).name);

        ReceiptExtraction ambiguous = new ReceiptExtraction("Market", "2026-11-10", 30.75, "new",
                Arrays.asList(at("Goods", 4000, .201f), at("Discount", -925, .202f)), false);
        assertTrue(ReceiptRescan.sameItems(saved.items,
                ReceiptRescan.merge(saved, ambiguous, ReceiptRescan.Mode.IMPROVE, 500).items));
    }

    private static ReceiptItem at(String name, long amount, float top) {
        ScanEvidence source = new ScanEvidence(name, "source",
                new float[]{.1f,top,.7f,top,.7f,top+.02f,.1f,top+.02f}, null);
        return new ReceiptItem(name, name, ReceiptItem.Kind.PRODUCT, null, "", null,
                amount, "", "", Collections.singletonList(source), "");
    }

    private static Receipt receipt(Double total) {
        return new Receipt("id", "custom-category", "Edited store", "2026-11-10", total, "photo.jpg",
                Collections.singletonList(new ReceiptItem("Edited item", 30.75)), "old scan", 1);
    }

    private static ReceiptExtraction extraction() {
        return new ReceiptExtraction("Market", "2026-11-11", 30.75, "TOTAL 30.75",
                Arrays.asList(new ReceiptItem("Goods", 40), new ReceiptItem("Discount", -9.25)), false);
    }
}

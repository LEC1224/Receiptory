package se.lecani.Receiptory;

import org.junit.Test;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class ReceiptScanSelectionTest {
    @Test public void reconciledReadingWinsOverNoisySinglePass() {
        ReceiptExtraction noisy = reading(300.75, true);
        ReceiptExtraction clear = reading(309.75, false);
        assertSame(clear, ReceiptScanSelection.choose(Arrays.asList(noisy, clear)));
    }

    @Test public void equallyCredibleConflictsRemainForReview() {
        for (boolean review : new boolean[]{true, false}) {
            ReceiptExtraction result = ReceiptScanSelection.choose(Arrays.asList(
                    reading(300.75, review), reading(309.75, review)));
            assertNull(result.total);
            assertTrue(result.itemsNeedReview);
            assertTrue(result.rawText.contains("300.75"));
            assertTrue(result.rawText.contains("309.75"));
        }
    }

    @Test public void missingFieldsTriggerRecovery() {
        assertFalse(ReceiptScanSelection.complete(reading(null, true)));
        assertFalse(ReceiptScanSelection.complete(reading(309.75, true)));
        assertTrue(ReceiptScanSelection.complete(reading(309.75, false)));
    }

    @Test public void merchantCanComeFromDifferentReadingThanCoherentItems() {
        ReceiptExtraction amounts = reading(309.75, false);
        ScanEvidence header = new ScanEvidence("HEMKÖP", "Store header", null, .92f);
        ReceiptExtraction store = new ReceiptExtraction("Hemköp", "", null, "HEMKÖP",
                Collections.emptyList(), true, "hemkop", "",
                Collections.singletonMap(ReceiptExtraction.Field.MERCHANT, header), Collections.emptyMap());
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(amounts, store));
        assertEquals("Hemköp", selected.merchant);
        assertEquals(amounts.total, selected.total);
        assertEquals(amounts.items, selected.items);
        assertSame(header, selected.evidence.get(ReceiptExtraction.Field.MERCHANT));
    }

    @Test public void clearOriginalStoreNameCanWinWithoutReplacingTheItemReading() {
        ReceiptExtraction crop = merchant("ortens Kafé", "Receipt crop", .82f, .12f, false);
        ReceiptExtraction original = merchant("Sortens Kafé", "Original", .91f, .12f, true);
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(original, crop));
        assertEquals("Sortens Kafé", selected.merchant);
        assertEquals(crop.items, selected.items);
        assertSame(crop, ReceiptScanSelection.choose(Arrays.asList(
                merchant("Sortens Kafé", "Original", .91f, .20f, true), crop)));
        assertSame(crop, ReceiptScanSelection.choose(Arrays.asList(
                merchant("Sortens Livs", "Original", .91f, .12f, true), crop)));
    }

    @Test public void visiblyDamagedLogoStillNeedsAConfidenceGainInTheSameSpot() {
        ReceiptExtraction crop = merchant("-avsvikens Papper AB", "Receipt crop", .63f, .12f, false);
        ReceiptExtraction original = merchant("Havsvikens Papper AB", "Original", .81f, .12f, true);
        assertEquals(original.merchant, ReceiptScanSelection.choose(Arrays.asList(original, crop)).merchant);
        ReceiptExtraction plausible = merchant("-avsvikens Papper AB", "Receipt crop", .75f, .12f, false);
        assertSame(plausible, ReceiptScanSelection.choose(Arrays.asList(original, plausible)));
    }

    private static ReceiptExtraction merchant(String name, String pass, float confidence, float y, boolean review) {
        ScanEvidence evidence = new ScanEvidence(name, pass,
                new float[]{.2f, y, .5f, y, .5f, y + .03f, .2f, y + .03f}, confidence);
        return new ReceiptExtraction(name, "2026-11-11", 2000L, name,
                Collections.singletonList(new ReceiptItem(review ? "Unclear" : "Coffee", 20)), review, "", "",
                Collections.singletonMap(ReceiptExtraction.Field.MERCHANT, evidence), Collections.emptyMap());
    }

    @Test public void twoPassesCanRecoverDepositAtSameAmountPosition() {
        ReceiptExtraction crop = depositReading("Crop", ReceiptItem.Kind.PRODUCT, .42f, false);
        ReceiptExtraction full = depositReading("Original", ReceiptItem.Kind.DEPOSIT, .419f, true);
        ReceiptExtraction contrast = depositReading("Contrast", ReceiptItem.Kind.DEPOSIT, .422f, true);
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(crop, full, contrast));
        assertEquals(ReceiptItem.Kind.DEPOSIT, selected.items.get(0).kind);
        assertEquals(Long.valueOf(200), selected.totalMinor);
        assertEquals(200, selected.items.get(0).amountMinor);
        assertFalse(selected.itemsNeedReview);
        assertTrue(selected.rawText.contains("Pant"));
    }

    @Test public void duplicateReadingOrDifferentEqualPriceCannotRelabelProduct() {
        ReceiptExtraction crop = depositReading("Crop", ReceiptItem.Kind.PRODUCT, .42f, false);
        ReceiptExtraction full = depositReading("Original", ReceiptItem.Kind.DEPOSIT, .419f, true);
        ReceiptExtraction neighboring = depositReading("Contrast", ReceiptItem.Kind.DEPOSIT, .46f, true);
        assertSame(crop, ReceiptScanSelection.choose(Arrays.asList(crop, full, full, neighboring)));
    }

    @Test public void matchingRowCanSupplyAnExplicitQuantityAndUnitPrice() {
        ReceiptExtraction crop = quantityReading("Crop", null, null, false);
        ReceiptExtraction original = quantityReading("Original", new BigDecimal("2"), 5250L, true);
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(crop, original));
        assertEquals(new BigDecimal("2"), selected.items.get(0).quantity);
        assertEquals(Long.valueOf(5250), selected.items.get(0).unitPriceMinor);
        assertEquals(10500, selected.items.get(0).amountMinor);
        assertFalse(selected.itemsNeedReview);
    }

    @Test public void conflictingExplicitQuantitiesRequireReview() {
        ReceiptExtraction crop = quantityReading("Crop", null, null, false);
        ReceiptExtraction original = quantityReading("Original", new BigDecimal("2"), 5250L, true);
        ReceiptExtraction contrast = quantityReading("Contrast", new BigDecimal("3"), 3500L, true);
        ReceiptItem item = ReceiptScanSelection.choose(Arrays.asList(crop, original, contrast)).items.get(0);
        assertNull(item.quantity);
        assertTrue(item.reviewReason.contains("quantity"));
    }

    @Test public void twoCropsCanFillOnlyTheSeparateQuantityForTheSameArticle() {
        ReceiptItem old = articleQuantity("Crop", "19.90", null, null, "14012", .30f);
        ReceiptItem table = articleQuantity("Table", "1*9.90", BigDecimal.ONE, 990L, "14012", .30f);
        ReceiptItem rows = articleQuantity("Rows", "1*9.90", BigDecimal.ONE, 990L, "14012", .30f);
        ReceiptItem wrongRow = articleQuantity("Rows", "1*9.90", BigDecimal.ONE, 990L, "14012", .36f);
        ReceiptItem wrongSku = articleQuantity("Rows", "1*9.90", BigDecimal.ONE, 990L, "14102", .30f);
        ReceiptItem conflict = articleQuantity("Rows", "2*4.95", new BigDecimal("2"), 495L, "14012", .30f);
        ReceiptExtraction receipt = new ReceiptExtraction("Shop", "2026-11-11", 990L, "Printed receipt",
                Collections.singletonList(old), false, "", "", Collections.emptyMap(), Collections.emptyMap(), true);
        assertSame(receipt, ReceiptScanSelection.choose(Collections.singletonList(receipt), Arrays.asList(table, table)));
        assertSame(receipt, ReceiptScanSelection.choose(Collections.singletonList(receipt), Arrays.asList(table, wrongRow)));
        assertSame(receipt, ReceiptScanSelection.choose(Collections.singletonList(receipt), Arrays.asList(table, wrongSku)));
        assertSame(receipt, ReceiptScanSelection.choose(Collections.singletonList(receipt), Arrays.asList(table, conflict)));
        ReceiptItem result = ReceiptScanSelection.choose(Collections.singletonList(receipt), Arrays.asList(table, rows)).items.get(0);
        assertEquals(BigDecimal.ONE, result.quantity);
        assertEquals(Long.valueOf(990), result.unitPriceMinor);
        assertEquals(990, result.amountMinor);
        assertEquals(old.name, result.name);
        assertSame(old.evidence.get(2), ReceiptScanSelection.amountEvidence(result));
    }

    private static ReceiptItem articleQuantity(String pass, String detail, BigDecimal count, Long rate, String sku, float y) {
        String name = count == null ? "Krananslutning" : "Krananslutning 1\"";
        ReceiptItem basic = pricedItem(name, 990, y + .025f, .85f, pass);
        return new ReceiptItem(name, name, ReceiptItem.Kind.PRODUCT, count, "", rate, 990, sku, "",
                Arrays.asList(label(sku + " " + name, pass, y), label(detail, pass, y + .025f), basic.evidence.get(1)), "");
    }

    @Test public void dateCanComeFromMatchingPositionsInTwoIndependentReadings() {
        ReceiptExtraction bestItems = dated("2026-09-01", "Original", .2f, false);
        ReceiptExtraction crop = dated("2026-09-07", "Crop", .2f, true);
        ReceiptExtraction contrast = dated("2026-09-07", "Contrast", .203f, true);
        ReceiptExtraction result = ReceiptScanSelection.choose(Arrays.asList(bestItems, crop, contrast));
        assertEquals("2026-09-07", result.date);
        assertEquals(bestItems.items, result.items);
        assertFalse(result.issues.containsKey(ReceiptExtraction.Field.DATE));
    }

    @Test public void duplicateObservationDoesNotResolveDateConflict() {
        ReceiptExtraction bestItems = dated("2026-09-01", "Original", .2f, false);
        ReceiptExtraction crop = dated("2026-09-07", "Crop", .2f, true);
        ReceiptExtraction result = ReceiptScanSelection.choose(Arrays.asList(bestItems, crop, crop));
        assertEquals("2026-09-01", result.date);
        assertTrue(result.issues.containsKey(ReceiptExtraction.Field.DATE));
    }

    @Test public void repeatDateAtTerminalCanSupportAnotherOccurrenceAtCheckout() {
        ReceiptExtraction bestItems = dated("2026-09-01", "Crop", .2f, false);
        ReceiptExtraction original = dated("2026-09-07", "Original", .78f, true);
        ReceiptExtraction terminal = dated("2026-09-07", "Footer", .78f, true);
        ReceiptExtraction contrast = twoOccurrences(terminal, dateSource("2026-09-07", "Contrast", .2f));
        ReceiptExtraction result = ReceiptScanSelection.choose(Arrays.asList(bestItems, original, contrast));
        assertEquals("2026-09-07", result.date);
        assertFalse(result.issues.containsKey(ReceiptExtraction.Field.DATE));
    }

    @Test public void repeatedDateElsewhereDoesNotOverrideAnUnrelatedCheckoutDate() {
        ReceiptExtraction bestItems = dated("2026-09-01", "Original", .2f, false);
        ReceiptExtraction terminal = dated("2026-09-07", "Footer", .78f, true);
        ReceiptExtraction contrast = twoOccurrences(terminal, dateSource("2026-09-07", "Contrast", .84f));
        ReceiptExtraction result = ReceiptScanSelection.choose(Arrays.asList(bestItems, terminal, contrast));
        assertEquals("2026-09-01", result.date);
        assertTrue(result.issues.containsKey(ReceiptExtraction.Field.DATE));
    }

    @Test public void oneObservedPriceCanResolveAnIndependentlyCorroboratedTotal() {
        ReceiptExtraction base = priced(1000, true, "Original",
                pricedItem("Kaviar", 395, .30f, .82f, "Original"),
                pricedItem("Bröd", 105, .35f, .92f, "Original"));
        ReceiptExtraction crop = priced(1000, false, "Crop",
                pricedItem("Kaviar", 895, .30f, .78f, "Crop"));
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(base, crop));
        assertEquals(895, selected.items.get(0).amountMinor);
        assertEquals(105, selected.items.get(1).amountMinor);
        assertFalse(selected.itemsNeedReview);
        assertFalse(selected.issues.containsKey(ReceiptExtraction.Field.ITEMS));
        assertTrue(selected.rawText.contains("Crop"));
        assertEquals("Crop", selected.items.get(0).evidence.get(1).pass);
    }

    @Test public void priceRepairNeedsAUniqueRowAndMatchingDescriptionAndPosition() {
        ReceiptExtraction base = priced(1000, true, "Original",
                pricedItem("Kaviar", 395, .30f, .82f, "Original"),
                pricedItem("Brödet", 105, .35f, .92f, "Original"));
        ReceiptExtraction neighbor = priced(1000, false, "Crop",
                pricedItem("Kaviar", 895, .35f, .84f, "Crop"),
                pricedItem("Kaffe", 895, .30f, .87f, "Crop"));
        assertSame(base, ReceiptScanSelection.choose(Arrays.asList(base, neighbor)));
        ReceiptExtraction first = priced(1000, false, "Crop",
                pricedItem("Kaviar", 895, .30f, .78f, "Crop"));
        ReceiptExtraction second = priced(1000, false, "Contrast",
                pricedItem("Brödet", 605, .35f, .84f, "Contrast"));
        assertSame(base, ReceiptScanSelection.choose(Arrays.asList(base, first, second)));
        ReceiptExtraction unconfirmed = priced(1000, false, "Original",
                base.items.get(0), base.items.get(1));
        assertSame(unconfirmed, ReceiptScanSelection.choose(Arrays.asList(unconfirmed, first)));
    }

    @Test public void croppedAmountMustMatchTheSamePrintedCellAndReconcileExactly() {
        ReceiptExtraction base = priced(1000, true, "Original",
                pricedItem("Marmelad", 395, .30f, .82f, "Original"),
                pricedItem("Bröd", 105, .35f, .92f, "Original"));
        ScanEvidence match = ReceiptScanSelection.amountEvidence(pricedItem("Marmelad", 895, .30f, .81f, "Price detail"));
        ScanEvidence neighbor = ReceiptScanSelection.amountEvidence(pricedItem("Bröd", 895, .35f, .82f, "Price detail"));
        assertSame(base, ReceiptScanSelection.withVerifiedPrice(base, 0, 795, match));
        assertSame(base, ReceiptScanSelection.withVerifiedPrice(base, 0, 895, neighbor));
        ReceiptExtraction selected = ReceiptScanSelection.withVerifiedPrice(base, 0, 895, match);
        assertEquals(895, selected.items.get(0).amountMinor);
        assertEquals("8,95", ReceiptScanSelection.amountEvidence(selected.items.get(0)).text);
        assertFalse(selected.itemsNeedReview);
    }

    @Test public void croppedLabelNeedsTwoReadingsForAGlyphChangeAndPreservesMeasurements() {
        ReceiptItem product = pricedItem("A8- 1234-2 LAMPA 30 CM", 3490, .30f, .83f, "Original");
        ReceiptItem uncertain = new ReceiptItem(product.name, product.rawName, product.kind, new BigDecimal("2"),
                "st", 1745L, product.amountMinor, "", "a", product.evidence, ReceiptLine.CHECK_DESCRIPTION);
        ReceiptExtraction base = new ReceiptExtraction("Market", "2026-11-11", 3490L, product.rawName,
                Collections.singletonList(uncertain), false, "", "", Collections.emptyMap(),
                Collections.singletonMap(ReceiptExtraction.Field.ITEMS, ReceiptLine.CHECK_DESCRIPTION), true);
        ScanEvidence first = label("48-1234-2 LAMPA 30 CM", "Detail", .30f);
        ScanEvidence matching = label("48-1234-2 LAMPA 30 CM", "Detail contrast", .30f);
        assertSame(base, ReceiptScanSelection.withDescription(base, 0, first, null));
        assertSame(base, ReceiptScanSelection.withDescription(base, 0, first, first));
        assertSame(base, ReceiptScanSelection.withDescription(base, 0, first, label(first.text, "Contrast", .35f)));
        ScanEvidence changedSize = label("48-1234-2 LAMPA 3,0 CM", "Detail", .30f);
        assertSame(base, ReceiptScanSelection.withDescription(base, 0, changedSize,
                label(changedSize.text, "Detail contrast", .30f)));
        ScanEvidence differentCode = label("48-1134-2 LAMPA 30 CM", "Detail", .30f);
        assertSame(base, ReceiptScanSelection.withDescription(base, 0, differentCode,
                label(differentCode.text, "Detail contrast", .30f)));
        ReceiptExtraction selected = ReceiptScanSelection.withDescription(base, 0, first, matching);
        assertEquals("LAMPA 30 CM", selected.items.get(0).name);
        assertEquals("48-1234-2", selected.items.get(0).sku);
        assertEquals(3490L, selected.items.get(0).amountMinor);
        assertEquals(Long.valueOf(1745), selected.items.get(0).unitPriceMinor);
        assertTrue(ReceiptScanSelection.complete(selected));
    }

    @Test public void aDamagedArticleLabelCanUseTwoCompleteReadingsOfTheSameRow() {
        ReceiptItem printed = pricedItem("A8- 1234-2 LAMPÁ 30 CM", 3490, .30f, .83f, "Original");
        ReceiptItem uncertain = new ReceiptItem(printed.name, printed.rawName, printed.kind, null,
                "", null, printed.amountMinor, "", "", printed.evidence, ReceiptLine.CHECK_DESCRIPTION);
        ReceiptExtraction base = new ReceiptExtraction("Market", "2026-11-11", 3490L, printed.rawName,
                Collections.singletonList(uncertain), false, "", "", Collections.emptyMap(),
                Collections.singletonMap(ReceiptExtraction.Field.ITEMS, ReceiptLine.CHECK_DESCRIPTION), true);
        ReceiptExtraction first = priced(3490, false, "Crop", itemLabel("a 48-1234-2 LAMPA 30 CM", "Crop", .30f, .48f));
        ReceiptExtraction second = priced(3490, false, "Table", itemLabel("48-1234-2 LAMPA 30 CM", "Table", .30f, .41f));
        ReceiptExtraction neighbor = priced(3490, false, "Table", itemLabel("48-1234-2 LAMPA 30 CM", "Table", .35f, .83f));
        assertSame(base, ReceiptScanSelection.choose(Arrays.asList(base, first, first)));
        assertSame(base, ReceiptScanSelection.choose(Arrays.asList(base, first, neighbor)));
        ReceiptExtraction selected = ReceiptScanSelection.choose(Arrays.asList(base, first, second));
        assertEquals("48-1234-2", selected.items.get(0).sku);
        assertEquals("LAMPA 30 CM", selected.items.get(0).name);
        assertEquals(3490, selected.items.get(0).amountMinor);
        assertEquals(printed.rawName, selected.items.get(0).rawName);
        assertTrue(ReceiptScanSelection.complete(selected));
    }

    @Test public void printedMeasurementsCanRecoverADamagedUnitButNotChangeTheSize() {
        ReceiptItem old = itemLabel("Stockpot 30x22ca", "Original", .30f, .66f);
        ReceiptExtraction receipt = new ReceiptExtraction("Shop", "2026-11-11", 3490L, old.name,
                Collections.singletonList(old), false, "", "", Collections.emptyMap(), Collections.emptyMap(), true);
        ReceiptExtraction same = priced(3490, false, "Crop", itemLabel("Stockpot 30x22cm", "Crop", .30f, .80f));
        ReceiptExtraction wrong = priced(3490, false, "Crop", itemLabel("Stockpot 30x23cm", "Crop", .30f, .80f));
        ReceiptExtraction near = priced(3490, false, "Crop", itemLabel("Stockpot 30x22cm", "Crop", .34f, .80f));
        assertEquals("Stockpot 30x22cm", ReceiptScanSelection.choose(Arrays.asList(receipt, same)).items.get(0).name);
        assertSame(receipt, ReceiptScanSelection.choose(Arrays.asList(receipt, wrong)));
        assertSame(receipt, ReceiptScanSelection.choose(Arrays.asList(receipt, near)));
    }

    private static ReceiptItem itemLabel(String text, String pass, float y, float confidence) {
        ReceiptItem item = pricedItem(text, 3490, y, .85f, pass);
        ScanEvidence description = label(text, pass, y);
        return new ReceiptItem(text, text, item.kind, null, "", null, 3490, "", "",
                Arrays.asList(new ScanEvidence(text, pass, description.polygon(), confidence), item.evidence.get(1)),
                ReceiptLine.CHECK_DESCRIPTION);
    }

    private static ScanEvidence label(String text, String pass, float y) {
        return new ScanEvidence(text, pass, new float[]{.2f, y, .4f, y, .4f, y + .02f, .2f, y + .02f}, .86f);
    }

    private static ReceiptExtraction priced(long total, boolean backed, String pass, ReceiptItem... rows) {
        return new ReceiptExtraction("Market", "2026-11-11", total, "Read by " + pass,
                Arrays.asList(rows), true, "", "", Collections.emptyMap(),
                Collections.singletonMap(ReceiptExtraction.Field.ITEMS, "Line sum differs."), backed);
    }

    private static ReceiptItem pricedItem(String name, long minor, float y, float conf, String pass) {
        ScanEvidence label = new ScanEvidence(name, pass,
                new float[]{.2f, y, .4f, y, .4f, y + .02f, .2f, y + .02f}, .82f);
        ScanEvidence price = new ScanEvidence(String.format(java.util.Locale.ROOT, "%d,%02d", minor / 100, minor % 100),
                pass, new float[]{.7f, y, .8f, y, .8f, y + .02f, .7f, y + .02f}, conf);
        return new ReceiptItem(name, name, ReceiptItem.Kind.PRODUCT, null, "", null, minor,
                "", "", Arrays.asList(label, price), "");
    }

    private static ReceiptExtraction twoOccurrences(ReceiptExtraction reading, ScanEvidence other) {
        return new ReceiptExtraction(reading.merchant, reading.date, reading.totalMinor, reading.rawText,
                reading.items, true, "", "", reading.evidence, Collections.emptyMap(),
                false, false, Arrays.asList(reading.evidence.get(ReceiptExtraction.Field.DATE), other), "");
    }

    private static ReceiptExtraction dated(String date, String pass, float y, boolean review) {
        ScanEvidence source = dateSource(date, pass, y);
        return new ReceiptExtraction("Market", date, 10500L, source.text,
                Collections.singletonList(new ReceiptItem("Goods", 105)), review, "", "",
                Collections.singletonMap(ReceiptExtraction.Field.DATE, source), Collections.emptyMap());
    }

    private static ScanEvidence dateSource(String date, String pass, float y) {
        return new ScanEvidence("Datum: " + date, pass,
                new float[]{.2f, y, .4f, y, .4f, y + .02f, .2f, y + .02f}, .8f);
    }

    private static ReceiptExtraction quantityReading(String pass, BigDecimal quantity, Long unitPrice,
                                                       boolean review) {
        ScanEvidence description = new ScanEvidence("GULASCHSOPPA", pass, null, .8f);
        ScanEvidence amount = new ScanEvidence("105,00", pass,
                new float[]{.7f, .42f, .8f, .42f, .8f, .44f, .7f, .44f}, .9f);
        ReceiptItem item = new ReceiptItem("GULASCHSOPPA 560G", "GULASCHSOPPA 560G",
                ReceiptItem.Kind.PRODUCT, quantity, "st", unitPrice, 10500, "", "",
                Arrays.asList(description, amount), "");
        return new ReceiptExtraction("Market", "2026-11-11", 105.0, "GULASCHSOPPA 105,00",
                Collections.singletonList(item), review);
    }

    private static ReceiptExtraction depositReading(String pass, ReceiptItem.Kind kind, float y, boolean review) {
        String label = kind == ReceiptItem.Kind.DEPOSIT ? "Pant" : "Unclear text";
        ScanEvidence description = new ScanEvidence(label, pass, null, .8f);
        ScanEvidence amount = new ScanEvidence("2,00", pass, new float[]{
                .7f, y, .8f, y, .8f, y + .02f, .7f, y + .02f}, .9f);
        ReceiptItem item = new ReceiptItem(label, label, kind, null, "", null, 200, "", "",
                Arrays.asList(description, amount), "");
        return new ReceiptExtraction("Market", "2026-11-11", 2.0, label + " 2,00",
                Collections.singletonList(item), review);
    }

    private static ReceiptExtraction reading(Double total, boolean review) {
        return new ReceiptExtraction("Market", "2026-11-11", total, "TOTAL " + total,
                Collections.singletonList(new ReceiptItem("Goods", 309.75)), review);
    }
}

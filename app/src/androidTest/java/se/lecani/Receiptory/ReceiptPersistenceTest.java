package se.lecani.Receiptory;

import android.content.Context;
import android.content.ContextWrapper;
import android.net.Uri;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;

import static org.junit.Assert.*;
import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

public class ReceiptPersistenceTest {
    @Rule public TemporaryFolder sandbox = new TemporaryFolder(
            InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());

    @Test public void backupRetainsStructuredRowsEvidenceAndOwnershipAcrossRescans() throws Exception {
        Context sourceContext = isolatedContext();
        ReceiptStore source = new ReceiptStore(sourceContext);
        File cameraPhoto = sandbox.newFile("photo.jpg");
        try (FileOutputStream output = new FileOutputStream(cameraPhoto)) {
            output.write(new byte[]{1, 2, 3, 4});
        }
        File photo = source.savePhoto(Uri.fromFile(cameraPhoto));
        ScanEvidence evidence = new ScanEvidence("2st*52,50", "items",
                new float[]{.1f,.2f,.5f,.2f,.5f,.3f,.1f,.3f}, .81f);
        ReceiptItem soup = new ReceiptItem("Soup", "SOUP 25t*52,50", ReceiptItem.Kind.PRODUCT,
                new BigDecimal("2"), "st", 5250L, 10500L, "100-10", "B",
                Collections.singletonList(evidence), "Check the description.")
                .edited("Tomato soup", 105, ReceiptItem.Kind.PRODUCT, new BigDecimal("2"), "st", 5250L);
        ReceiptItem bonus = new ReceiptItem("Bonus check", "Bonus check", ReceiptItem.Kind.INFORMATION,
                null, "", null, 0, "", "", Collections.emptyList(), "");
        EnumMap<ReceiptExtraction.Field, ScanEvidence> sources = new EnumMap<>(ReceiptExtraction.Field.class);
        sources.put(ITEMS, evidence);
        ReceiptExtraction scan = new ReceiptExtraction("Hemköp", "2026-02-14", 10500L,
                "Original OCR text", Arrays.asList(soup, bonus), false, "hemkop", "Billdal",
                sources, Collections.singletonMap(ITEMS, "Check a line."));
        String category = source.addCategory("Groceries").id;
        Receipt receipt = new Receipt("receipt-id", category, scan.merchant, scan.date, scan.total,
                photo.getAbsolutePath(), scan.items, scan.rawText, 10, true);
        for (ReceiptExtraction.Field field : ReceiptExtraction.Field.values()) receipt.scanDetails.apply(scan, field);
        receipt.scanDetails.edited(DATE);
        source.addScannedReceipt(receipt);
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        source.exportBackup(zip);

        Context restoredContext = isolatedContext();
        ReceiptStore restored = new ReceiptStore(restoredContext);
        assertEquals(1, restored.importBackup(new ByteArrayInputStream(zip.toByteArray()), false).addedReceipts);
        Receipt saved = new ReceiptStore(restoredContext).getReceipt("receipt-id");
        assertTrue(saved.archived);
        assertTrue(new File(saved.photoPath).isFile());
        assertNotEquals(photo.getAbsolutePath(), saved.photoPath);
        assertEquals("hemkop", saved.scanDetails.merchantId);
        assertEquals("Billdal", saved.scanDetails.branch);
        assertEquals("Original OCR text", saved.rawText);
        assertEquals("Check a line.", saved.scanDetails.issues.get(ITEMS));
        assertEquals(ReceiptScanDetails.Origin.USER, saved.scanDetails.origin(DATE));
        assertEquals("SOUP 25t*52,50", saved.items.get(0).rawName);
        assertTrue(saved.items.get(0).userEdited);
        assertEquals("Tomato soup", saved.items.get(0).name);
        assertEquals(ReceiptItem.Kind.INFORMATION, saved.items.get(1).kind);
        assertEquals(new BigDecimal("2"), saved.items.get(0).quantity);
        assertEquals(Long.valueOf(5250), saved.items.get(0).unitPriceMinor);
        assertEquals(10500L, saved.items.get(0).amountMinor);
        assertEquals("100-10", saved.items.get(0).sku);
        assertArrayEquals(evidence.polygon(), saved.items.get(0).evidence.get(0).polygon(), 0);
        ReceiptExtraction newScan = new ReceiptExtraction("Hemköp", "2026-02-15", 10500L,
                "New OCR", scan.items, false, "hemkop", "Billdal",
                Collections.emptyMap(), Collections.emptyMap());
        Receipt rescanned = ReceiptRescan.merge(saved, newScan, ReceiptRescan.Mode.ACCEPT_LEGACY, 20);
        assertEquals("2026-02-14", rescanned.date);
        assertEquals(saved.categoryId, rescanned.categoryId);
        assertEquals(saved.photoPath, rescanned.photoPath);
        assertTrue(rescanned.archived);
    }

    @Test public void cardSlipMetadataSurvivesSavingAndDoesNotRemoveUserRows() throws Exception {
        Receipt saved = new Receipt("slip", "other", "Alder Market AB", "2026-11-11", 10.0, "slip.jpg",
                Collections.emptyList(), "Card slip", 1);
        ReceiptExtraction scan = new ReceiptExtraction(saved.merchant, saved.date, 1000L, saved.rawText,
                Collections.emptyList(), false, "", "", Collections.emptyMap(), Collections.emptyMap(), false, true);
        Receipt updated = ReceiptRescan.merge(saved, scan, ReceiptRescan.Mode.IMPROVE, 2);
        Receipt restored = Receipt.fromJson(updated.toJson());
        assertTrue(restored.scanDetails.cardSlip);
        assertFalse(restored.itemsNeedReview);
        assertTrue(ReceiptRescan.reconciles(restored));

        restored.items.add(new ReceiptItem("Known purchase", 10).edited("Known purchase", 10,
                ReceiptItem.Kind.PRODUCT, null, "", null));
        Receipt preserved = ReceiptRescan.merge(restored, scan, ReceiptRescan.Mode.ACCEPT_LEGACY, 3);
        assertEquals("Known purchase", preserved.items.get(0).name);
        assertTrue(preserved.items.get(0).userEdited);
    }

    @Test public void receiptCurrencyRoundTripsAndManualCorrectionSurvivesRescan() throws Exception {
        Receipt saved = new Receipt("currency", "other", "Market", "2026-11-11", 10.0, "currency.jpg",
                Collections.emptyList(), "Printed price", 1);
        ReceiptExtraction scan = new ReceiptExtraction(saved.merchant, saved.date, 1000L, saved.rawText,
                Collections.emptyList(), false, "", "", Collections.emptyMap(), Collections.emptyMap(), false,
                false, Collections.emptyList(), "NOK");
        Receipt updated = ReceiptRescan.merge(saved, scan, ReceiptRescan.Mode.IMPROVE, 2);
        Receipt restored = Receipt.fromJson(updated.toJson());
        assertEquals("NOK", restored.scanDetails.currencyCode);
        assertEquals(ReceiptScanDetails.Origin.SCAN, restored.scanDetails.origin(CURRENCY));
        restored.scanDetails.currencyCode = "SEK";
        restored.scanDetails.edited(CURRENCY);
        Receipt preserved = ReceiptRescan.merge(restored, scan, ReceiptRescan.Mode.ACCEPT_LEGACY, 3);
        assertEquals("SEK", preserved.scanDetails.currencyCode);
    }

    private Context isolatedContext() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File files = sandbox.newFolder(), cache = sandbox.newFolder();
        return new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return files; }
            @Override public File getCacheDir() { return cache; }
        };
    }
}

package se.lecani.Receiptory;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.*;

public class ReceiptReviewFlowTest {
    @Test public void reviewedLegacyRescanShowsPreviewAndKeepsExplicitCategory() throws Exception {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context app = test.getTargetContext();
        String id = UUID.randomUUID().toString();
        File camera = LocalReceiptScannerTest.receiptPhoto(app, false,
                "BUTIK: BAUHAUS", "Datum 2026-11-12 18:06",
                "BASTUSTEN 20 KG\t149,00", "TOTAL\t149,00 SEK");
        ReceiptStore store = new ReceiptStore(app);
        String category = store.addCategory("Saved test category").id;
        File photo = store.savePhoto(Uri.fromFile(camera));
        Receipt old = new Receipt(id, category, "Torp Köpcentrum", "", 149.0, photo.getAbsolutePath(),
                Collections.singletonList(new ReceiptItem("BASTUSTEN 20 KG", 149)),
                "", 1);
        store.addReceipt(old);
        Intent intent = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) test.startActivitySync(intent);
        try {
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Storage", true));
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Saved test category", false));
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Date missing", false));
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Scan again", false));
            // The legacy store remains unchanged until the confirmation dialog is accepted.
            waitForDialog(test, "Apply changes from this scan?");
            assertEquals("Torp Köpcentrum", new ReceiptStore(app).getReceipt(id).merchant);
            clickDialogButton(test, "Apply changes");
            test.waitForIdleSync();
            Receipt saved = new ReceiptStore(app).getReceipt(id);
            assertEquals("BAUHAUS", saved.merchant);
            assertEquals("2026-11-12", saved.date);
            assertEquals(category, saved.categoryId);
            assertEquals(photo.getAbsolutePath(), saved.photoPath);
            test.runOnMainSync(() -> {
                View item = findEvidenceAction(activity.getWindow().getDecorView());
                assertNotNull("Missing scanned item evidence action", item);
                assertTrue(item.performClick());
            });
            waitForDialog(test, "Receipt detail");
            waitForDialog(test, "Highlighted area on the receipt photo");
            clickDialogButton(test, "Close");
        } finally {
            test.runOnMainSync(activity::finish);
            new ReceiptStore(app).deleteReceipt(id);
            camera.delete();
        }
    }

    private static void click(View view, String text, boolean description) {
        View target = find(view, text, description);
        assertNotNull("Missing " + text, target);
        while (!target.isClickable() && target.getParent() instanceof View) {
            target = (View) target.getParent();
        }
        assertTrue(target.performClick());
    }

    private static View find(View view, String text, boolean description) {
        CharSequence label = description ? view.getContentDescription()
                : view instanceof TextView ? ((TextView) view).getText() : null;
        if (label != null && text.contentEquals(label)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), text, description);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static View findEvidenceAction(View view) {
        CharSequence label = view.getContentDescription();
        if (label != null && label.toString().endsWith(", show on receipt") && view.isClickable()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View result = findEvidenceAction(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void waitForDialog(Instrumentation test, String title) throws Exception {
        android.app.UiAutomation automation = test.getUiAutomation();
        long end = SystemClock.elapsedRealtime() + 20_000;
        while (SystemClock.elapsedRealtime() < end) {
            android.view.accessibility.AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null && !root.findAccessibilityNodeInfosByText(title).isEmpty()) return;
            Thread.sleep(100);
        }
        fail("Did not see " + title);
    }

    private static void clickDialogButton(Instrumentation test, String text) {
        android.view.accessibility.AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
        assertNotNull(root);
        for (android.view.accessibility.AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
            if (node.getText() != null && text.equalsIgnoreCase(node.getText().toString()) && node.isClickable()) {
                assertTrue(node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));
                return;
            }
        }
        fail("Missing dialog button " + text);
    }
}

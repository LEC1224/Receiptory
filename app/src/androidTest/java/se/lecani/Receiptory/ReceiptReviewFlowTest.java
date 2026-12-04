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
    @Test public void providerSettingsConnectAndDisconnectWithoutScanning() throws Exception {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context app = test.getTargetContext();
        AiConnection previous = AiConnection.load(app);
        AiConnection.OFFLINE.save(app);
        MainActivity activity = startForUi(test, app);
        try {
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Settings", true));
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Scan provider · On device", false));
            waitForDialog(test, "OpenAI-compatible API");
            clickDialogButton(test, "OpenAI-compatible API");
            waitForDialog(test, "Save connection");
            clickDialogButton(test, "Save connection");
            waitForDialog(test, "Enter an HTTPS endpoint");
            setDialogField(test, "HTTPS chat completions URL", "https://example.test/v1/chat/completions");
            setDialogField(test, "Model ID", "demo-tiny");
            clickDialogButton(test, "Save connection");
            waitForViewText(test, activity, "Scan provider · OpenAI-compatible API");
            assertEquals(AiConnection.Provider.CUSTOM, AiConnection.load(app).provider);
            assertEquals("demo-tiny", AiConnection.load(app).model);
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Scan provider · OpenAI-compatible API", false));
            waitForDialog(test, "On device");
            clickDialogButton(test, "On device");
            waitForViewText(test, activity, "Scan provider · On device");
            assertEquals(AiConnection.Provider.OFFLINE, AiConnection.load(app).provider);
        } finally {
            test.runOnMainSync(activity::finish);
            previous.save(app);
        }
    }

    @Test public void captureIsSavedBeforeAiFinishesAndSuggestionsRequireReview() throws Exception {
        Instrumentation test = InstrumentationRegistry.getInstrumentation();
        Context app = test.getTargetContext();
        org.junit.Assume.assumeTrue("Run the connected-provider flow with an active network",
                app.getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() != null);
        AiConnection previous = AiConnection.load(app);
        AiConnection.configure(AiConnection.Provider.OPENAI, "", "", "test-only", previous).save(app);
        File photo = LocalReceiptScannerTest.receiptPhoto(app, false, "SAMPLE MARKET", "EXAMPLE STORE",
                "MILK\t4.00", "BANANAS\t1.50", "TOTAL\t5.50 USD");
        java.util.Set<String> before = new java.util.HashSet<>();
        for (Receipt r : new ReceiptStore(app).getReceipts()) before.add(r.id);
        String createdId = null;
        java.util.concurrent.CountDownLatch received = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger merchantRow = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<String> sent = new java.util.concurrent.atomic.AtomicReference<>();
        okhttp3.OkHttpClient mock = new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            okhttp3.Response.Builder reply = new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1);
            if (requests.incrementAndGet() > 1) return reply.code(429).message("Busy")
                    .body(okhttp3.ResponseBody.create("", okhttp3.MediaType.get("application/json"))).build();
            okio.Buffer buffer = new okio.Buffer();
            chain.request().body().writeTo(buffer);
            sent.set(buffer.readUtf8());
            received.countDown();
            try {
                if (!release.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("Test timed out");
            } catch (InterruptedException stopped) { throw new java.io.IOException(stopped); }
            String selection = "{\"merchant\":" + merchantRow.get() + ",\"date\":0,\"total\":0,\"items\":[]}";
            String body = "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":"
                    + org.json.JSONObject.quote(selection) + "}]}]}";
            return reply.code(200).message("OK").body(okhttp3.ResponseBody.create(body, okhttp3.MediaType.get("application/json"))).build();
        }).build();
        MainActivity activity = startForUi(test, app);
        try {
            // Substitute only the physical shutter and the third-party HTTPS transport.
            java.lang.reflect.Field client = MainActivity.class.getDeclaredField("aiClient");
            client.setAccessible(true);
            client.set(activity, new ReceiptAiClient(app, mock));
            java.lang.reflect.Method review = MainActivity.class.getDeclaredMethod("showCaptureReview", File.class);
            review.setAccessible(true);
            test.runOnMainSync(() -> {
                try { review.invoke(activity, photo); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                click(activity.getWindow().getDecorView(), "Scan receipt", false);
            });
            assertTrue("No automatic check for missing date", received.await(20, java.util.concurrent.TimeUnit.SECONDS));
            java.util.List<Receipt> captured = new ReceiptStore(app).getReceipts();
            captured.removeIf(r -> before.contains(r.id));
            assertEquals("The capture must be saved while the provider is still waiting", 1, captured.size());
            Receipt local = captured.get(0);
            createdId = local.id;
            assertEquals(5.5, local.total, .001);
            test.runOnMainSync(() -> assertNotNull(find(activity.getWindow().getDecorView(), "Cancel AI check", false)));
            String[] lines = new org.json.JSONObject(sent.get()).getString("input").split("\n");
            String store = null;
            for (String line : lines) {
                String[] parts = line.split(" ", 2);
                String name = parts[1].trim();
                if (name.matches("(?i)(?:SAMPLE\\s+MARKET|EXAMPLE\\s+STORE)") && !name.equalsIgnoreCase(local.merchant)) {
                    store = name;
                    merchantRow.set(Integer.parseInt(parts[0]));
                    break;
                }
            }
            assertNotNull("Missing alternate OCR merchant row on the synthetic receipt: " + local.rawText, store);
            release.countDown();
            waitForViewText(test, activity, "Review AI suggestions");
            assertEquals(local.merchant, new ReceiptStore(app).getReceipt(local.id).merchant);
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Review AI suggestions", false));
            waitForDialog(test, "Apply these receipt changes?");
            clickDialogButton(test, "Apply");
            test.waitForIdleSync();
            assertEquals(store, new ReceiptStore(app).getReceipt(local.id).merchant);
            test.runOnMainSync(() -> click(activity.getWindow().getDecorView(), "Check with OpenAI", false));
            waitForViewText(test, activity, ReceiptAiClient.statusMessage(429));
            assertEquals(store, new ReceiptStore(app).getReceipt(local.id).merchant);
            assertEquals(2, requests.get());
        } finally {
            release.countDown();
            test.runOnMainSync(activity::finish);
            if (createdId != null) new ReceiptStore(app).deleteReceipt(createdId);
            previous.save(app);
            photo.delete();
        }
    }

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
        MainActivity activity = startForUi(test, app);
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

    private static MainActivity startForUi(Instrumentation test, Context app) throws Exception {
        Intent intent = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) test.startActivitySync(intent);
        if (app.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            waitForDialog(test, "Camera access");
            clickDialogButton(test, "Not now");
        }
        test.waitForIdleSync();
        return activity;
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

    private static void waitForViewText(Instrumentation test, MainActivity activity, String text) throws Exception {
        long end = SystemClock.elapsedRealtime() + 10_000;
        java.util.concurrent.atomic.AtomicBoolean found = new java.util.concurrent.atomic.AtomicBoolean();
        while (SystemClock.elapsedRealtime() < end) {
            test.runOnMainSync(() -> found.set(find(activity.getWindow().getDecorView(), text, false) != null));
            if (found.get()) return;
            Thread.sleep(100);
        }
        fail("Missing " + text);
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

    private static void clickDialogButton(Instrumentation test, String text) throws Exception {
        long end = SystemClock.elapsedRealtime() + 5_000;
        while (SystemClock.elapsedRealtime() < end) {
            android.view.accessibility.AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
            if (root != null) for (android.view.accessibility.AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(text)) {
                if (node.getText() == null || !text.equalsIgnoreCase(node.getText().toString())) continue;
                while (node != null && !node.isClickable()) node = node.getParent();
                if (node != null && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) return;
            }
            Thread.sleep(100);
        }
        fail("Missing dialog button " + text);
    }

    private static void setDialogField(Instrumentation test, String hint, String value) {
        android.view.accessibility.AccessibilityNodeInfo root = test.getUiAutomation().getRootInActiveWindow();
        android.view.accessibility.AccessibilityNodeInfo field = findDialogField(root, hint);
        assertNotNull("Missing connection field " + hint, field);
        android.os.Bundle args = new android.os.Bundle();
        args.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        assertTrue(field.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args));
    }

    private static android.view.accessibility.AccessibilityNodeInfo findDialogField(
            android.view.accessibility.AccessibilityNodeInfo node, String hint) {
        if (node == null) return null;
        if (node.isEditable() && (android.text.TextUtils.equals(hint, node.getText())
                || (android.os.Build.VERSION.SDK_INT >= 26 && android.text.TextUtils.equals(hint, node.getHintText())))) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo field = findDialogField(node.getChild(i), hint);
            if (field != null) return field;
        }
        return null;
    }
}

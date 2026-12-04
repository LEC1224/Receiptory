package se.lecani.Receiptory;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;
import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

public class ReceiptAiTest {
    private static final String TEXT = "Sample Market\n2026-01-15 12:45\nMilk 4.00\nBananas 1.50\nTOTAL USD 5.50"
            + "\nMember number 12345678901234\nVISA ********1234\nREF: 1234\n0000 0000 0000 1234\nReturn by 2027-01-15";
    private static final String ANSWER = "{\"merchant\":1,\"date\":2,\"total\":5,\"items\":[3,4]}";
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

    private Receipt receipt() {
        Receipt saved = new Receipt("test", "Other", "", "", null, "private.jpg", new ArrayList<>(), TEXT, 1000);
        saved.scanDetails.currencyCode = "USD";
        return saved;
    }

    @Test public void actualAndroidAdaptersSendOnlyNumberedOcrAndProduceAReviewableReceipt() throws Exception {
        ReceiptAiRows rows = new ReceiptAiRows(TEXT);
        for (AiConnection.Provider provider : AiConnection.Provider.values()) {
            if (provider == AiConnection.Provider.OFFLINE) continue;
            AtomicReference<String> sent = new AtomicReference<>();
            String envelope = switch (provider) {
                case OPENAI -> "{\"status\":\"completed\",\"output\":[{\"type\":\"reasoning\"},{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":" + JSONObject.quote(ANSWER) + "}]}]}";
                case CLAUDE -> "{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"text\",\"text\":" + JSONObject.quote(ANSWER) + "}]}";
                case CUSTOM -> "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":" + JSONObject.quote(ANSWER) + "}}]}";
                case CODEX -> ANSWER;
                default -> throw new AssertionError();
            };
            OkHttpClient mock = new OkHttpClient.Builder().addInterceptor(chain -> {
                Buffer buffer = new Buffer();
                chain.request().body().writeTo(buffer);
                sent.set(buffer.readUtf8());
                if (provider == AiConnection.Provider.CLAUDE) {
                    assertEquals("credential", chain.request().header("x-api-key"));
                    assertNull(chain.request().header("Authorization"));
                } else assertEquals("Bearer credential", chain.request().header("Authorization"));
                return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(ResponseBody.create(envelope, MediaType.get("application/json"))).build();
            }).build();
            AiConnection connection = AiConnection.configure(provider, "https://example.test/scan", "model",
                    "credential", AiConnection.OFFLINE);
            Call call = new ReceiptAiClient(app, mock).newCall(connection, rows);
            try (Response response = call.execute()) {
                Receipt original = receipt();
                Receipt proposed = rows.propose(original, ReceiptAiClient.read(response, provider), Locale.US);
                assertEquals("Sample Market", proposed.merchant);
                assertEquals("2026-01-15", proposed.date);
                assertEquals(5.5, proposed.total, .001);
                assertEquals(2, proposed.items.size());
                assertEquals("Bananas", proposed.items.get(1).name);
                assertFalse(proposed.itemsNeedReview);
                assertNull(original.total);
                assertTrue(original.items.isEmpty());
            }
            assertTrue(sent.get().contains("Sample Market"));
            assertFalse(sent.get().contains("1234"));
            assertFalse(sent.get().contains("private.jpg"));
            assertFalse(sent.get().contains("image_base64"));
            JSONObject payload = new JSONObject(sent.get());
            if (provider == AiConnection.Provider.OPENAI) {
                assertEquals("gpt-6-luna", payload.getString("model"));
                assertEquals("none", payload.getJSONObject("reasoning").getString("effort"));
                assertFalse(payload.getBoolean("store"));
            } else if (provider == AiConnection.Provider.CLAUDE) {
                assertEquals("low", payload.getJSONObject("output_config").getString("effort"));
            }
        }
        Call real = new ReceiptAiClient(app).newCall(AiConnection.configure(AiConnection.Provider.OPENAI,
                "", "", "unused", AiConnection.OFFLINE), rows);
        assertEquals(12, TimeUnit.NANOSECONDS.toSeconds(real.timeout().timeoutNanos()));
    }

    @Test public void invalidReferencesConflictsAndHumanEditsCannotWriteReceiptData() throws Exception {
        ReceiptAiRows rows = new ReceiptAiRows(TEXT);
        Receipt saved = receipt();
        saved.merchant = "My shop name";
        saved.scanDetails.edited(MERCHANT);
        JSONObject valid = new JSONObject(ANSWER);
        Receipt kept = rows.propose(saved, valid, Locale.US);
        assertEquals("My shop name", kept.merchant);
        assertEquals("", rows.propose(saved, valid.put("date", 6), Locale.US).date);
        assertNull(rows.propose(saved, valid.put("items", new JSONArray().put(3)), Locale.US).total);
        try {
            rows.propose(saved, valid.put("total", 500), Locale.US);
            fail("Invalid row index");
        } catch (JSONException expected) { }
        try {
            rows.propose(saved, valid.put("total", 5).put("items", new JSONArray().put(3).put(3)), Locale.US);
            fail("Duplicate money rows");
        } catch (JSONException expected) { }
    }

    @Test public void credentialsAreBoundToOneDestinationEncryptedAndRemovable() throws Exception {
        Context isolated = new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return app.getSharedPreferences("test_only_" + name, mode);
            }
        };
        AiConnection.OFFLINE.save(isolated);
        assertEquals(AiConnection.Provider.OFFLINE, AiConnection.load(isolated).provider);
        String secret = "private-test-credential";
        AiConnection existing = AiConnection.configure(AiConnection.Provider.CUSTOM, "https://one.example/v1/chat/completions",
                "tiny", secret, AiConnection.OFFLINE);
        try {
            existing.save(isolated);
            assertEquals(secret, AiConnection.load(isolated).key);
            assertFalse(isolated.getSharedPreferences("receiptory_ai_connection", 0).getAll().toString().contains(secret));
            assertEquals("", AiConnection.configure(AiConnection.Provider.CUSTOM, "https://two.example/v1/chat/completions",
                    "tiny", "", existing).key);
            assertEquals(secret, AiConnection.configure(AiConnection.Provider.CUSTOM, existing.url, "tiny", "", existing).key);
            for (String invalid : new String[]{"http://one.example/v1", "https://name:pw@one.example/v1", "https://one.example/v1?key=x"}) {
                try { AiConnection.configure(AiConnection.Provider.CUSTOM, invalid, "tiny", secret, existing); fail("Invalid URL"); }
                catch (IllegalArgumentException expected) { }
            }
        } finally {
            AiConnection.OFFLINE.save(isolated);
            assertTrue(isolated.getSharedPreferences("receiptory_ai_connection", 0).getAll().isEmpty());
        }
    }

    @Test public void truncatedAndRejectedProviderRepliesStayOutOfSavedResults() throws Exception {
        ReceiptAiRows rows = new ReceiptAiRows(TEXT);
        for (String reply : new String[]{
                "{\"status\":\"incomplete\",\"output\":[]}", "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"refusal\"}]}]}"}) {
            OkHttpClient mock = new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                    .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(ResponseBody.create(reply, MediaType.get("application/json"))).build()).build();
            try (Response response = new ReceiptAiClient(app, mock).newCall(AiConnection.configure(AiConnection.Provider.OPENAI,
                    "", "", "test", AiConnection.OFFLINE), rows).execute()) {
                try { ReceiptAiClient.read(response, AiConnection.Provider.OPENAI); fail("Incomplete answer"); }
                catch (java.io.IOException expected) { }
            }
        }
    }
}

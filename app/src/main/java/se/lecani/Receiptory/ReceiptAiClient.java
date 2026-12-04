package se.lecani.Receiptory;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSource;

final class ReceiptAiClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build();
    private static final int OUTPUT_TOKENS = 640;
    private static final int MAX_RESPONSE_BYTES = 48 * 1024;

    private final String instruction;
    private final JSONObject schema;
    private final OkHttpClient http;

    ReceiptAiClient(Context context) throws IOException, JSONException {
        this(context, HTTP);
    }

    ReceiptAiClient(Context context, OkHttpClient http) throws IOException, JSONException {
        this.http = http;
        instruction = asset(context, "receipt-rows.txt");
        schema = new JSONObject(asset(context, "receipt-rows.json"));
    }

    private static String asset(Context context, String name) throws IOException {
        try (InputStream input = context.getAssets().open("ai/" + name)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name()).trim();
        }
    }

    Call newCall(AiConnection connection, ReceiptAiRows rows) throws JSONException {
        Request.Builder request = new Request.Builder().url(connection.url);
        JSONObject body = new JSONObject();
        String text = rows.numbered();
        switch (connection.provider) {
            case OPENAI -> {
                body.put("model", connection.model).put("store", false)
                        .put("reasoning", new JSONObject().put("effort", "none"))
                        .put("max_output_tokens", OUTPUT_TOKENS).put("instructions", instruction).put("input", text)
                        .put("text", new JSONObject().put("format", new JSONObject()
                                .put("type", "json_schema").put("name", "receipt_rows").put("strict", true).put("schema", schema)));
            }
            case CLAUDE -> {
                request.header("x-api-key", connection.key).header("anthropic-version", "2023-06-01");
                body.put("model", connection.model).put("max_tokens", OUTPUT_TOKENS).put("system", instruction)
                        .put("output_config", new JSONObject().put("effort", "low").put("format",
                                new JSONObject().put("type", "json_schema").put("schema", schema)))
                        .put("messages", new JSONArray().put(message("user", text)));
            }
            case CUSTOM -> body.put("model", connection.model).put("max_tokens", OUTPUT_TOKENS)
                    .put("messages", new JSONArray().put(message("system", instruction)).put(message("user", text)));
            case CODEX -> body.put("rows", new JSONArray(rows.lines));
            default -> throw new IllegalStateException("Select an AI connection first.");
        }
        if (connection.provider != AiConnection.Provider.CLAUDE && !connection.key.isEmpty()) {
            request.header("Authorization", "Bearer " + connection.key);
        }
        return http.newCall(request.post(RequestBody.create(body.toString(), JSON)).build());
    }

    private static JSONObject message(String role, String text) throws JSONException {
        return new JSONObject().put("role", role).put("content", text);
    }

    static JSONObject read(Response response, AiConnection.Provider provider) throws IOException, JSONException {
        int status = response.code();
        if (!response.isSuccessful()) throw new IOException(statusMessage(status));
        if (response.body() == null) throw new IOException("The provider returned an empty reply.");
        BufferedSource source = response.body().source();
        if (source.request(MAX_RESPONSE_BYTES + 1L)) throw new IOException("The reply was too large.");
        JSONObject json = new JSONObject(source.readUtf8());
        switch (provider) {
            case CODEX: return json;
            case OPENAI:
                if ("completed".equals(json.optString("status"))) {
                    JSONArray output = json.getJSONArray("output");
                    for (int i = 0; i < output.length(); i++) {
                        JSONObject item = output.getJSONObject(i);
                        if ("message".equals(item.optString("type"))) return content(item, "output_text");
                    }
                }
                break;
            case CLAUDE:
                if ("end_turn".equals(json.optString("stop_reason"))) return content(json, "text");
                break;
            case CUSTOM:
                JSONObject choice = json.getJSONArray("choices").getJSONObject(0);
                if ("stop".equals(choice.optString("finish_reason"))) {
                    String value = choice.getJSONObject("message").getString("content").trim();
                    if (value.startsWith("```json") && value.endsWith("```")) value = value.substring(7, value.length() - 3);
                    return new JSONObject(value);
                }
                break;
            default: break;
        }
        throw new IOException("The provider did not finish its answer.");
    }

    static String statusMessage(int status) {
        if (status == 401 || status == 403) return "Check your saved credential and model access.";
        if (status == 429) return "The provider is busy or its usage limit was reached.";
        if (status >= 200 && status < 300) return "The provider returned an incomplete or unreadable reply.";
        return "The provider returned HTTP " + status + ".";
    }

    private static JSONObject content(JSONObject message, String type) throws JSONException, IOException {
        JSONArray content = message.getJSONArray("content");
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.getJSONObject(i);
            if (type.equals(block.optString("type"))) return new JSONObject(block.getString("text"));
        }
        throw new IOException("The provider did not return receipt rows.");
    }
}

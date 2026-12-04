package se.lecani.Receiptory;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.EnumMap;

/** Persisted evidence and ownership. A missing origin means the old edit history is unknown. */
final class ReceiptScanDetails {
    enum Origin { SCAN, USER, LEGACY }

    String merchantId = "";
    String branch = "";
    boolean suggestedCategory;
    boolean cardSlip;
    String currencyCode = "";
    final EnumMap<ReceiptExtraction.Field, Origin> origins = new EnumMap<>(ReceiptExtraction.Field.class);
    final EnumMap<ReceiptExtraction.Field, ScanEvidence> evidence = new EnumMap<>(ReceiptExtraction.Field.class);
    final EnumMap<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);

    Origin origin(ReceiptExtraction.Field field) {
        Origin value = origins.get(field);
        return value == null ? Origin.LEGACY : value;
    }

    void apply(ReceiptExtraction scan, ReceiptExtraction.Field field) {
        origins.put(field, Origin.SCAN);
        ScanEvidence source = scan.evidence.get(field);
        if (source == null) evidence.remove(field);
        else evidence.put(field, source);
        String issue = scan.issues.get(field);
        if (issue == null || issue.isEmpty()) issues.remove(field);
        else issues.put(field, issue);
        if (field == ReceiptExtraction.Field.MERCHANT) {
            merchantId = scan.merchantId;
            branch = scan.branch;
        }
        if (field == ReceiptExtraction.Field.ITEMS) cardSlip = scan.cardSlip;
        if (field == ReceiptExtraction.Field.CURRENCY) currencyCode = scan.currencyCode;
    }

    void edited(ReceiptExtraction.Field field) {
        confirmed(field);
        if (field == ReceiptExtraction.Field.MERCHANT) {
            merchantId = "";
            branch = "";
        }
    }

    void confirmed(ReceiptExtraction.Field field) {
        origins.put(field, Origin.USER);
        issues.remove(field);
    }

    ReceiptScanDetails copy() {
        ReceiptScanDetails result = new ReceiptScanDetails();
        result.merchantId = merchantId;
        result.branch = branch;
        result.suggestedCategory = suggestedCategory;
        result.cardSlip = cardSlip;
        result.currencyCode = currencyCode;
        result.origins.putAll(origins);
        result.evidence.putAll(evidence);
        result.issues.putAll(issues);
        return result;
    }

    JSONObject toJson() throws JSONException {
        JSONObject fields = new JSONObject();
        for (ReceiptExtraction.Field field : ReceiptExtraction.Field.values()) {
            JSONObject value = new JSONObject();
            if (origins.containsKey(field)) value.put("origin", origins.get(field).name());
            if (evidence.containsKey(field)) value.put("source", evidence.get(field).toJson());
            if (issues.containsKey(field)) value.put("issue", issues.get(field));
            if (value.length() > 0) fields.put(field.name(), value);
        }
        return new JSONObject().put("merchantId", merchantId).put("branch", branch)
                .put("suggestedCategory", suggestedCategory).put("cardSlip", cardSlip)
                .put("currencyCode", currencyCode).put("fields", fields);
    }

    static ReceiptScanDetails fromJson(JSONObject json) {
        ReceiptScanDetails details = new ReceiptScanDetails();
        if (json == null) return details;
        details.merchantId = json.optString("merchantId");
        details.branch = json.optString("branch");
        details.suggestedCategory = json.optBoolean("suggestedCategory");
        details.cardSlip = json.optBoolean("cardSlip");
        details.currencyCode = ReceiptCurrency.validCode(json.optString("currencyCode"));
        JSONObject fields = json.optJSONObject("fields");
        if (fields != null) {
            for (ReceiptExtraction.Field field : ReceiptExtraction.Field.values()) {
                JSONObject value = fields.optJSONObject(field.name());
                if (value == null) continue;
                try {
                    details.origins.put(field, Origin.valueOf(value.optString("origin")));
                } catch (IllegalArgumentException ignored) {
                    // Older backups do not know which values were edited.
                }
                JSONObject source = value.optJSONObject("source");
                if (source != null) details.evidence.put(field, ScanEvidence.fromJson(source));
                String issue = value.optString("issue");
                if (!issue.isEmpty()) details.issues.put(field, issue);
            }
        }
        return details;
    }
}

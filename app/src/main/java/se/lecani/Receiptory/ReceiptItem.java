package se.lecani.Receiptory;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ReceiptItem {
    public enum Kind {
        PRODUCT, RETURN, DEPOSIT, DISCOUNT, ROUNDING, TAX, FEE, PAYMENT, INFORMATION;

        boolean affectsTotal() {
            return this != PAYMENT && this != INFORMATION;
        }
    }

    public final String name;
    public final double cost;
    public final String rawName;
    public final Kind kind;
    public final BigDecimal quantity;
    public final String quantityUnit;
    public final Long unitPriceMinor;
    public final long amountMinor;
    public final String sku;
    public final String taxCode;
    final List<ScanEvidence> evidence;
    final String reviewReason;
    final boolean userEdited;

    public ReceiptItem(String name, double cost) {
        this(name, "", Kind.PRODUCT, null, "", null, Math.round(cost * 100), "", "",
                Collections.emptyList(), "", cost, false);
    }

    ReceiptItem(String name, String rawName, Kind kind, BigDecimal quantity, String quantityUnit,
                Long unitPriceMinor, long amountMinor, String sku, String taxCode,
                List<ScanEvidence> evidence, String reviewReason) {
        this(name, rawName, kind, quantity, quantityUnit, unitPriceMinor, amountMinor, sku, taxCode,
                evidence, reviewReason, amountMinor / 100.0, false);
    }

    private ReceiptItem(String name, String rawName, Kind kind, BigDecimal quantity, String quantityUnit,
                        Long unitPriceMinor, long amountMinor, String sku, String taxCode,
                        List<ScanEvidence> evidence, String reviewReason, double cost, boolean userEdited) {
        this.name = name;
        this.cost = cost;
        this.rawName = rawName == null ? "" : rawName;
        this.kind = kind == null ? Kind.PRODUCT : kind;
        this.quantity = quantity;
        this.quantityUnit = quantityUnit == null ? "" : quantityUnit;
        this.unitPriceMinor = unitPriceMinor;
        this.amountMinor = amountMinor;
        this.sku = sku == null ? "" : sku;
        this.taxCode = taxCode == null ? "" : taxCode;
        this.evidence = Collections.unmodifiableList(new ArrayList<>(evidence));
        this.reviewReason = reviewReason == null ? "" : reviewReason;
        this.userEdited = userEdited;
    }

    ReceiptItem edited(String name, double cost, Kind kind, BigDecimal quantity,
                       String unit, Long unitPriceMinor) {
        return new ReceiptItem(name, rawName, kind, quantity, unit, unitPriceMinor,
                Math.round(cost * 100), sku, taxCode, evidence, "", cost, true);
    }

    public static ReceiptItem fromJson(JSONObject json) {
        String name = json.optString("name", "Unknown item");
        double cost = json.isNull("amountMinor") ? json.optDouble("cost", 0)
                : json.optLong("amountMinor") / 100.0;
        if (!Double.isFinite(cost)) cost = 0;
        Kind kind;
        try {
            kind = Kind.valueOf(json.optString("kind"));
        } catch (IllegalArgumentException ignored) {
            kind = Kind.PRODUCT;
        }
        BigDecimal quantity = null;
        if (!json.isNull("quantity")) {
            try {
                quantity = new BigDecimal(json.optString("quantity"));
                if (quantity.precision() > 12 || Math.abs((long) quantity.scale()) > 6) quantity = null;
            } catch (NumberFormatException ignored) {
                // Keep a damaged optional quantity missing.
            }
        }
        List<ScanEvidence> evidence = new ArrayList<>();
        JSONArray sources = json.optJSONArray("evidence");
        if (sources != null) {
            for (int i = 0; i < sources.length(); i++) {
                JSONObject source = sources.optJSONObject(i);
                if (source != null) evidence.add(ScanEvidence.fromJson(source));
            }
        }
        return new ReceiptItem(name, json.optString("rawName"), kind, quantity,
                json.optString("quantityUnit"), json.isNull("unitPriceMinor") ? null : json.optLong("unitPriceMinor"),
                json.optLong("amountMinor", Math.round(cost * 100)), json.optString("sku"),
                json.optString("taxCode"), evidence, json.optString("reviewReason"), cost,
                json.optBoolean("userEdited"));
    }

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("name", name);
        json.put("cost", cost);
        json.put("amountMinor", amountMinor);
        json.put("kind", kind.name());
        if (!rawName.isEmpty()) json.put("rawName", rawName);
        if (quantity != null) json.put("quantity", quantity.toPlainString());
        if (!quantityUnit.isEmpty()) json.put("quantityUnit", quantityUnit);
        if (unitPriceMinor != null) json.put("unitPriceMinor", unitPriceMinor);
        if (!sku.isEmpty()) json.put("sku", sku);
        if (!taxCode.isEmpty()) json.put("taxCode", taxCode);
        if (!reviewReason.isEmpty()) json.put("reviewReason", reviewReason);
        if (userEdited) json.put("userEdited", true);
        if (!evidence.isEmpty()) {
            JSONArray sources = new JSONArray();
            for (ScanEvidence source : evidence) sources.put(source.toJson());
            json.put("evidence", sources);
        }
        return json;
    }
}

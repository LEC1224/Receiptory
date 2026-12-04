package se.lecani.Receiptory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

/** The only information a model can return is a selection of rows it was actually sent. */
final class ReceiptAiRows {
    private static final int MAX_ROWS = 96, MAX_BYTES = 10_000;
    private static final Pattern IDENTIFIER = Pattern.compile("(?iu)\\b(?:medlemsnummer|medlemsnr|"
            + "member(?:ship)? (?:id|no|number)|loyalty (?:id|no|number)|card (?:number|no)|"
            + "kortnr|iban|auth code)\\b|\\b(?:ref(?:erence)?|tvr|aid)\\s*:|"
            + "[*xX•]{3,}[- ]*\\d{2,}|\\S+@\\S+\\.\\S+|(?<!\\d)\\d{12,}(?!\\d)|"
            + "(?<!\\d)\\d{4}(?:[ -]\\d{4}){3}(?!\\d)");
    private static final Pattern SUMMARY = Pattern.compile("^(?:total\\w*|subtotal|sub total|"
            + "att betala|amount (?:due|paid)|cash|kontant|change|vaxel|bankkort|mastercard|visa|"
            + "netto|brutto|tax summary|moms|vat total)\\b");
    final List<String> lines;
    private final boolean complete;

    ReceiptAiRows(String raw) {
        List<String> kept = new ArrayList<>();
        boolean clipped = false;
        int bytes = 0;
        String[] source = raw.split("\\n");
        for (int i = 0; i < source.length; i++) {
            String row = source[i].trim();
            if (row.isEmpty() || IDENTIFIER.matcher(row).find()) continue;
            if (source.length > MAX_ROWS && i >= 64 && i < source.length - 32) { clipped = true; continue; }
            int size = row.getBytes(StandardCharsets.UTF_8).length;
            if (row.length() > 220 || bytes + size > MAX_BYTES || kept.size() >= MAX_ROWS) { clipped = true; continue; }
            kept.add(row);
            bytes += size;
        }
        lines = Collections.unmodifiableList(kept);
        complete = !clipped;
    }

    String numbered() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) text.append(i + 1).append(' ').append(lines.get(i)).append('\n');
        return text.toString();
    }

    /** Returns an independent, user-reviewable proposal. No generated amounts or labels are persisted. */
    Receipt propose(Receipt saved, JSONObject selection, Locale locale) throws JSONException {
        if (selection.length() != 4) throw new JSONException("Invalid receipt selection.");
        int merchant = index(selection.get("merchant"), true);
        int date = index(selection.get("date"), true);
        int total = index(selection.get("total"), true);
        JSONArray itemIds = selection.getJSONArray("items");
        if (itemIds.length() > lines.size()) throw new JSONException("Too many rows.");
        List<Integer> itemRows = new ArrayList<>(itemIds.length());
        int previous = 0;
        for (int i = 0; i < itemIds.length(); i++) {
            int id = index(itemIds.get(i), false);
            if (id <= previous || id == merchant || id == total || id == date) throw new JSONException("Conflicting receipt rows.");
            itemRows.add(id);
            previous = id;
        }
        if ((merchant > 0 && (merchant == date || merchant == total)) || (date > 0 && date == total)) {
            throw new JSONException("Conflicting receipt fields.");
        }

        Receipt proposed = Receipt.fromJson(saved.toJson());
        if (merchant > 0 && editable(saved, MERCHANT, ReceiptRescan.isMissingMerchant(saved.merchant))) {
            String name = line(merchant);
            String key = ReceiptParser.key(name);
            if (name.length() <= 100 && ReceiptLine.hasName(name) && !ReceiptMerchant.address(key)
                    && !ReceiptMerchant.location(key) && !SUMMARY.matcher(key).find()
                    && ReceiptMoney.atEnd(name) == null && !name.equalsIgnoreCase(saved.merchant)) {
                proposed.merchant = name;
                confirmed(proposed, MERCHANT, name);
            }
        }
        if (date > 0 && editable(saved, DATE, saved.date.isEmpty())) {
            String value = line(date);
            String key = ReceiptParser.key(value);
            boolean followsDeadline = date > 1 && ReceiptDate.isNonPurchase(ReceiptParser.key(line(date - 1)));
            if (!followsDeadline && !ReceiptDate.isNonPurchase(key)) {
                ReceiptLayout.Word word = new ReceiptLayout.Word(value, 0, 0, 100, 10);
                ReceiptDate.Result parsed = ReceiptDate.find(ReceiptLayout.rows(Collections.singletonList(word)),
                        Collections.singletonList(key), ReceiptParser.key(numbered()), locale, 1);
                if (!parsed.value.isEmpty() && !parsed.value.equals(saved.date)) {
                    proposed.date = parsed.value;
                    confirmed(proposed, DATE, value);
                }
            }
        }

        boolean rupiah = "IDR".equals(saved.scanDetails.currencyCode);
        List<ReceiptItem> items = parseItems(itemRows, saved, locale, rupiah);
        Long itemsSum = ReceiptRescan.chargedSum(items);
        Long savedSum = ReceiptRescan.chargedSum(saved.items);
        if (total > 0 && editable(saved, TOTAL, saved.total == null)) {
            String row = line(total);
            ReceiptMoney.Amount amount = rupiah ? ReceiptMoney.rupiahAtEnd(row) : ReceiptMoney.atEnd(row);
            // A different total needs independent arithmetic evidence from item rows.
            if (amount != null && (Objects.equals(itemsSum, amount.minor) || Objects.equals(savedSum, amount.minor))
                    && (saved.total == null || Math.round(saved.total * 100) != amount.minor)) {
                proposed.total = amount.minor / 100d;
                confirmed(proposed, TOTAL, row);
            }
        }
        if (complete && !saved.scanDetails.cardSlip && editable(saved, ITEMS, saved.items.isEmpty())
                && saved.items.stream().noneMatch(i -> i.userEdited) && proposed.total != null
                && Objects.equals(itemsSum, Math.round(proposed.total * 100)) && !ReceiptRescan.sameItems(saved.items, items)) {
            proposed.items = items;
            proposed.scanDetails.confirmed(ITEMS);
            proposed.scanDetails.evidence.remove(ITEMS);
        }
        if (!Objects.equals(saved.total, proposed.total) || !ReceiptRescan.sameItems(saved.items, proposed.items)) {
            proposed.itemsNeedReview = !ReceiptRescan.reconciles(proposed);
            if (proposed.itemsNeedReview) proposed.scanDetails.issues.put(ITEMS, ReceiptParser.LINE_SUM_MISMATCH);
            else if (ReceiptParser.LINE_SUM_MISMATCH.equals(proposed.scanDetails.issues.get(ITEMS))) proposed.scanDetails.issues.remove(ITEMS);
        }
        return proposed;
    }

    private List<ReceiptItem> parseItems(List<Integer> ids, Receipt saved, Locale locale, boolean rupiah) {
        List<ReceiptItem> items = new ArrayList<>();
        List<ReceiptItem> unmatched = new ArrayList<>(saved.items);
        for (int id : ids) {
            String row = line(id);
            ReceiptMoney.Amount amount = rupiah ? ReceiptMoney.rupiahAtEnd(row) : ReceiptMoney.itemAtEnd(row);
            if (amount == null || amount.start == 0) return Collections.emptyList();
            String name = row.substring(0, amount.start).trim();
            if (SUMMARY.matcher(ReceiptParser.key(name)).find() || !ReceiptLine.hasName(name)) return Collections.emptyList();
            ReceiptItem parsed = ReceiptLine.parse(name, amount, Collections.singletonList(evidence(row)),
                    false, "sv".equals(locale.getLanguage()) || "SEK".equals(saved.scanDetails.currencyCode), false, false, "");
            if (parsed == null || !parsed.kind.affectsTotal()) return Collections.emptyList();
            // Retain original quantities, source geometry and display names for matching rows.
            for (int i = 0; i < unmatched.size(); i++) {
                ReceiptItem old = unmatched.get(i);
                if (old.amountMinor == parsed.amountMinor && (old.name.equalsIgnoreCase(parsed.name)
                        || (!old.rawName.isEmpty() && old.rawName.equalsIgnoreCase(name)))) {
                    parsed = unmatched.remove(i);
                    break;
                }
            }
            items.add(parsed);
        }
        return items;
    }

    private int index(Object value, boolean allowZero) throws JSONException {
        if (!(value instanceof Integer || value instanceof Long)) throw new JSONException("Expected a row number.");
        long id = ((Number) value).longValue();
        if (id < (allowZero ? 0 : 1) || id > lines.size()) throw new JSONException("Row number out of range.");
        return (int) id;
    }
    private String line(int id) { return lines.get(id - 1); }
    private static boolean editable(Receipt saved, ReceiptExtraction.Field field, boolean missing) {
        ReceiptScanDetails.Origin origin = saved.scanDetails.origin(field);
        return origin == ReceiptScanDetails.Origin.SCAN || (origin == ReceiptScanDetails.Origin.LEGACY && missing);
    }
    private static void confirmed(Receipt receipt, ReceiptExtraction.Field field, String row) {
        receipt.scanDetails.edited(field);
        receipt.scanDetails.evidence.put(field, evidence(row));
    }
    private static ScanEvidence evidence(String row) { return new ScanEvidence(row, "Selected OCR row", null, null); }
}

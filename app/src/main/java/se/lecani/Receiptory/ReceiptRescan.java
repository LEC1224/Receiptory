package se.lecani.Receiptory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static se.lecani.Receiptory.ReceiptExtraction.Field.*;

/** Only the caller can authorize replacing values whose edit history is unknown. */
final class ReceiptRescan {
    enum Mode { FILL_MISSING, IMPROVE, ACCEPT_LEGACY }

    private ReceiptRescan() {}

    static Receipt merge(Receipt saved, ReceiptExtraction scan, boolean replace, long scannedAt) {
        return merge(saved, scan, replace ? Mode.ACCEPT_LEGACY : Mode.FILL_MISSING, scannedAt);
    }

    static Receipt merge(Receipt saved, ReceiptExtraction scan, Mode mode, long scannedAt) {
        boolean merchant = !isMissingMerchant(scan.merchant)
                && replace(saved, scan, MERCHANT, isMissingMerchant(saved.merchant), mode);
        boolean date = !scan.date.isEmpty() && replace(saved, scan, DATE, saved.date.isEmpty(), mode);
        boolean total = scan.totalMinor != null && replace(saved, scan, TOTAL, saved.total == null, mode);
        boolean currency = !scan.currencyCode.isEmpty()
                && replace(saved, scan, CURRENCY, saved.scanDetails.currencyCode.isEmpty(), mode);
        boolean useScannedItems = (scan.cardSlip || !scan.items.isEmpty())
                && replace(saved, scan, ITEMS, saved.items.isEmpty(), mode);
        List<ReceiptItem> items = useScannedItems ? preserveEditedRows(saved.items, scan.items) : saved.items;
        if (items == null) {
            useScannedItems = false;
            items = saved.items;
        }
        Receipt updated = new Receipt(saved.id, saved.categoryId,
                merchant ? scan.merchant : saved.merchant, date ? scan.date : saved.date,
                total ? scan.total : saved.total, saved.photoPath,
                new ArrayList<>(items), scan.rawText, saved.createdAt, saved.archived,
                Receipt.AI_SCAN_EXTRACTED, scannedAt, "");
        updated.scanDetails = saved.scanDetails.copy();
        if (merchant) updated.scanDetails.apply(scan, MERCHANT);
        if (date) updated.scanDetails.apply(scan, DATE);
        if (total) updated.scanDetails.apply(scan, TOTAL);
        if (currency) updated.scanDetails.apply(scan, CURRENCY);
        if (useScannedItems) updated.scanDetails.apply(scan, ITEMS);

        // A failed read should not erase a known value, but a disagreement between
        // two automatic readings is still worth surfacing.
        for (ReceiptExtraction.Field field : ReceiptExtraction.Field.values()) {
            if (saved.scanDetails.origin(field) == ReceiptScanDetails.Origin.SCAN
                    && scan.issues.containsKey(field)) {
                updated.scanDetails.issues.put(field, scan.issues.get(field));
            }
        }
        updated.itemsNeedReview = !reconciles(updated)
                || (useScannedItems && scan.itemsNeedReview)
                || (!useScannedItems && updated.scanDetails.issues.containsKey(ITEMS));
        return updated;
    }

    /** Keep a user row only when the reread can be matched unambiguously on the same photo. */
    private static List<ReceiptItem> preserveEditedRows(List<ReceiptItem> saved, List<ReceiptItem> scanned) {
        List<ReceiptItem> merged = new ArrayList<>(scanned);
        boolean[] claimed = new boolean[scanned.size()];
        for (ReceiptItem row : saved) {
            if (!row.userEdited) continue;
            int match = -1;
            for (int i = 0; i < scanned.size(); i++) {
                if (!sameSourceRow(row, scanned.get(i))) continue;
                if (match != -1 || claimed[i]) return null;
                match = i;
            }
            if (match < 0) return null;
            claimed[match] = true;
            merged.set(match, row);
        }
        return merged;
    }

    private static boolean sameSourceRow(ReceiptItem a, ReceiptItem b) {
        // Use the photo location instead of a description or amount the user may have edited.
        for (ScanEvidence left : a.evidence) {
            float[] l = verticalSpan(left);
            if (l == null) continue;
            for (ScanEvidence right : b.evidence) {
                float[] r = verticalSpan(right);
                if (r == null) continue;
                float overlap = Math.min(l[1], r[1]) - Math.max(l[0], r[0]);
                if (overlap > .6f * Math.max(l[1] - l[0], r[1] - r[0])) return true;
            }
        }
        return false;
    }

    private static float[] verticalSpan(ScanEvidence evidence) {
        float[] points = evidence.polygon();
        if (points == null) return null;
        float top = 1, bottom = 0;
        for (int i = 1; i < points.length; i += 2) {
            top = Math.min(top, points[i]);
            bottom = Math.max(bottom, points[i]);
        }
        return top < bottom ? new float[]{top, bottom} : null;
    }

    private static boolean replace(Receipt saved, ReceiptExtraction scan, ReceiptExtraction.Field field,
                                   boolean missing, Mode mode) {
        ReceiptScanDetails.Origin origin = saved.scanDetails.origin(field);
        if (origin == ReceiptScanDetails.Origin.USER) return false;
        if (missing) return true;
        if (mode == Mode.FILL_MISSING) return false;
        if (mode != Mode.ACCEPT_LEGACY && origin != ReceiptScanDetails.Origin.SCAN) return false;
        return origin == ReceiptScanDetails.Origin.LEGACY || !scan.issues.containsKey(field)
                || saved.scanDetails.issues.containsKey(field);
    }

    static boolean reconciles(Receipt receipt) {
        if (receipt.total == null) return false;
        if (receipt.scanDetails.cardSlip && receipt.items.isEmpty()) return true;
        Long sum = chargedSum(receipt.items);
        return sum != null && sum == Math.round(receipt.total * 100);
    }

    static Long chargedSum(List<ReceiptItem> items) {
        long sum = 0;
        boolean charge = false;
        for (ReceiptItem item : items) {
            if (item.kind.affectsTotal()) {
                try {
                    sum = Math.addExact(sum, item.amountMinor);
                } catch (ArithmeticException overflow) {
                    return null;
                }
                charge = true;
            }
        }
        return charge ? sum : null;
    }

    static boolean sameItems(List<ReceiptItem> left, List<ReceiptItem> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            ReceiptItem a = left.get(i), b = right.get(i);
            if (!a.name.equals(b.name) || a.amountMinor != b.amountMinor || a.kind != b.kind
                    || !sameQuantity(a, b) || !a.quantityUnit.equals(b.quantityUnit)
                    || !Objects.equals(a.unitPriceMinor, b.unitPriceMinor)
                    || !a.sku.equals(b.sku) || !a.taxCode.equals(b.taxCode)) return false;
        }
        return true;
    }

    private static boolean sameQuantity(ReceiptItem a, ReceiptItem b) {
        return a.quantity == null || b.quantity == null ? a.quantity == b.quantity
                : a.quantity.compareTo(b.quantity) == 0;
    }

    static boolean isMissingMerchant(String value) {
        String clean = value == null ? "" : value.trim();
        return clean.isEmpty() || "Receipt".equalsIgnoreCase(clean) || "Unknown merchant".equalsIgnoreCase(clean);
    }
}

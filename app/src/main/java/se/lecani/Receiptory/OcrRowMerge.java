package se.lecani.Receiptory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Aligns complete row observations by position. Amounts are never stitched word by word. */
final class OcrRowMerge {
    private static final Pattern PRICE = Pattern.compile("\\d[.,]\\s*\\d{2}(?!\\d)");
    private static final Pattern DAMAGED = Pattern.compile("\\p{L}[?\\ufffd]\\p{L}|[?\\ufffd]\\p{L}{2}");
    private OcrRowMerge() {}

    static List<ReceiptLayout.Word> combine(List<ReceiptLayout.Word> base,
                                           List<ReceiptLayout.Word> recovered,
                                           float top, float bottom, boolean preferRecovery) {
        List<ReceiptLayout.Row> original = ReceiptLayout.rows(base);
        List<ReceiptLayout.Row> incoming = ReceiptLayout.rows(recovered);
        List<ReceiptLayout.Row> chosen = new ArrayList<>(original);
        boolean[] used = new boolean[original.size()];
        for (ReceiptLayout.Row row : incoming) {
            // Tile edges can cut a word. Use those rows only when no fuller observation exists.
            boolean edge = row.y - top < row.height * 0.9f || bottom - row.y < row.height * 0.9f;
            int match = nearest(row, original, used);
            if (match < 0) {
                if (nearest(row, original, null) < 0) chosen.add(row);
                continue;
            }
            used[match] = true;
            ReceiptLayout.Row before = original.get(match);
            if (prefer(row, before, edge, preferRecovery)) chosen.set(match, row);
        }
        chosen.sort(Comparator.comparingDouble(r -> r.y));
        List<ReceiptLayout.Word> result = new ArrayList<>();
        for (ReceiptLayout.Row row : chosen) result.addAll(row.words);
        return result;
    }

    private static int nearest(ReceiptLayout.Row row, List<ReceiptLayout.Row> rows, boolean[] used) {
        float right = right(row);
        int match = -1;
        float distance = Float.POSITIVE_INFINITY;
        for (int i = 0; i < rows.size(); i++) {
            if (used != null && used[i]) continue;
            ReceiptLayout.Row other = rows.get(i);
            float delta = Math.abs(row.y - other.y);
            if (delta >= distance || delta > Math.max(2, Math.min(row.height, other.height) * 0.74f)) continue;
            float otherRight = right(other);
            float overlap = Math.min(right, otherRight) - Math.max(row.left, other.left);
            if (overlap < Math.min(right - row.left, otherRight - other.left) * 0.24f) continue;
            distance = delta;
            match = i;
        }
        return match;
    }

    private static float right(ReceiptLayout.Row row) {
        float right = row.left;
        for (ReceiptLayout.Word word : row.words) right = Math.max(right, word.right);
        return right;
    }

    private static boolean prefer(ReceiptLayout.Row candidate, ReceiptLayout.Row current,
                                  boolean edge, boolean preferRecovery) {
        if (candidate.text.equals(current.text)) return confidence(candidate) > confidence(current) + 0.05f;
        if (edge && candidate.words.size() < current.words.size()) return false;
        boolean candidateAmount = PRICE.matcher(candidate.text).find();
        boolean currentAmount = PRICE.matcher(current.text).find();
        if (currentAmount && !candidateAmount) return false;
        // A cropped description must not displace a fuller row with a price column.
        if (candidate.words.size() * 2 < current.words.size()
                && candidate.text.length() < current.text.length() * 0.6f) return false;
        return score(candidate, candidateAmount) + (preferRecovery ? 0.12f : 0)
                > score(current, currentAmount) + 0.04f;
    }

    private static float score(ReceiptLayout.Row row, boolean amount) {
        return confidence(row) + (amount ? 0.20f : 0)
                + Math.min(0.10f, row.text.length() * 0.004f)
                - (DAMAGED.matcher(row.text).find() ? 0.20f : 0);
    }

    private static float confidence(ReceiptLayout.Row row) {
        float sum = 0;
        int count = 0;
        for (ReceiptLayout.Word word : row.words) {
            if (word.evidence != null && Float.isFinite(word.evidence.confidence)) {
                sum += word.evidence.confidence;
                count++;
            }
        }
        return count == 0 ? 0.5f : sum / count;
    }
}

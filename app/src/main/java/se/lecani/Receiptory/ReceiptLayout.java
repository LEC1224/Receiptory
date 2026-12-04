package se.lecani.Receiptory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Reassembles rows without discarding the layout and original OCR tokens. */
final class ReceiptLayout {
    private ReceiptLayout() {}

    static List<Row> rows(List<Word> words) {
        if (words.isEmpty()) {
            return Collections.emptyList();
        }
        List<Word> ordered = new ArrayList<>(words);
        ordered.sort((a, b) -> Float.compare(a.y, b.y));
        List<Float> heights = new ArrayList<>();
        for (Word word : ordered) {
            heights.add(word.height);
        }
        Collections.sort(heights);
        float median = heights.get(heights.size() / 2);

        List<Band> bands = new ArrayList<>();
        for (Word word : ordered) {
            Band nearest = null;
            float best = Float.POSITIVE_INFINITY;
            // Geometry remains decisive if OCR grouped more than one printed line together.
            for (int i = bands.size() - 1; i >= Math.max(0, bands.size() - 16); i--) {
                Band band = bands.get(i);
                float local = Math.max(median * 0.55f, Math.min(band.height, word.height));
                float delta = Math.abs(word.y - band.baselineAt(word.left));
                boolean related = band.sameOcrLine(word);
                if (delta > Math.max(2f, local * (related ? 0.95f : 0.59f))) {
                    continue;
                }
                float cost = delta / local - (related ? 0.25f : 0);
                if (cost < best) {
                    best = cost;
                    nearest = band;
                }
            }
            if (nearest == null) {
                nearest = new Band(word);
                bands.add(nearest);
            } else {
                nearest.add(word);
            }
        }

        bands.sort((a, b) -> Float.compare(a.y, b.y));
        List<Row> rows = new ArrayList<>(bands.size());
        for (Band band : bands) {
            band.words.sort((a, b) -> Float.compare(a.left, b.left));
            rows.add(new Row(band, median));
        }
        return rows;
    }

    static final class Word {
        final String text;
        final float left;
        final float right;
        final float y;
        final float height;
        final OcrEvidence evidence;

        Word(String text, float left, float top, float right, float bottom) {
            this(text, left, top, right, bottom, null);
        }

        Word(String text, float left, float top, float right, float bottom, OcrEvidence evidence) {
            this.text = text.replace('\u00a0', ' ').replace('\u202f', ' ').trim();
            this.left = left;
            this.right = right;
            this.y = (top + bottom) / 2;
            this.height = Math.max(1, bottom - top);
            this.evidence = evidence;
        }
    }

    private static final class Band {
        final List<Word> words = new ArrayList<>();
        float y;
        float height;
        Word leftmost;
        Word rightmost;

        Band(Word word) {
            leftmost = rightmost = word;
            add(word);
        }

        void add(Word word) {
            words.add(word);
            y += (word.y - y) / words.size();
            height += (word.height - height) / words.size();
            if (word.left < leftmost.left) leftmost = word;
            if (word.left > rightmost.left) rightmost = word;
        }

        float baselineAt(float x) {
            float span = rightmost.left - leftmost.left;
            // A stable local slope is useful on a crease. Bound extrapolation so a slanted
            // row cannot absorb its neighbors at the other side of the receipt.
            if (span < 4 * height || words.size() < 3) return y;
            float slope = Math.max(-0.10f, Math.min(0.10f, (rightmost.y - leftmost.y) / span));
            float projected = leftmost.y + (x - leftmost.left) * slope;
            return y + Math.max(-height * .55f, Math.min(height * .55f, projected - y));
        }

        boolean sameOcrLine(Word word) {
            OcrEvidence a = leftmost.evidence;
            OcrEvidence b = word.evidence;
            return a != null && b != null && a.passId == b.passId
                    && a.blockId == b.blockId && a.lineId >= 0 && a.lineId == b.lineId;
        }
    }

    static final class Row {
        final String text;
        final float left;
        final float y;
        final float height;
        final List<Word> words;
        private final int[] offsets;

        Row(Band band, float median) {
            this.words = Collections.unmodifiableList(new ArrayList<>(band.words));
            this.y = band.y;
            this.height = Math.max(median * 0.65f, Math.min(median * 1.8f, band.height));
            this.left = words.get(0).left;
            this.offsets = new int[words.size()];
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < words.size(); i++) {
                Word word = words.get(i);
                if (i > 0) {
                    // A large gap separates columns. Preserve a single space inside 1 234,56.
                    builder.append(word.left - words.get(i - 1).right > height * 0.9f ? "  " : " ");
                }
                offsets[i] = builder.length();
                builder.append(word.text);
            }
            text = builder.toString();
        }

        float rightAt(int offset) {
            for (int i = offsets.length - 1; i >= 0; i--) {
                if (offset >= offsets[i]) return words.get(i).right;
            }
            return words.get(0).right;
        }

        float leftAt(int offset) {
            for (int i = offsets.length - 1; i >= 0; i--) {
                if (offset >= offsets[i]) return words.get(i).left;
            }
            return words.get(0).left;
        }

        Row between(float start, float end) {
            Band slice = null;
            for (Word word : words) {
                float center = (word.left + word.right) / 2;
                if (center < start || center >= end) continue;
                if (slice == null) slice = new Band(word);
                else slice.add(word);
            }
            return slice == null ? null : new Row(slice, height);
        }

        ScanEvidence evidence() {
            return evidence(0, text.length());
        }

        ScanEvidence evidence(int start, int end) {
            start = Math.max(0, Math.min(start, text.length()));
            end = Math.max(start, Math.min(end, text.length()));
            String pass = "";
            Float confidence = null;
            float left = Float.POSITIVE_INFINITY, top = Float.POSITIVE_INFINITY;
            float right = Float.NEGATIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < words.size(); i++) {
                Word word = words.get(i);
                if (offsets[i] + word.text.length() <= start || offsets[i] >= end || word.evidence == null) {
                    continue;
                }
                OcrEvidence source = word.evidence;
                if (pass.isEmpty()) pass = source.passName;
                else if (!pass.equals(source.passName)) pass = "Combined";
                if (Float.isFinite(source.confidence)) {
                    confidence = confidence == null ? source.confidence : Math.min(confidence, source.confidence);
                }
                float[] polygon = source.sourcePolygon();
                if (polygon == null) continue;
                for (int j = 0; j + 1 < polygon.length; j += 2) {
                    left = Math.min(left, polygon[j]);
                    top = Math.min(top, polygon[j + 1]);
                    right = Math.max(right, polygon[j]);
                    bottom = Math.max(bottom, polygon[j + 1]);
                }
            }
            float[] polygon = left < right && top < bottom
                    ? new float[]{left, top, right, top, right, bottom, left, bottom} : null;
            return new ScanEvidence(text.substring(start, end), pass, polygon, confidence);
        }
    }
}

package se.lecani.Receiptory;

import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;

import com.google.android.gms.tasks.Task;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Used serially on the receipt worker, never on the UI thread. */
final class LocalReceiptScanner implements AutoCloseable {
    enum Stage { PREPARING, READING, CHECKING, RECOVERING }

    interface Control {
        boolean isCancelled();
        default void onProgress(Stage stage) {}
        default void onPass(PassReport pass) {}
        default void onReadingReady(ReceiptExtraction first) {}
        default boolean useCurrentReading() { return false; }
    }

    static final class PassReport {
        final String name;
        final int width;
        final int height;
        final long elapsedMillis;
        final int wordCount;
        final String rawText;
        final List<ReceiptLayout.Word> words;

        PassReport(String name, int width, int height, long elapsedMillis, String rawText,
                   List<ReceiptLayout.Word> words) {
            this.name = name;
            this.width = width;
            this.height = height;
            this.elapsedMillis = elapsedMillis;
            this.rawText = rawText;
            this.words = Collections.unmodifiableList(new ArrayList<>(words));
            this.wordCount = words.size();
        }
    }

    private static final Control UNINTERRUPTED = () -> false;
    private static final long RECOVERY_MILLIS = 15_000;
    private static final long NATIVE_HANDOFF_MILLIS = 2_500;
    private static final long MAX_PIXELS = 16_000_000;
    private static final int MAX_PASSES = 8;
    static final String PRICE_PASS = "Price detail";
    static final String DESCRIPTION_PASS = "Description detail";
    static final String DESCRIPTION_CONTRAST_PASS = "Description detail contrast";
    private static final int MAX_PRICE_CELLS = 6;
    private static final Pattern ITEM_BOUNDARY = Pattern.compile(
            "(?:^| )(?:(?:start|borjan) +sjalvskanning|(?:butik|kvitto|kassa) +.{0,55}datum|"
                    + "beskrivning +.{0,25}pris|(?:description|item) +.{0,25}(?:price|amount))(?: |$)");
    private TextRecognizer recognizer;
    private final boolean detailReads;
    /** Only occupied while an interrupted/timed-out native task still owns its input. */
    private Task<Text> pending;

    LocalReceiptScanner() {
        this(true);
    }

    LocalReceiptScanner(boolean detailReads) {
        this.detailReads = detailReads;
    }

    ReceiptExtraction scan(File photo, Locale locale) throws IOException {
        return scan(photo, locale, UNINTERRUPTED);
    }

    ReceiptExtraction scan(File photo, Locale locale, Control control) throws IOException {
        checkCancelled(control);
        control.onProgress(Stage.PREPARING);
        awaitPreviousPass(control);
        try (ReceiptImagePreparation image = new ReceiptImagePreparation(photo)) {
            return new Reading(image, locale, control).scan();
        }
    }

    private void awaitPreviousPass(Control control) throws IOException {
        if (pending != null && !pending.isComplete()) {
            // Cancellation and timeout detach the UI promptly, but ML Kit may still
            // own the previous bitmap. Give it a short head start on the next scan.
            CountDownLatch finished = new CountDownLatch(1);
            pending.addOnCompleteListener(Runnable::run, ignored -> finished.countDown());
            long deadline = SystemClock.elapsedRealtime() + NATIVE_HANDOFF_MILLIS;
            while (!pending.isComplete()) {
                checkCancelled(control);
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new IOException("The previous scan is still finishing. Try again shortly.");
                try {
                    if (finished.await(Math.min(remaining, 100L), TimeUnit.MILLISECONDS)) break;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("Scanning was interrupted.");
                }
            }
        }
        pending = null;
        checkCancelled(control);
    }

    private final class Reading {
        private final ReceiptImagePreparation image;
        private final Locale locale;
        private final Control control;
        private final long start = SystemClock.elapsedRealtime();
        private final List<ReceiptExtraction> observations = new ArrayList<>();
        private final List<ReceiptItem> croppedQuantities = new ArrayList<>();
        private List<ReceiptLayout.Word> anchor = Collections.emptyList();
        private List<ReceiptLayout.Word> merged = Collections.emptyList();
        private ReceiptExtraction mergedResult;
        private ReceiptImagePreparation.Paper paper;
        private boolean paperwork;
        private boolean offeredReading;
        private int passes;
        private long pixels;
        private double skew = Double.NaN;

        Reading(ReceiptImagePreparation image, Locale locale, Control control) {
            this.image = image;
            this.locale = locale;
            this.control = control;
        }

        ReceiptExtraction scan() throws IOException {
            control.onProgress(Stage.READING);
            read("Original", image.full(), null, 1, false, true);
            control.onProgress(Stage.CHECKING);
            RectF document = receiptBounds();
            // A detected page can be much narrower than the photo or the original word union.
            // The uncropped observation remains available even if this boundary is misleading.
            boolean tightPaper = paper != null && paper.bounds.width() < image.width * 0.85f;
            boolean tiny = medianHeight(anchor) < 17;
            if (canRead() && !paperwork && (needsRecovery() || (tiny && tightPaper))) {
                control.onProgress(Stage.RECOVERING);
                float scale = usefulScale(anchor, document);
                boolean longReceipt = document.height() > document.width() * 4.5f
                        && document.height() * scale > 3200;
                if ((!longReceipt || anchor.isEmpty()) && (!document.equals(image.full()) || scale > 1)) {
                    // At natural resolution a tight crop already allocates more of the OCR input
                    // to the paper. Upscaling a whole screenshot is not always an improvement.
                    read("Receipt crop", document, null, tightPaper ? 1 : scale, false, true, skew);
                }
                RectF itemTable = null;
                if (canRead() && needsRecovery() && !longReceipt) {
                    itemTable = itemTable(document);
                    if (itemTable != null) read("Item table", itemTable, null,
                            Math.max(2.25f, scale), false, false, skew);
                }

                // Try a local contrast alternative for hard receipts. This preserves the original
                // observations and is deliberately not a global binarization of the source photo.
                if (canRead() && needsRecovery() && (!longReceipt || anchor.isEmpty())) {
                    read("Receipt contrast", document, paper, Math.min(2.2f, scale), true, true);
                }
                if (canRead() && longReceipt && needsRecovery()) {
                    readTiles(document, scale);
                }
                if (canRead() && needsRecovery()) {
                    readUncertainRegions(document, scale);
                }
                if (canRead() && itemTable != null && needsRecovery() && best().itemsNeedReview) {
                    read("Item table contrast", itemTable, null, Math.max(2.1f, scale), true, false);
                }
                if (canRead() && !paperwork && (best() == null || !ReceiptScanSelection.complete(best()))
                        && (!document.equals(image.full()) && (tiny || best() == null))) {
                    // Check outside a guessed page boundary when the narrow passes have not resolved
                    // the receipt. A hidden header or footer may have had no original OCR tokens.
                    read("Full photo contrast", image.full(), null, 1.6f, true, true);
                }
            }
            checkCancelled(control);
            if (observations.isEmpty()) {
                throw new IOException("No readable text. Try a sharper photo or enter the receipt manually.");
            }
            control.onProgress(Stage.CHECKING);
            ReceiptExtraction result = ReceiptScanSelection.choose(observations, croppedQuantities);
            return control.useCurrentReading() ? result : verifyDescriptions(verifyPrice(result));
        }

        private ReceiptExtraction verifyPrice(ReceiptExtraction result) throws IOException {
            long now = SystemClock.elapsedRealtime();
            long deadline = Math.min(start + RECOVERY_MILLIS, now + 950);
            if (!detailReads || paperwork || pending != null || now + 150 >= deadline || result.cardSlip
                    || !result.itemsNeedReview || !result.totalCorroborated || result.totalMinor == null
                    || result.issues.containsKey(ReceiptExtraction.Field.TOTAL)
                    || result.issues.containsKey(ReceiptExtraction.Field.CURRENCY)) return result;
            long sum = 0;
            int charged = 0;
            for (ReceiptItem item : result.items) if (item.kind.affectsTotal()) {
                sum += item.amountMinor;
                charged++;
            }
            long difference = result.totalMinor - sum;
            if (charged < 3 || charged > 80 || difference == 0) return result;
            List<Integer> candidates = new ArrayList<>();
            for (int i = 0; i < result.items.size(); i++) {
                ReceiptItem item = result.items.get(i);
                long corrected = item.amountMinor + difference;
                ScanEvidence price = ReceiptScanSelection.amountEvidence(item);
                if (item.kind != ReceiptItem.Kind.PRODUCT || item.userEdited || item.amountMinor <= 0 || corrected <= 0
                        || !ReceiptScanSelection.oneDifferentDigit(item.amountMinor, corrected)) continue;
                if (!ReceiptScanSelection.printedAmount(price, item.amountMinor) || sourceBounds(price) == null) return result;
                candidates.add(i);
            }
            if (candidates.isEmpty() || candidates.size() > MAX_PRICE_CELLS) return result;

            int selected = -1;
            ScanEvidence evidence = null;
            control.onProgress(Stage.RECOVERING);
            try {
                for (int index : candidates) {
                    checkCancelled(control);
                    if (SystemClock.elapsedRealtime() >= deadline) return result;
                    ReceiptItem item = result.items.get(index);
                    ScanEvidence source = ReceiptScanSelection.amountEvidence(item);
                    ScanEvidence reading = readPrice(source, deadline);
                    ReceiptMoney.Amount amount = reading == null ? null : ReceiptMoney.exact(reading.text);
                    if (amount == null || reading.confidence == null || reading.confidence < .55f) return result;
                    if (amount.minor == item.amountMinor) continue;
                    if (amount.minor != item.amountMinor + difference || reading.confidence < .67f) return result;
                    if (selected >= 0) return result;
                    selected = index;
                    evidence = reading;
                }
            } catch (InterruptedIOException cancelled) {
                throw cancelled;
            } catch (IOException unavailable) {
                // A timed out or unreadable cell leaves the original discrepancy for review.
                return result;
            } finally {
                control.onProgress(Stage.CHECKING);
            }
            checkCancelled(control);
            return selected < 0 || SystemClock.elapsedRealtime() > deadline ? result
                    : ReceiptScanSelection.withVerifiedPrice(result, selected,
                    result.items.get(selected).amountMinor + difference, evidence);
        }

        private ScanEvidence readPrice(ScanEvidence source, long deadline) throws IOException {
            RectF region = sourceBounds(source);
            if (region == null || region.width() < 8 || region.height() < 5
                    || region.width() > 7 * region.height()) return null;
            region.inset(-region.height() * .37f, -region.height() * .21f);
            float scale = Math.min(3, 158f / region.height());
            return readDetail(source, region, scale, false, PRICE_PASS, deadline);
        }

        private ReceiptExtraction verifyDescriptions(ReceiptExtraction result) throws IOException {
            long now = SystemClock.elapsedRealtime();
            long deadline = Math.min(start + RECOVERY_MILLIS, now + 750);
            if (control.useCurrentReading() || !detailReads || paperwork || pending != null || result.cardSlip || result.itemsNeedReview
                    || now + 150 >= deadline || !result.issues.containsKey(ReceiptExtraction.Field.ITEMS)) return result;
            int attempted = 0;
            for (int index = 0; index < result.items.size() && attempted < 3; index++) {
                ReceiptItem item = result.items.get(index);
                if (item.kind != ReceiptItem.Kind.PRODUCT || !item.reviewReason.equals(ReceiptLine.CHECK_DESCRIPTION)
                        || item.evidence.size() < 2) continue;
                ScanEvidence source = item.evidence.get(0);
                RectF region = sourceBounds(source);
                if (region == null || region.width() < 15 || region.height() < 5
                        || region.width() > 26 * region.height()) continue;
                RectF price = sourceBounds(ReceiptScanSelection.amountEvidence(item));
                if (price == null || price.left - region.right < region.height() * .3f
                        || Math.abs(price.centerY() - region.centerY()) > region.height() * 1.2f) continue;
                region.inset(-region.height() * .31f, -region.height() * .13f);
                region.right = Math.min(region.right, price.left - region.height() * .10f);
                float scale = Math.min(3, Math.min(122f / region.height(), 1500f / region.width()));
                if (SystemClock.elapsedRealtime() >= deadline - 120) break;
                if (++attempted == 1) control.onProgress(Stage.RECOVERING);
                try {
                    ScanEvidence first = readDetail(source, region, scale, false, DESCRIPTION_PASS, deadline);
                    if (first == null) continue;
                    ReceiptExtraction updated = ReceiptScanSelection.withDescription(result, index, first, null);
                    if (updated == result && SystemClock.elapsedRealtime() < deadline - 80) {
                        ScanEvidence contrast = readDetail(source, region, scale, true, DESCRIPTION_CONTRAST_PASS, deadline);
                        updated = ReceiptScanSelection.withDescription(result, index, first, contrast);
                    }
                    result = updated;
                } catch (InterruptedIOException cancelled) {
                    throw cancelled;
                } catch (IOException unavailable) {
                    break;
                }
            }
            if (attempted > 0) control.onProgress(Stage.CHECKING);
            checkCancelled(control);
            return result;
        }

        private ScanEvidence readDetail(ScanEvidence source, RectF region, float scale, boolean contrast,
                                        String name, long deadline) throws IOException {
            checkCancelled(control);
            if (region.width() * region.height() * scale * scale + pixels > MAX_PIXELS) return null;
            long begin = SystemClock.elapsedRealtime();
            ReceiptImagePreparation.Frame frame = image.prepare(region, null, scale, contrast);
            int width = frame.bitmap.getWidth(), height = frame.bitmap.getHeight();
            if (SystemClock.elapsedRealtime() >= deadline) {
                frame.bitmap.recycle();
                return null;
            }
            pixels += (long) width * height;
            Text text = recognize(frame.bitmap, control, deadline); // The OCR call owns and releases the bitmap.
            List<ReceiptLayout.Word> words = words(text, frame.transform, name, 1, 0);
            control.onPass(new PassReport(name, width, height,
                    SystemClock.elapsedRealtime() - begin, text.getText(), words));
            List<ReceiptLayout.Row> rows = ReceiptLayout.rows(words);
            if (rows.size() != 1) return null;
            ScanEvidence observed = rows.get(0).evidence();
            return ReceiptScanSelection.samePosition(source, observed) ? observed : null;
        }

        private boolean canRead() {
            return !control.useCurrentReading() && passes < MAX_PASSES && pixels < MAX_PIXELS
                    && SystemClock.elapsedRealtime() - start < RECOVERY_MILLIS && pending == null;
        }

        private ReceiptExtraction best() {
            ReceiptExtraction best = null;
            for (ReceiptExtraction candidate : observations) {
                if (best == null || ReceiptScanSelection.quality(candidate) > ReceiptScanSelection.quality(best)) {
                    best = candidate;
                }
            }
            return best;
        }

        private boolean needsRecovery() {
            if (paperwork) return false;
            ReceiptExtraction best = best();
            if (best == null || !ReceiptScanSelection.complete(best)) return true;
            ScanEvidence date = best.evidence.get(ReceiptExtraction.Field.DATE);
            for (ReceiptExtraction reading : observations) {
                if (!reading.itemsNeedReview && reading.totalMinor != null
                        && !reading.totalMinor.equals(best.totalMinor)) return true;
                if (!reading.date.isEmpty() && !reading.date.equals(best.date)
                        && date != null && reading.evidence.containsKey(ReceiptExtraction.Field.DATE)) return true;
                if (!reading.currencyCode.isEmpty() && !best.currencyCode.isEmpty()
                        && !reading.currencyCode.equals(best.currencyCode)) return true;
            }
            // A fully reconciled receipt can still have an uncertain name or
            // date. Ignore isolated low-confidence words in otherwise legible
            // item labels; the parser flags visibly damaged descriptions.
            if (best.merchantId.isEmpty()
                    && low(best.evidence.get(ReceiptExtraction.Field.MERCHANT), passes == 1 ? .83f : .66f)
                    || best.dateOccurrences.size() <= 1 && low(date, .60f)
                    || !best.totalCorroborated && low(best.evidence.get(ReceiptExtraction.Field.TOTAL), .56f)) return true;
            for (ReceiptItem item : best.items) {
                if (!item.reviewReason.isEmpty()) return true;
                if (!item.kind.affectsTotal() || item.evidence.isEmpty()) continue;
                ScanEvidence amount = item.evidence.get(item.evidence.size() - 1);
                if (!best.totalCorroborated && low(amount, .52f)) return true;
            }
            return false;
        }

        private void readUncertainRegions(RectF document, float scale) throws IOException {
            ReceiptExtraction best = best();
            if (best == null) return;
            if (uncertain(best, ReceiptExtraction.Field.MERCHANT) && canRead()) {
                RectF logo = sourceBounds(best.evidence.get(ReceiptExtraction.Field.MERCHANT));
                RectF header = subsection(document, 0, 0.24f);
                if (logo != null && logo.centerY() < header.bottom && logo.height() > 0) {
                    // A stand-alone logo benefits from a different scale than the thermal print.
                    RectF aroundLogo = new RectF(logo);
                    aroundLogo.inset(-logo.height() * 2.1f, -logo.height() * 1.4f);
                    if (aroundLogo.intersect(document)) header = aroundLogo;
                }
                read("Store header", header, null, Math.max(2.8f, scale * 1.15f), false, false);
            }
            best = best();
            if ((uncertain(best, ReceiptExtraction.Field.DATE)
                    || uncertain(best, ReceiptExtraction.Field.MERCHANT)) && canRead()) {
                read("Transaction footer", subsection(document, 0.62f, 1), null, scale, true, false);
            }
            best = best();
            if ((best.itemsNeedReview || uncertain(best, ReceiptExtraction.Field.TOTAL)) && canRead()) {
                RectF amountRegion = region(best.evidence.get(ReceiptExtraction.Field.TOTAL), document);
                read("Amount and payment", amountRegion == null ? subsection(document, 0.43f, 0.85f)
                        : amountRegion, null, scale * 1.15f, true, false);
            }
            int rows = 0;
            List<RectF> checked = new ArrayList<>();
            for (ReceiptItem item : best.items) {
                if (!canRead() || rows >= 3) break;
                if (item.reviewReason.isEmpty() && item.evidence.stream().noneMatch(LocalReceiptScanner::weak)) {
                    continue;
                }
                for (ScanEvidence source : item.evidence) {
                    RectF region = region(source, document);
                    if (region == null || checked.stream().anyMatch(prior -> prior.contains(region.centerX(),
                            region.centerY()))) continue;
                    read("Item rows", region, null, scale * 1.2f, true, false);
                    checked.add(region);
                    rows++;
                    break;
                }
            }
        }

        private RectF itemTable(RectF document) {
            ReceiptExtraction best = best();
            if (best == null || (!best.itemsNeedReview
                    && !best.issues.containsKey(ReceiptExtraction.Field.ITEMS))) return null;
            float line = Math.max(5, medianHeight(anchor));
            RectF printedTotal = sourceBounds(best.evidence.get(ReceiptExtraction.Field.TOTAL));
            float bottom = printedTotal == null ? document.top + document.height() * 0.62f
                    : printedTotal.bottom + line * 1.3f;
            float top = document.top + document.height() * 0.10f;
            RectF purchaseDate = sourceBounds(best.evidence.get(ReceiptExtraction.Field.DATE));
            if (purchaseDate != null && purchaseDate.bottom + line * 3 < bottom
                    && purchaseDate.bottom < document.top + document.height() * 0.36f) {
                top = Math.max(top, purchaseDate.bottom - line * 0.45f);
            }
            // A till column header or self-scan boundary is more reliable than fixed page fractions.
            for (ReceiptLayout.Row row : ReceiptLayout.rows(merged)) {
                if (!ITEM_BOUNDARY.matcher(ReceiptParser.key(row.text)).find()) continue;
                RectF bounds = sourceBounds(row.evidence(0, row.text.length()));
                if (bounds != null && bounds.bottom + line * 3 < bottom
                        && bounds.bottom < document.top + document.height() * 0.42f) {
                    top = Math.max(top, bounds.top - line);
                }
            }
            RectF crop = new RectF(document.left, top, document.right, bottom);
            return crop.height() > line * 2 && crop.height() < document.height() * 0.75f
                    && crop.intersect(document) ? crop : null;
        }

        private void readTiles(RectF bounds, float scale) throws IOException {
            // Three sections cover the page; their overlap keeps price/name rows away from seams.
            float tileHeight = bounds.height() * 0.40f;
            for (int i = 0; i < 3 && canRead(); i++) {
                float top = bounds.top + i * (bounds.height() - tileHeight) / 2;
                RectF tile = new RectF(bounds.left, top, bounds.right, top + tileHeight);
                read("Receipt section " + (i + 1), tile, null, scale, false, false);
            }
        }

        private void read(String name, RectF region, ReceiptImagePreparation.Paper warp, float scale,
                          boolean contrast, boolean whole) throws IOException {
            read(name, region, warp, scale, contrast, whole, 0);
        }

        private void read(String name, RectF region, ReceiptImagePreparation.Paper warp, float scale,
                          boolean contrast, boolean whole, double deskewAngle) throws IOException {
            checkCancelled(control);
            long begin = SystemClock.elapsedRealtime();
            float boundedScale = Math.min(scale, (float) Math.sqrt((MAX_PIXELS - pixels)
                    / ((double) region.width() * region.height())));
            ReceiptImagePreparation.Frame frame;
            try {
                double correction = Double.isFinite(deskewAngle) && Math.abs(deskewAngle) >= Math.toRadians(2.2)
                        ? deskewAngle : 0;
                frame = image.prepare(region, warp, boundedScale, contrast, correction);
            } catch (IOException error) {
                if (passes == 0) throw error;
                return;
            }
            int passId = ++passes;
            int width = frame.bitmap.getWidth(), height = frame.bitmap.getHeight();
            pixels += (long) width * height;
            if (passId == 1) {
                paper = detectPaper(frame);
            }
            Text result;
            try {
                result = recognize(frame.bitmap, control, start + RECOVERY_MILLIS);
            } catch (ScanTimeout error) {
                if (observations.isEmpty()) throw error;
                return;
            } catch (InterruptedIOException cancelled) {
                throw cancelled;
            } catch (IOException error) {
                if (observations.isEmpty()) throw error;
                return;
            }
            if (Double.isNaN(skew) && !result.getText().isEmpty()) {
                skew = measureSkew(result, frame.transform);
                if (paper != null && Math.abs(skew) < Math.toRadians(2)) {
                    double edge = paper.edgeSkew();
                    if (Math.abs(edge) >= Math.toRadians(3) && Math.abs(edge) <= Math.toRadians(12)) {
                        // Some small-print boxes are axis-aligned even on a tilted photo.
                        skew = edge;
                    }
                }
            }
            double geometrySkew = Double.isNaN(skew) ? 0 : skew;
            List<ReceiptLayout.Word> words = words(result, frame.transform, name, passId, geometrySkew);
            control.onPass(new PassReport(name, width, height, SystemClock.elapsedRealtime() - begin,
                    result.getText(), words));
            if (words.isEmpty()) return;
            if (anchor.isEmpty()) anchor = words;
            ReceiptExtraction wholeReading = null;
            if (whole) {
                ReceiptExtraction reading = ReceiptParser.parse(words, locale);
                wholeReading = reading;
                observations.add(reading);
                if (reading.totalMinor == null && observations.stream().noneMatch(r -> r.totalMinor != null)) {
                    paperwork = ReceiptDocument.isNonReceipt(reading.rawText);
                    if (paperwork) return;
                }
                if (!offeredReading && (reading.totalMinor != null || !reading.items.isEmpty()
                        || (!reading.merchant.isEmpty() && !reading.date.isEmpty()))) {
                    offeredReading = true;
                    control.onReadingReady(reading);
                }
            } else if (name.equals("Item table") || name.equals("Item table contrast")) {
                ReceiptExtraction base = best();
                ReceiptExtraction invoice = ReceiptInvoiceTable.withReading(base, words);
                if (invoice != base) observations.add(invoice);
            }
            if (!whole && (name.equals("Item table") || name.equals("Item table contrast") || name.equals("Item rows"))
                    && observations.stream().anyMatch(r -> !r.itemsNeedReview && r.items.stream()
                    .anyMatch(LocalReceiptScanner::hasUnreadArticleQuantity))) {
                ReceiptExtraction partial = ReceiptParser.parse(words, locale);
                // A region cannot establish a total. Its rows can only corroborate
                // quantities on a complete receipt with matching article and geometry.
                for (ReceiptItem item : partial.items) {
                    if (!item.sku.isEmpty() && item.quantity != null) croppedQuantities.add(item);
                }
            }
            if (merged.isEmpty()) {
                merged = words;
                mergedResult = wholeReading;
                return;
            }
            float[] corners = ReceiptImagePreparation.rectangle(region.left, region.top, region.right, region.bottom);
            deskew(corners, geometrySkew);
            RectF aligned = ReceiptImagePreparation.bounds(corners);
            List<ReceiptLayout.Word> combined = OcrRowMerge.combine(merged, words, aligned.top, aligned.bottom,
                    !whole || name.equals("Receipt crop"));
            ReceiptExtraction combinedResult = ReceiptParser.parse(combined, locale);
            // Keep the strongest coherent document as the next merge base. Separate full passes
            // can still expose disagreements even when a mixed reading reconciles.
            if (mergedResult == null) mergedResult = ReceiptParser.parse(merged, locale);
            if (ReceiptScanSelection.quality(combinedResult) >= ReceiptScanSelection.quality(mergedResult)) {
                merged = combined;
                mergedResult = combinedResult;
            } else if (whole) {
                ReceiptExtraction fullResult = observations.get(observations.size() - 1);
                if (ReceiptScanSelection.quality(fullResult) > ReceiptScanSelection.quality(mergedResult)) {
                    merged = words;
                    mergedResult = fullResult;
                }
            }
            observations.add(combinedResult);
        }

        private RectF receiptBounds() {
            if (paper != null) return new RectF(paper.bounds);
            if (anchor.isEmpty()) return image.full();
            RectF bounds = new RectF();
            for (ReceiptLayout.Word word : anchor) {
                if (word.text.length() < 2 || word.evidence == null) continue;
                float[] points = word.evidence.sourcePolygon();
                for (int i = 0; i < points.length; i += 2) {
                    points[i] *= image.width;
                    points[i + 1] *= image.height;
                }
                bounds.union(ReceiptImagePreparation.bounds(points));
            }
            if (bounds.isEmpty()) return image.full();
            float padding = Math.max(24, medianHeight(anchor) * 4.5f);
            bounds.inset(-padding, -padding);
            return bounds.intersect(image.full()) ? bounds : image.full();
        }

        private RectF region(ScanEvidence source, RectF document) {
            RectF bounds = sourceBounds(source);
            if (bounds == null) return null;
            float padding = Math.max(bounds.height() * 2.2f, medianHeight(anchor) * 2.5f);
            RectF row = new RectF(document.left, bounds.top - padding, document.right, bounds.bottom + padding);
            return row.intersect(document) ? row : null;
        }

        private RectF sourceBounds(ScanEvidence source) {
            float[] points = source == null ? null : source.polygon();
            if (points == null) return null;
            for (int i = 0; i < points.length; i += 2) {
                points[i] *= image.width;
                points[i + 1] *= image.height;
            }
            return ReceiptImagePreparation.bounds(points);
        }
    }

    private Text recognize(Bitmap bitmap, Control control, long deadline) throws IOException {
        Task<Text> task = null;
        try {
            checkCancelled(control);
            if (recognizer == null) {
                recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            }
            task = recognizer.process(InputImage.fromBitmap(bitmap, 0));
            CountDownLatch finished = new CountDownLatch(1);
            task.addOnCompleteListener(Runnable::run, ignored -> finished.countDown());
            while (true) {
                checkCancelled(control);
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0 || control.useCurrentReading()) throw new ScanTimeout();
                // A native OCR call cannot be cancelled. Keep checking until it returns or
                // detach the UI operation while the task still owns the bitmap.
                if (finished.await(Math.min(remaining, 100L), TimeUnit.MILLISECONDS)) {
                    if (task.isSuccessful()) return task.getResult();
                    throw new IOException("Could not read the receipt photo. Try scanning again or enter it manually.",
                            task.getException());
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Scanning was interrupted.");
        } finally {
            if (task == null || task.isComplete()) {
                bitmap.recycle();
            } else {
                pending = task;
                task.addOnCompleteListener(Runnable::run, ignored -> bitmap.recycle());
            }
        }
    }

    private static ReceiptImagePreparation.Paper detectPaper(ReceiptImagePreparation.Frame frame) {
        try {
            return ReceiptImagePreparation.detectPaper(frame);
        } catch (RuntimeException error) {
            frame.bitmap.recycle();
            throw error;
        }
    }

    private static void checkCancelled(Control control) throws InterruptedIOException {
        if (control.isCancelled() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Scanning was cancelled.");
        }
    }

    private static boolean uncertain(ReceiptExtraction receipt, ReceiptExtraction.Field field) {
        return receipt.issues.containsKey(field) || weak(receipt.evidence.get(field))
                || (field == ReceiptExtraction.Field.MERCHANT && receipt.merchant.isEmpty())
                || (field == ReceiptExtraction.Field.DATE && receipt.date.isEmpty())
                || (field == ReceiptExtraction.Field.TOTAL && receipt.totalMinor == null);
    }

    private static boolean weak(ScanEvidence source) {
        return low(source, .66f);
    }

    private static boolean hasUnreadArticleQuantity(ReceiptItem item) {
        return item.kind == ReceiptItem.Kind.PRODUCT && item.quantity == null
                && !item.sku.isEmpty() && item.evidence.size() >= 3;
    }

    private static boolean low(ScanEvidence source, float threshold) {
        return source != null && source.confidence != null && source.confidence < threshold;
    }

    private static RectF subsection(RectF source, float top, float bottom) {
        return new RectF(source.left, source.top + source.height() * top, source.right,
                source.top + source.height() * bottom);
    }

    private static float usefulScale(List<ReceiptLayout.Word> words, RectF region) {
        float height = medianHeight(words);
        return height > 0 ? Math.max(1, Math.min(3.6f, 26f / height))
                : Math.min(2.8f, Math.max(1.4f, 850f / region.width()));
    }

    private static float medianHeight(List<ReceiptLayout.Word> words) {
        List<Float> heights = new ArrayList<>();
        for (ReceiptLayout.Word word : words) if (word.text.length() > 1) heights.add(word.height);
        Collections.sort(heights);
        return heights.isEmpty() ? 0 : heights.get(heights.size() / 2);
    }

    private static double measureSkew(Text text, OcrEvidence.Transform transform) {
        List<Double> angles = new ArrayList<>();
        List<Double> baselines = new ArrayList<>();
        for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Point[] corners = line.getCornerPoints();
                if (corners == null || corners.length != 4 || line.getElements().size() < 2) continue;
                float[] points = {corners[0].x, corners[0].y, corners[1].x, corners[1].y};
                transform.map(points);
                double angle = Math.atan2(points[3] - points[1], points[2] - points[0]);
                if (Math.abs(angle) < Math.PI / 6) angles.add(angle);
                Text.Element first = line.getElements().get(0);
                Text.Element last = line.getElements().get(line.getElements().size() - 1);
                float[] a = polygon(first), b = polygon(last);
                if (a == null || b == null) continue;
                transform.map(a);
                transform.map(b);
                float ax = (a[4] + a[6]) / 2, ay = (a[5] + a[7]) / 2;
                float bx = (b[4] + b[6]) / 2, by = (b[5] + b[7]) / 2;
                float height = Math.max(ReceiptImagePreparation.bounds(a).height(),
                        ReceiptImagePreparation.bounds(b).height());
                if (bx - ax > height * 3) {
                    double baseline = Math.atan2(by - ay, bx - ax);
                    if (Math.abs(baseline) < Math.PI / 8) baselines.add(baseline);
                }
            }
        }
        if (baselines.size() >= 3) {
            Collections.sort(baselines);
            double middle = baselines.get(baselines.size() / 2);
            if (baselines.get(baselines.size() * 3 / 4) - baselines.get(baselines.size() / 4)
                    < Math.toRadians(4)) return middle;
        }
        Collections.sort(angles);
        return angles.isEmpty() ? 0 : angles.get(angles.size() / 2);
    }

    private static void deskew(float[] points, double angle) {
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        for (int i = 0; i < points.length; i += 2) {
            float x = points[i], y = points[i + 1];
            points[i] = x * cos + y * sin;
            points[i + 1] = y * cos - x * sin;
        }
    }

    private static List<ReceiptLayout.Word> words(Text text, OcrEvidence.Transform transform, String pass,
                                                  int passId, double skew) {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        int blockId = passId << 20, lineId = blockId, tokenId = blockId;
        for (Text.TextBlock block : text.getTextBlocks()) {
            blockId++;
            for (Text.Line line : block.getLines()) {
                lineId++;
                for (Text.Element element : line.getElements()) {
                    if (element.getText().trim().isEmpty()) continue;
                    float[] polygon = polygon(element);
                    if (polygon == null) continue;
                    float confidence = element.getConfidence();
                    if (!Float.isFinite(confidence) || confidence <= 0) confidence = Float.NaN;
                    OcrEvidence evidence = new OcrEvidence(element.getText(), pass, passId, blockId, lineId,
                            ++tokenId, confidence, polygon, transform);
                    float[] points = polygon.clone();
                    transform.map(points);
                    deskew(points, skew);
                    RectF bounds = ReceiptImagePreparation.bounds(points);
                    words.add(new ReceiptLayout.Word(element.getText(), bounds.left, bounds.top,
                            bounds.right, bounds.bottom, evidence));
                }
            }
        }
        return words;
    }

    private static float[] polygon(Text.Element element) {
        Point[] corners = element.getCornerPoints();
        if (corners != null && corners.length == 4) {
            float[] points = new float[8];
            for (int i = 0; i < corners.length; i++) {
                points[2 * i] = corners[i].x;
                points[2 * i + 1] = corners[i].y;
            }
            return points;
        }
        Rect bounds = element.getBoundingBox();
        return bounds == null ? null : ReceiptImagePreparation.rectangle(bounds.left, bounds.top,
                bounds.right, bounds.bottom);
    }

    @Override
    public void close() {
        TextRecognizer client = recognizer;
        recognizer = null;
        if (client == null) return;
        if (pending == null || pending.isComplete()) client.close();
        else pending.addOnCompleteListener(Runnable::run, ignored -> client.close());
    }

    private static final class ScanTimeout extends IOException {
        ScanTimeout() { super("Scanning took too long. Try a closer photo or enter the receipt manually."); }
    }
}

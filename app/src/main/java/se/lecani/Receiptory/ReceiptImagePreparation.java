package se.lecani.Receiptory;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;

import androidx.exifinterface.media.ExifInterface;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Prepares bounded OCR inputs and keeps the inverse map to the upright source photo. */
final class ReceiptImagePreparation implements AutoCloseable {
    final int width;
    final int height;
    final int pixelLimit;
    private final int rawWidth;
    private final int rawHeight;
    private final File photo;
    private final Matrix rawToUpright = new Matrix();
    private final Matrix uprightToRaw = new Matrix();
    private BitmapRegionDecoder decoder;
    private boolean triedRegionDecoder;

    ReceiptImagePreparation(File photo) throws IOException {
        this.photo = photo;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(photo.getAbsolutePath(), options);
        rawWidth = options.outWidth;
        rawHeight = options.outHeight;
        if (rawWidth <= 0 || rawHeight <= 0) {
            throw new IOException("The receipt photo could not be opened.");
        }
        ExifInterface exif = new ExifInterface(photo);
        if (exif.isFlipped()) {
            rawToUpright.setScale(-1, 1);
            rawToUpright.postTranslate(rawWidth, 0);
        }
        rawToUpright.postRotate(exif.getRotationDegrees());
        RectF upright = new RectF(0, 0, rawWidth, rawHeight);
        rawToUpright.mapRect(upright);
        rawToUpright.postTranslate(-upright.left, -upright.top);
        rawToUpright.invert(uprightToRaw);
        width = Math.round(upright.width());
        height = Math.round(upright.height());
        // A plain read usually needs one 4-byte-per-pixel bitmap. A transform or
        // contrast read also needs scratch space, so cap those passes separately.
        int divisor = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ? 22 : 12;
        pixelLimit = (int) Math.min(3_400_000L, Runtime.getRuntime().maxMemory() / divisor);
    }

    RectF full() {
        return new RectF(0, 0, width, height);
    }

    /** A padded original region, or a paper quadrilateral, redecoded at useful resolution. */
    Frame prepare(RectF region, Paper paper, float scale, boolean contrast) throws IOException {
        return prepare(region, paper, scale, contrast, 0);
    }

    Frame prepare(RectF region, Paper paper, float scale, boolean contrast, double skew) throws IOException {
        RectF uprightRegion = new RectF(region);
        if (!uprightRegion.intersect(full()) || uprightRegion.width() < 2 || uprightRegion.height() < 2) {
            throw new IOException("The receipt photo region could not be opened.");
        }
        boolean rectify = paper != null && uprightRegion.contains(paper.bounds);
        Matrix uprightToView = new Matrix();
        RectF rotated = new RectF(uprightRegion);
        if (!rectify && Math.abs(skew) > 0.001) {
            uprightToView.setRotate((float) -Math.toDegrees(skew), uprightRegion.centerX(), uprightRegion.centerY());
            uprightToView.mapRect(rotated);
        }
        float inputWidth = rectify ? paper.width : rotated.width();
        float inputHeight = rectify ? paper.height : rotated.height();
        int limit = contrast ? Math.min(pixelLimit, (int) (Runtime.getRuntime().maxMemory() / 30L)) : pixelLimit;
        float workingScale = Math.min(scale, Math.min(4600f / Math.max(inputWidth, inputHeight),
                (float) Math.sqrt(limit / ((double) inputWidth * inputHeight))));
        int outputWidth = Math.max(2, (int) (inputWidth * workingScale));
        int outputHeight = Math.max(2, (int) (inputHeight * workingScale));

        if (!rectify || !uprightToView.setPolyToPoly(paper.corners, 0,
                rectangle(0, 0, outputWidth, outputHeight), 0, 4)) {
            outputWidth = Math.max(2, (int) (rotated.width() * workingScale));
            outputHeight = Math.max(2, (int) (rotated.height() * workingScale));
            uprightToView.postTranslate(-rotated.left, -rotated.top);
            uprightToView.postScale(outputWidth / rotated.width(), outputHeight / rotated.height());
        }

        RectF rawRegion = new RectF(uprightRegion);
        uprightToRaw.mapRect(rawRegion);
        Rect bounds = new Rect(Math.max(0, (int) Math.floor(rawRegion.left)),
                Math.max(0, (int) Math.floor(rawRegion.top)),
                Math.min(rawWidth, (int) Math.ceil(rawRegion.right)),
                Math.min(rawHeight, (int) Math.ceil(rawRegion.bottom)));
        BitmapFactory.Options decode = new BitmapFactory.Options();
        decode.inPreferredConfig = Bitmap.Config.ARGB_8888;
        decode.inSampleSize = sampleSize(bounds.width(), bounds.height(), workingScale, limit);
        Bitmap original = decodeRegion(bounds, decode);
        if (original == null) {
            // Some image formats can be displayed but do not support region decoding.
            bounds.set(0, 0, rawWidth, rawHeight);
            decode.inSampleSize = sampleSize(rawWidth, rawHeight, Math.min(workingScale, 1), limit);
            original = BitmapFactory.decodeFile(photo.getAbsolutePath(), decode);
        }
        if (original == null) throw new IOException("The receipt photo could not be opened.");

        Matrix decodedToView = new Matrix();
        decodedToView.setScale(bounds.width() / (float) original.getWidth(),
                bounds.height() / (float) original.getHeight());
        decodedToView.postTranslate(bounds.left, bounds.top);
        decodedToView.postConcat(rawToUpright);
        decodedToView.postConcat(uprightToView);

        Bitmap result = original;
        try {
            if (!decodedToView.isIdentity() || original.getWidth() != outputWidth
                    || original.getHeight() != outputHeight || (contrast && !original.isMutable())) {
                result = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(result);
                canvas.drawColor(0xffffffff);
                canvas.drawBitmap(original, decodedToView, new Paint(Paint.FILTER_BITMAP_FLAG));
            }
            if (contrast) normalizeLighting(result);
            Matrix inverse = new Matrix();
            if (!uprightToView.invert(inverse)) throw new IOException("The receipt crop could not be mapped.");
            float[] transform = new float[9];
            inverse.getValues(transform);
            return new Frame(result, new OcrEvidence.Transform(transform, width, height));
        } catch (RuntimeException | IOException failure) {
            if (result != original) result.recycle();
            original.recycle();
            throw failure;
        } finally {
            if (result != original && !original.isRecycled()) original.recycle();
        }
    }

    @SuppressWarnings("deprecation") // The stream overload supports the app's minimum API.
    private Bitmap decodeRegion(Rect region, BitmapFactory.Options options) {
        if (!triedRegionDecoder) {
            triedRegionDecoder = true;
            try {
                decoder = BitmapRegionDecoder.newInstance(photo.getAbsolutePath(), false);
            } catch (IOException | IllegalArgumentException ignored) {
                return null;
            }
        }
        if (decoder == null) return null;
        try {
            return decoder.decodeRegion(region, options);
        } catch (IllegalArgumentException unsupportedRegion) {
            return null;
        }
    }

    private int sampleSize(int width, int height, float scale, int limit) {
        int sample = 1;
        while (((long) (width / sample) * (height / sample) > limit * 2L)
                || Math.max(width, height) / sample > 6500 || scale <= 0.5f / sample) {
            sample *= 2;
        }
        return sample;
    }

    @Override @SuppressWarnings("deprecation")
    public void close() {
        if (decoder != null) decoder.recycle();
    }

    /**
     * Look for an isolated, roughly straight band of neutral paper. This intentionally rejects
     * unclear edges (e.g. white paper on a white table) and never replaces the full-photo pass.
     */
    static Paper detectPaper(Frame preview) {
        Bitmap image = preview.bitmap;
        int w = Math.max(1, Math.round(image.getWidth() * Math.min(1, 200f / image.getWidth())));
        int h = Math.max(1, Math.round(image.getHeight() * Math.min(1, 260f / image.getHeight())));
        if (w < 20 || h < 30) return null;
        Bitmap sample = Bitmap.createScaledBitmap(image, w, h, true);
        int[] pixels = new int[w * h];
        try {
            sample.getPixels(pixels, 0, w, 0, 0, w, h);
        } finally {
            if (sample != image) sample.recycle();
        }
        List<int[]> bands = new ArrayList<>();
        int previousCenter = w / 2;
        for (int y = 0; y < h; y++) {
            int start = -1, last = -1, bestScore = 0, left = -1, right = -1;
            for (int x = 0; x <= w; x++) {
                boolean neutral = false;
                if (x < w) {
                    int pixel = pixels[y * w + x];
                    int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
                    neutral = Math.min(r, Math.min(g, b)) >= 105
                            && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 35;
                }
                if (neutral) {
                    if (start < 0) start = x;
                    last = x;
                } else if (start >= 0 && (x - last > 3 || x == w)) {
                    int span = last + 1 - start;
                    int center = (last + start) / 2;
                    int score = span * 3 - 2 * Math.abs(center - previousCenter);
                    if (span >= w / 8 && span < w * 0.91f && score > bestScore
                            && start > 0 && last < w - 1) {
                        left = start;
                        right = last + 1;
                        bestScore = score;
                    }
                    start = -1;
                }
            }
            if (left >= 0) {
                bands.add(new int[]{y, left, right});
                previousCenter = (left + right) / 2;
            }
        }
        if (bands.size() < h * 0.37f) return null;
        int[] starts = bands.stream().mapToInt(b -> b[1]).sorted().toArray();
        int[] ends = bands.stream().mapToInt(b -> b[2]).sorted().toArray();
        int centerLeft = starts[starts.length / 2], centerRight = ends[ends.length / 2];
        int span = centerRight - centerLeft;
        if (span < w / 8) return null;
        bands.removeIf(b -> Math.abs(b[1] - centerLeft) > span * 0.23f
                || Math.abs(b[2] - centerRight) > span * 0.23f);
        if (bands.size() < h * 0.33f) return null;
        int top = bands.get(0)[0], bottom = bands.get(bands.size() - 1)[0] + 1;
        if (bands.size() < (bottom - top) * 0.72f || (bottom - top) < h * 0.4f) return null;
        int bandSize = Math.max(3, bands.size() / 5);
        float[] upper = medianBand(bands.subList(0, bandSize));
        float[] lower = medianBand(bands.subList(bands.size() - bandSize, bands.size()));
        float padX = Math.max(3, span * 0.045f), padY = Math.max(3, (bottom - top) * 0.035f);
        float y0 = Math.max(0, top - padY), y1 = Math.min(h, bottom + padY);
        float lt = Math.max(0, interpolate(upper, lower, 1, y0) - padX);
        float lb = Math.max(0, interpolate(upper, lower, 1, y1) - padX);
        float rt = Math.min(w, interpolate(upper, lower, 2, y0) + padX);
        float rb = Math.min(w, interpolate(upper, lower, 2, y1) + padX);
        if (Math.min(rt - lt, rb - lb) < span * 0.70f) return null;
        float sx = image.getWidth() / (float) w, sy = image.getHeight() / (float) h;
        float[] corners = {lt * sx, y0 * sy, rt * sx, y0 * sy, rb * sx, y1 * sy, lb * sx, y1 * sy};
        preview.transform.map(corners);
        return new Paper(corners);
    }

    private static float[] medianBand(List<int[]> rows) {
        float[] result = new float[3];
        for (int j = 0; j < 3; j++) {
            int[] values = new int[rows.size()];
            for (int i = 0; i < values.length; i++) values[i] = rows.get(i)[j];
            Arrays.sort(values);
            result[j] = values[values.length / 2];
        }
        return result;
    }

    private static float interpolate(float[] a, float[] b, int column, float y) {
        return a[column] + (b[column] - a[column]) * (y - a[0]) / Math.max(1, b[0] - a[0]);
    }

    static float[] rectangle(float left, float top, float right, float bottom) {
        return new float[]{left, top, right, top, right, bottom, left, bottom};
    }

    static RectF bounds(float[] points) {
        RectF bounds = new RectF(points[0], points[1], points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) {
            bounds.left = Math.min(bounds.left, points[i]);
            bounds.top = Math.min(bounds.top, points[i + 1]);
            bounds.right = Math.max(bounds.right, points[i]);
            bounds.bottom = Math.max(bounds.bottom, points[i + 1]);
        }
        return bounds;
    }

    private static void normalizeLighting(Bitmap bitmap) {
        int width = bitmap.getWidth(), height = bitmap.getHeight(), stride = width + 1;
        int[] pixels = new int[width * height];
        int[] integral = new int[stride * (height + 1)];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int y = 0; y < height; y++) {
            int sum = 0;
            for (int x = 0; x < width; x++) {
                int pixel = pixels[y * width + x];
                int gray = (77 * ((pixel >> 16) & 255) + 150 * ((pixel >> 8) & 255)
                        + 29 * (pixel & 255)) >> 8;
                pixels[y * width + x] = gray;
                sum += gray;
                integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + sum;
            }
        }
        int radius = Math.max(24, Math.min(64, width / 20));
        for (int y = 0; y < height; y++) {
            int top = Math.max(0, y - radius), bottom = Math.min(height, y + radius + 1);
            for (int x = 0; x < width; x++) {
                int left = Math.max(0, x - radius), right = Math.min(width, x + radius + 1);
                int sum = integral[bottom * stride + right] - integral[top * stride + right]
                        - integral[bottom * stride + left] + integral[top * stride + left];
                int mean = sum / ((bottom - top) * (right - left));
                int value = Math.max(0, Math.min(255, 235 + (pixels[y * width + x] - mean) * 3));
                pixels[y * width + x] = 0xff000000 | value << 16 | value << 8 | value;
            }
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
    }

    static final class Frame {
        final Bitmap bitmap;
        final OcrEvidence.Transform transform;

        Frame(Bitmap bitmap, OcrEvidence.Transform transform) {
            this.bitmap = bitmap;
            this.transform = transform;
        }
    }

    static final class Paper {
        final float[] corners;
        final RectF bounds;
        final float width;
        final float height;

        Paper(float[] corners) {
            this.corners = corners;
            bounds = bounds(corners);
            width = ((corners[2] - corners[0]) + (corners[4] - corners[6])) / 2;
            height = corners[5] - corners[1];
        }

        double edgeSkew() {
            double left = Math.atan2(corners[0] - corners[6], height);
            double right = Math.atan2(corners[2] - corners[4], height);
            return Math.abs(left - right) <= Math.toRadians(2.2) ? (left + right) / 2 : 0;
        }
    }
}

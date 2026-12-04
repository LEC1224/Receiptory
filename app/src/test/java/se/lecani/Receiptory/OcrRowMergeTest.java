package se.lecani.Receiptory;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class OcrRowMergeTest {
    @Test public void overlappingSectionsDoNotDuplicateRepeatedPurchases() {
        List<ReceiptLayout.Word> before = Arrays.asList(
                word("Tea", 10, 10, 30, .8f), word("10.00", 100, 10, 128, .9f),
                word("Tea", 10, 30, 30, .8f), word("10.00", 100, 30, 128, .9f));
        List<ReceiptLayout.Word> secondSection = Arrays.asList(
                word("Tea", 10, 31, 31, .9f), word("10.00", 100, 31, 128, .9f),
                word("Cake", 10, 51, 38, .9f), word("12.50", 100, 51, 128, .9f));
        assertEquals(Arrays.asList("Tea  10.00", "Tea  10.00", "Cake  12.50"),
                lines(OcrRowMerge.combine(before, secondSection, 24, 68, true)));
    }

    @Test public void targetedReadDoesNotDropOrStitchAmounts() {
        List<ReceiptLayout.Word> before = Arrays.asList(
                word("CR?ME", 10, 20, 55, .6f), word("17.95", 100, 20, 130, .9f));
        List<ReceiptLayout.Word> descriptionOnly = Arrays.asList(word("CRÈME", 10, 20, 55, .97f));
        assertEquals(Arrays.asList("CR?ME  17.95"),
                lines(OcrRowMerge.combine(before, descriptionOnly, 8, 50, true)));
        List<ReceiptLayout.Word> wholeRow = Arrays.asList(
                word("CRÈME", 10, 20, 55, .97f), word("17.95", 100, 20, 130, .94f));
        assertEquals(Arrays.asList("CRÈME  17.95"),
                lines(OcrRowMerge.combine(before, wholeRow, 8, 50, true)));
    }

    @Test public void cropCoordinatesRetainOriginalPhotoLocation() {
        OcrEvidence.Transform transform = new OcrEvidence.Transform(
                new float[]{.5f, 0, 80, 0, .5f, 300, 0, 0, 1}, 400, 800);
        float[] raw = {0, 0, 160, 0, 160, 80, 0, 80};
        OcrEvidence word = new OcrEvidence("Label", "Item rows", 2, 3, 4, 5, .8f, raw, transform);
        raw[0] = 999;
        assertArrayEquals(new float[]{.2f, .375f, .4f, .375f, .4f, .425f, .2f, .425f},
                word.sourcePolygon(), .0001f);
    }

    private static ReceiptLayout.Word word(String text, int x, int y, int right, float confidence) {
        float[] points = {x, y, right, y, right, y + 10, x, y + 10};
        OcrEvidence.Transform identity = new OcrEvidence.Transform(
                new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, 150, 100);
        return new ReceiptLayout.Word(text, x, y, right, y + 10,
                new OcrEvidence(text, "test", 1, y, y, x, confidence, points, identity));
    }

    private static List<String> lines(List<ReceiptLayout.Word> words) {
        return ReceiptLayout.rows(words).stream().map(row -> row.text).collect(Collectors.toList());
    }
}

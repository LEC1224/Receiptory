package se.lecani.Receiptory;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Optional, held-out text/geometry benchmark. This is deliberately not a photo OCR test. */
public class ReceiptLayoutCorpusTest {
    @Test public void scoreIndependentLayouts() throws Exception {
        String file = System.getenv("RECEIPTORY_LAYOUT_CORPUS");
        assumeTrue("Set RECEIPTORY_LAYOUT_CORPUS to the prepared TSV", file != null && !file.isEmpty());
        List<String> input = new ArrayList<>(Files.readAllLines(Paths.get(file), StandardCharsets.UTF_8));
        boolean details = "true".equals(System.getenv("RECEIPTORY_CORPUS_DETAILS"));
        input.add("D");
        String[] expected = null;
        List<ReceiptLayout.Word> words = new ArrayList<>();
        int count = 0, merchants = 0, dates = 0, totals = 0, all = 0, review = 0, wrongAccepted = 0;
        for (String line : input) {
            String[] fields = line.split("\t", 6);
            if ("W".equals(fields[0])) {
                words.add(new ReceiptLayout.Word(fields[5], Float.parseFloat(fields[1]),
                        Float.parseFloat(fields[2]), Float.parseFloat(fields[3]), Float.parseFloat(fields[4])));
                continue;
            }
            if (!"D".equals(fields[0])) throw new IllegalArgumentException("Invalid corpus record");
            if (expected != null) {
                ReceiptExtraction result = ReceiptParser.parse(words, Locale.forLanguageTag("en-MY"));
                boolean merchant = normalized(expected[2]).equals(normalized(result.merchant));
                boolean date = expected[3].equals(result.date);
                boolean total = result.total != null && Long.parseLong(expected[4]) == Math.round(result.total * 100);
                boolean valid = merchant && date && total;
                boolean flagged = !ReceiptScanSelection.complete(result);
                count++;
                if (merchant) merchants++;
                if (date) dates++;
                if (total) totals++;
                if (valid) all++;
                if (flagged) review++;
                if (!valid && !flagged) wrongAccepted++;
                if (details) {
                    System.out.printf(Locale.ROOT, "SROIE %s merchant=%s date=%s total=%s review=%s%n",
                            expected[1], merchant, date, total, flagged);
                }
            }
            expected = fields.length > 1 ? fields : null;
            words = new ArrayList<>();
        }
        assertTrue("Corpus was empty", count > 0);
        System.out.printf(Locale.ROOT,
                "SROIE text/geometry: n=%d merchant=%d date=%d total=%d all=%d review=%d wrongAccepted=%d%n",
                count, merchants, dates, totals, all, review, wrongAccepted);
    }

    private static String normalized(String value) {
        return ReceiptParser.key(value).replaceAll("[^\\p{L}\\p{N}]", "");
    }
}

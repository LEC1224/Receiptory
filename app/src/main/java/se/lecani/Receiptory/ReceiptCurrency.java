package se.lecani.Receiptory;

import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Currency belongs to the document. The phone locale is only a display fallback. */
final class ReceiptCurrency {
    private static final Pattern EXPLICIT = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])(" + ReceiptMoney.ISO_CURRENCIES
            + "|RM|Rp\\.?)(?![\\p{L}])|[€£]");
    private static final Pattern NORWAY = Pattern.compile("\\b(?:foretaksregisteret|mva|a betale)\\b");
    private static final Pattern SWEDEN = Pattern.compile("\\b(?:moms|kassakvitto|att betala|org[. ]*nr)\\b");
    private static final Pattern DENMARK = Pattern.compile("\\b(?:cvr|til betaling)\\b");
    private static final Pattern INDONESIA = Pattern.compile("(?m)^(?:tunai|uang tunai|kembalian|jumlah bayar|total bayar)\\b");
    private static final Pattern RUPIAH_HINT = Pattern.compile("\\b(?:rp\\.? *[+-]?\\d|idr\\b)");

    private ReceiptCurrency() {}

    static boolean rupiahFormat(List<ReceiptLayout.Row> rows, String document, Locale locale) {
        boolean indonesianText = INDONESIA.matcher(document).find();
        boolean localLocale = "id".equals(locale.getLanguage()) || "in".equals(locale.getLanguage());
        if (!indonesianText && !localLocale && !RUPIAH_HINT.matcher(document).find()) return false;
        if (SWEDEN.matcher(document).find() || NORWAY.matcher(document).find() || DENMARK.matcher(document).find()) return false;
        boolean printed = false, localAmount = false, fractional = false;
        for (ReceiptLayout.Row row : rows) {
            ReceiptMoney.Amount amount = ReceiptMoney.rupiahAtEnd(row.text);
            ReceiptMoney.Amount fallback = amount == null ? ReceiptMoney.atEnd(row.text) : amount;
            if (fallback == null) continue;
            String label = row.text.substring(0, fallback.start);
            if (!ReceiptTotals.isTotalLabel(label, true) && !ReceiptTotals.isTenderLabel(label, true)) continue;
            Matcher other = EXPLICIT.matcher(row.text);
            while (other.find()) if (!code(other.group()).equals("IDR")) return false;
            printed |= ReceiptMoney.printedRupiah(row.text);
            localAmount |= amount != null && amount.minor >= 100_000;
            fractional |= amount == null && fallback.minor % 100 != 0;
        }
        return printed || indonesianText || localLocale && localAmount && !fractional;
    }

    static Result detect(List<ReceiptLayout.Row> rows, String document, ReceiptTotals.Result total, boolean rupiah) {
        if (total.minor == null) return new Result("", null, "");
        String fallback = "";
        ScanEvidence source = null;
        boolean conflict = false;
        for (int i = 0; i < rows.size(); i++) {
            ReceiptLayout.Row row = rows.get(i);
            Matcher match = EXPLICIT.matcher(row.text);
            if (!match.find()) continue;
            ReceiptMoney.Amount amount = rupiah ? ReceiptMoney.rupiahAtEnd(row.text) : ReceiptMoney.atEnd(row.text);
            boolean primary = i == total.index;
            if (!primary && i == total.index + 1 && total.evidence != null && amount != null
                    && amount.start == 0 && total.evidence.text.equals(row.text.substring(0, amount.end))) primary = true;
            if (!primary && (amount == null || (!ReceiptTotals.isTenderLabel(row.text.substring(0, amount.start), rupiah)
                    && !ReceiptTotals.isTotalLabel(row.text.substring(0, amount.start), rupiah)))) continue;
            String rowCode = "";
            ScanEvidence rowSource = null;
            do {
                String code = code(match.group());
                if (code.equals("IDR") && !ReceiptMoney.printedRupiah(row.text)) continue;
                if (!rowCode.isEmpty() && !rowCode.equals(code)) {
                    if (primary) return new Result("", rowSource, "Check which currency was charged.");
                    conflict = true;
                }
                rowCode = code;
                rowSource = row.evidence(match.start(), match.end());
            } while (match.find());
            if (rowCode.isEmpty()) continue;
            if (primary) return new Result(rowCode, rowSource, "");
            if (!fallback.isEmpty() && !fallback.equals(rowCode)) conflict = true;
            fallback = rowCode;
            source = rowSource;
        }
        if (conflict) return new Result("", source, "Check which currency was charged.");
        if (!fallback.isEmpty()) return new Result(fallback, source, "");
        if (rupiah && INDONESIA.matcher(document).find()) return new Result("IDR", null, "");
        if (rupiah) return new Result("", null, "Confirm the currency for these whole amounts.");
        // Plain 'kr' and an unmarked amount are ambiguous without local printed context.
        boolean norway = NORWAY.matcher(document).find(), sweden = SWEDEN.matcher(document).find();
        boolean denmark = DENMARK.matcher(document).find();
        String country = norway && !sweden && !denmark ? "NOK" : sweden && !norway && !denmark ? "SEK"
                : denmark && !norway ? "DKK" : "";
        return new Result(country, null, "");
    }

    static String validCode(String input) {
        if (input == null || input.trim().isEmpty()) return "";
        try {
            return Currency.getInstance(input.trim().toUpperCase(Locale.ROOT)).getCurrencyCode();
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    static String effective(String code, String fallback) {
        return code.isEmpty() ? fallback : code;
    }

    private static String code(String printed) {
        if (printed.equals("€")) return "EUR";
        if (printed.equals("£")) return "GBP";
        if (printed.equalsIgnoreCase("RM")) return "MYR";
        if (printed.equalsIgnoreCase("RP") || printed.equalsIgnoreCase("RP.")) return "IDR";
        return printed.toUpperCase(Locale.ROOT);
    }

    static final class Result {
        final String code;
        final ScanEvidence evidence;
        final String issue;

        Result(String code, ScanEvidence evidence, String issue) {
            this.code = code;
            this.evidence = evidence;
            this.issue = issue;
        }
    }
}

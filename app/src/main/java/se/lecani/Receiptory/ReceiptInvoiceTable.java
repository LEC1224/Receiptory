package se.lecani.Receiptory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recover tilted invoice tables only when their separate subtotal, tax and gross all agree. */
final class ReceiptInvoiceTable {
    private static final Pattern DOCUMENT = Pattern.compile(
            "\\b(?:kontantfaktura|faktura(?:nr|nummer)?|invoice)\\b");
    private static final Pattern QUANTITY = Pattern.compile("\\d{1,5}(?:[.,]\\d{1,3})?");
    private static final Pattern RATE = Pattern.compile(
            "^(\\d{1,2}(?:[.,]\\d{1,2})?) *% *(?:moms|vat|tax)(?:\\b|$)");
    private static final Pattern NET = Pattern.compile(
            "^(?:net total|sub ?total|nettosumma|(?:total(?:t)?|summa)(?:[, ]+(?:sek|eur|usd|gbp)| +exkl(?:usive)? moms)?) *[:.,]?$");
    private static final Pattern GROSS = Pattern.compile(
            "^(?:total(?:t)? +inkl(?:usive)?[. ]+moms\\b|total +incl(?:usive(?: of)?)?[. ]+(?:vat|tax)\\b|"
                    + "grand total\\b|amount due\\b|att betala\\b)");
    private static final Pattern SECTION_TOTAL = Pattern.compile("^delsumma\\b");
    private static final Pattern SECTION_GROSS = Pattern.compile(
            "\\b(?:inkl|incl|inklusive|including)\\b|\\b(?:moms|vat|tax)\\b");
    private static final Pattern DECIMAL_MISSING = Pattern.compile("[0-9]{3,8}(?: [0-9]{2})?");
    private static final Pattern PRICE_PUNCTUATION = Pattern.compile("[.,]+$");
    private static final Pattern PRICE_DECIMAL = Pattern.compile(".*[.,][ ]*[0-9]{2}$");
    private static final Pattern SECTION_HEADING = Pattern.compile("^(?:jobb|job|section) +\\d{1,3}$");
    private static final Pattern NAME = Pattern.compile("\\p{L}");

    private ReceiptInvoiceTable() {}

    static boolean identifiesInvoice(String document) {
        return DOCUMENT.matcher(document).find();
    }

    static ReceiptExtraction withReading(ReceiptExtraction base, List<ReceiptLayout.Word> words) {
        if (base == null || base.cardSlip || !base.itemsNeedReview || base.totalMinor == null
                || base.issues.containsKey(ReceiptExtraction.Field.TOTAL)
                || base.issues.containsKey(ReceiptExtraction.Field.CURRENCY)) return base;
        Result table = recover(words, ReceiptParser.key(base.rawText), base.totalMinor);
        if (table == null) return base;
        Map<ReceiptExtraction.Field, ScanEvidence> sources = new EnumMap<>(ReceiptExtraction.Field.class);
        sources.putAll(base.evidence);
        Map<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);
        issues.putAll(base.issues);
        sources.put(ReceiptExtraction.Field.TOTAL, table.evidence);
        ReceiptScanSelection.refreshItemReview(table.items, sources, issues);
        return new ReceiptExtraction(base.merchant, base.date, base.totalMinor,
                base.rawText + "\n\nAdditional reading:\n" + table.raw, table.items, false, base.merchantId, base.branch,
                sources, issues, true, false, base.dateOccurrences, base.currencyCode);
    }

    static Result recover(List<ReceiptLayout.Word> words, String document, Long existingTotal) {
        if (words.size() > 1000 || !identifiesInvoice(document)) return null;
        List<Header> headers = new ArrayList<>();
        for (ReceiptLayout.Word description : words) {
            if (!oneOf(key(description.text), "beskrivning", "description")) continue;
            ReceiptLayout.Word count = headerWord(words, description, description.left, "antal", "quantity", "qty");
            if (count == null) continue;
            ReceiptLayout.Word price = headerWord(words, description, count.right, "pris", "price", "unit price");
            if (price == null) continue;
            ReceiptLayout.Word amount = headerWord(words, description, price.right, "belopp", "amount", "belogp");
            if (amount == null) continue;
            Header header = new Header(description, count, price, amount);
            if (!(header.quantity > header.left && header.price > header.quantity && header.amount > header.price)
                    || Math.abs(header.slope) > .15f
                    || Math.abs(header.aligned(count) - description.y) > header.height * .55f
                    || Math.abs(header.aligned(price) - description.y) > header.height * .55f) continue;
            headers.add(header);
            if (headers.size() > 1) return null; // Never guess across pages or repeated tables.
        }
        if (headers.isEmpty()) return null;
        return recover(words, headers.get(0), existingTotal);
    }

    private static Result recover(List<ReceiptLayout.Word> words, Header header, Long existingTotal) {
        List<ReceiptLayout.Word> aligned = new ArrayList<>();
        for (ReceiptLayout.Word word : words) {
            float y = header.aligned(word);
            if (y <= header.y + header.height * .75f || center(word) < header.left
                    || center(word) > header.right) continue;
            aligned.add(new ReceiptLayout.Word(word.text, word.left, y - word.height / 2,
                    word.right, y + word.height / 2, word.evidence));
        }
        List<ReceiptLayout.Row> rows = ReceiptLayout.rows(aligned);
        List<ReceiptItem> items = new ArrayList<>();
        StringBuilder raw = new StringBuilder();
        Charge net = null, tax = null, gross = null;
        ScanEvidence taxLabel = null;
        BigDecimal taxRate = null;
        long sum = 0, section = 0;
        int sectionRows = 0, repaired = 0;
        boolean summary = false;
        for (ReceiptLayout.Row row : rows) {
            if (raw.length() > 0) raw.append('\n');
            raw.append(row.text);
            ReceiptLayout.Row label = row.between(header.left, header.amount);
            ReceiptLayout.Row description = row.between(header.left, header.quantity);
            ReceiptLayout.Row amount = row.between(header.amount, header.right);
            if (label == null) continue;
            String labelKey = key(label.text);
            if (GROSS.matcher(labelKey).find()) {
                gross = charge(amount);
                break;
            }
            Matcher rate = RATE.matcher(labelKey);
            if (rate.find()) {
                if (tax != null) return null;
                tax = charge(amount);
                taxRate = number(rate.group(1));
                if (tax == null || taxRate.signum() <= 0 || taxRate.compareTo(BigDecimal.valueOf(100)) > 0) return null;
                ReceiptLayout.Row taxCaption = row.between(header.left, header.price);
                taxLabel = (taxCaption == null ? label : taxCaption).evidence();
                summary = true;
                continue;
            }
            if (SECTION_TOTAL.matcher(labelKey).find() && !SECTION_GROSS.matcher(labelKey).find()
                    && sectionRows >= 2 && !summary) {
                Charge stated = charge(amount);
                if (stated != null && stated.minor == section) {
                    // A section subtotal is not a charge or the net for the whole document.
                    sectionRows = 0;
                    section = 0;
                    continue;
                }
                return null;
            }
            if (NET.matcher(labelKey).matches()) {
                if (net != null) return null;
                net = charge(amount);
                if (net == null) return null;
                summary = true;
                continue;
            }
            if (description == null || summary || !NAME.matcher(description.text).find()
                    || SECTION_HEADING.matcher(key(description.text)).matches() || amount == null) continue;
            if (items.size() >= 100) return null;
            ReceiptLayout.Row count = row.between(header.quantity, header.price);
            ReceiptLayout.Row unitPrice = row.between(header.price, header.amount);
            BigDecimal quantity = quantity(count);
            Charge unit = charge(unitPrice), line = charge(amount);
            if (quantity != null && unit == null && line == null) unit = missingDecimal(unitPrice);
            if (line == null && quantity != null && unit != null) {
                Charge repairedLine = missingDecimal(amount);
                if (repairedLine != null && multiplies(quantity, unit, repairedLine)) {
                    line = repairedLine;
                    if (++repaired > 1) return null;
                }
            }
            if (line == null || line.minor < 0) return null;
            if (quantity != null && unit != null && !multiplies(quantity, unit, line)) return null;
            ReceiptMoney.Amount value = new ReceiptMoney.Amount(line.minor, 0, amount.text.length());
            ReceiptItem base = ReceiptLine.parse(description.text, value,
                    Arrays.asList(description.evidence(), line.evidence), false, false, true, false, "");
            if (base == null) return null;
            List<ScanEvidence> sources = new ArrayList<>();
            sources.add(description.evidence());
            if (quantity != null && unit != null) {
                sources.add(count.evidence());
                sources.add(unit.evidence);
            }
            sources.add(line.evidence);
            items.add(new ReceiptItem(base.name, row.text, base.kind, quantity != null && unit != null ? quantity : null,
                    "", quantity != null && unit != null ? unit.minor : null, line.minor, "", "", sources, base.reviewReason));
            sum += line.minor;
            section += line.minor;
            sectionRows++;
        }
        if (items.size() < 2 || net == null || gross == null || tax == null || taxRate == null
                || (existingTotal != null && gross.minor != existingTotal)
                || sum != net.minor || sum + tax.minor != gross.minor
                || BigDecimal.valueOf(sum).multiply(taxRate).movePointLeft(2).setScale(0, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(tax.minor)) != 0) return null;
        items.add(new ReceiptItem(taxRate.stripTrailingZeros().toPlainString() + "% " + header.taxLabel,
                taxLabel.text + "  " + tax.evidence.text, ReceiptItem.Kind.TAX, null, "", null, tax.minor, "", "",
                Arrays.asList(taxLabel, tax.evidence), ""));
        return new Result(items, gross.minor, gross.evidence, raw.toString());
    }

    private static ReceiptLayout.Word headerWord(List<ReceiptLayout.Word> words, ReceiptLayout.Word description,
                                                 float after, String... names) {
        ReceiptLayout.Word best = null;
        float distance = Float.POSITIVE_INFINITY;
        for (ReceiptLayout.Word word : words) {
            if (word.left < after || !oneOf(key(word.text), names)) continue;
            float delta = Math.abs(word.y - description.y);
            if (delta <= (word.left - description.left) * .15f + description.height * .5f && delta < distance) {
                best = word;
                distance = delta;
            }
        }
        return best;
    }

    private static boolean oneOf(String value, String... options) {
        for (String option : options) if (value.equals(option)) return true;
        return false;
    }

    private static boolean multiplies(BigDecimal count, Charge unit, Charge line) {
        return count.multiply(BigDecimal.valueOf(unit.minor)).setScale(0, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(line.minor)) == 0;
    }

    private static BigDecimal quantity(ReceiptLayout.Row row) {
        if (row == null) return null;
        String first = row.words.get(0).text;
        BigDecimal value = QUANTITY.matcher(first).matches() ? number(first) : null;
        return value != null && value.signum() > 0 ? value : null;
    }

    private static BigDecimal number(String text) {
        return new BigDecimal(text.replace(',', '.'));
    }

    private static Charge charge(ReceiptLayout.Row row) {
        if (row == null) return null;
        StringBuilder text = new StringBuilder();
        for (ReceiptLayout.Word word : row.words) {
            // Keep spaces before groups of thousands; join a split decimal suffix.
            String token = word.text.replaceAll("([.,])[.,]+", "$1");
            if (text.length() > 0 && !PRICE_PUNCTUATION.matcher(text).find() && !token.startsWith(".")
                    && !token.startsWith(",")) text.append(' ');
            text.append(token);
        }
        String printed = text.toString();
        ReceiptMoney.Amount amount = PRICE_DECIMAL.matcher(printed).matches() ? ReceiptMoney.exact(printed) : null;
        return amount == null ? null : new Charge(amount.minor, row.evidence());
    }

    private static Charge missingDecimal(ReceiptLayout.Row row) {
        if (row == null) return null;
        String text = row.text.replaceAll(" +", " ").trim();
        return DECIMAL_MISSING.matcher(text).matches()
                ? new Charge(Long.parseLong(text.replace(" ", "")), row.evidence()) : null;
    }

    private static float center(ReceiptLayout.Word word) {
        return (word.left + word.right) / 2;
    }

    private static String key(String text) {
        return ReceiptParser.key(text).replaceAll(" +", " ");
    }

    private static final class Charge {
        final long minor;
        final ScanEvidence evidence;

        Charge(long minor, ScanEvidence evidence) {
            this.minor = minor;
            this.evidence = evidence;
        }
    }

    static final class Result {
        final List<ReceiptItem> items;
        final long total;
        final ScanEvidence evidence;
        final String raw;

        Result(List<ReceiptItem> items, long total, ScanEvidence evidence, String raw) {
            this.items = items;
            this.total = total;
            this.evidence = evidence;
            this.raw = raw;
        }
    }

    private static final class Header {
        final float left, right, quantity, price, amount, slope, y, x, height;
        final String taxLabel;

        Header(ReceiptLayout.Word description, ReceiptLayout.Word count, ReceiptLayout.Word price,
               ReceiptLayout.Word amount) {
            y = description.y;
            x = center(description);
            height = Math.max(description.height, amount.height);
            slope = (amount.y - y) / (center(amount) - x);
            left = description.left - height * 2.5f;
            right = amount.right + height * 1.7f;
            quantity = count.left - height * 1.8f;
            this.price = price.left - height * 2.4f;
            this.amount = amount.left - height * 3.3f;
            taxLabel = key(description.text).equals("beskrivning") ? "moms" : "tax";
        }

        float aligned(ReceiptLayout.Word word) {
            return word.y - (center(word) - x) * slope;
        }
    }
}

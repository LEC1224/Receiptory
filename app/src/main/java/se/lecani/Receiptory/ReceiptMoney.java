package se.lecani.Receiptory;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Printed monetary values, with exact signed arithmetic in hundredths. */
final class ReceiptMoney {
    static final String ISO_CURRENCIES = "SEK|USD|EUR|GBP|NOK|DKK|CAD|AUD|CHF|MYR|NZD|SGD|IDR";
    private static final String CURRENCY = "(?:" + ISO_CURRENCIES + "|kr|RM|Rp\\.?|[$€£])";
    private static final String NUMBER = "(?:\\d{1,3}(?:[., '’]\\d{3}){1,3}|\\d{1,9})";
    private static final String SIGN = "[-+−–]";
    private static final Pattern MONEY = Pattern.compile("(?<![\\p{L}\\p{N}.,/+\\-])(?:(?<!:)" + SIGN + " *)?"
            + "(?:" + CURRENCY + " *" + NUMBER + "(?: *[.,] *\\d{1,2})?(?: *" + CURRENCY + ")?|"
            + NUMBER + " *[.,] *\\d{1,2}(?: *" + CURRENCY + ")?|" + NUMBER + "(?: *" + CURRENCY + "|:-))"
            + "(?: *[-−](?!\\d))?(?![\\d.,/:%-])", Pattern.CASE_INSENSITIVE);
    private static final Pattern WHOLE = Pattern.compile("(?<![\\w.,/:])" + SIGN + "?\\d{1,9}$");
    private static final Pattern CURRENCY_TOKEN = Pattern.compile(CURRENCY, Pattern.CASE_INSENSITIVE);
    private static final String RUPIAH_MARKER = "(?:IDR|Rp\\.?)";
    private static final String GROUPED_RUPIAH = "\\d{1,3}(?:\\. *\\d{3}){1,3}(?:,00)?|"
            + "\\d{1,3}(?:, *\\d{3}){1,3}(?:\\.00)?";
    private static final String NUMBERED_RUPIAH = GROUPED_RUPIAH + "|\\d{1,9}|"
            + RUPIAH_MARKER + " *\\d{1,3}(?: \\d{3}){1,3}";
    private static final Pattern RUPIAH = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}.,/:-])"
            + "([-+−–]?) *(?:" + RUPIAH_MARKER + " *[:=]? *)?(" + NUMBERED_RUPIAH + ")"
            + "(?: *" + RUPIAH_MARKER + ")?$");
    private static final Pattern PRINTED_RUPIAH = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])"
            + RUPIAH_MARKER + " *[:=]? *(?=[+-]?\\d)|(?<=\\d) *" + RUPIAH_MARKER + "(?!\\p{L})");
    private static final Pattern AMOUNT_TAIL = Pattern.compile("^\\s*(?:\\*|[A-Fa-f])?\\s*$");
    private static final Pattern ZERO_TAX_CODE = Pattern.compile(" +0 *$");
    private static final String GST_CODES = "(?i)(?:SR|ZR|ES|OS|TX|ZP|EP)";
    private static final Pattern GST_CODE = Pattern.compile(GST_CODES);
    private static final Pattern GST_CODE_SUFFIX = Pattern.compile(" +" + GST_CODES + "$");
    private static final Pattern DEPOSIT_AMOUNT = Pattern.compile("(?iu)^(?:[+*] *)?pant\\s*retur\\s+[rR](?=\\d)");
    private static final Pattern DAMAGED_DECIMAL = Pattern.compile("(?<![\\p{L}\\p{N}.,/+-])(" + SIGN + "?\\s*"
            + NUMBER + ")(?:(\\s*[.,]\\s*[0-9Oo]{1,2})|( +[0-9Oo]{2}(?= *" + CURRENCY + ")))"
            + " *(?:" + CURRENCY + ")?\\s*$", Pattern.CASE_INSENSITIVE);

    private ReceiptMoney() {}

    static Amount atEnd(String text) {
        Matcher match = MONEY.matcher(text);
        Amount result = null;
        while (match.find()) {
            int start = match.start(), end = match.end();
            long value = minor(match.group());
            if (start > 0 && end < text.length() && text.charAt(start - 1) == '(' && text.charAt(end) == ')') {
                start--;
                end++;
                value = -Math.abs(value);
            }
            if (AMOUNT_TAIL.matcher(text.substring(end)).matches()) result = new Amount(value, start, end);
        }
        return result;
    }

    static Amount totalAtEnd(String text) {
        Amount amount = atEnd(text);
        if (amount != null) return amount;
        Matcher whole = WHOLE.matcher(text);
        return whole.find() ? new Amount(minor(whole.group()), whole.start(), whole.end()) : null;
    }

    /** Some Indonesian tills print grouped integers, others omit separators. */
    static Amount rupiahAtEnd(String text) {
        Matcher number = RUPIAH.matcher(text);
        if (!number.find()) return null;
        String value = number.group(2).replaceFirst("[.,]00$", "").replaceAll("[^0-9]", "");
        int start = number.start();
        while (start < number.end() && text.charAt(start) == ' ') start++;
        long minor = Long.parseLong(value) * 100;
        String sign = number.group(1);
        return new Amount(sign.isEmpty() || sign.equals("+") ? minor : -minor, start, number.end());
    }

    static boolean printedRupiah(String text) {
        return PRINTED_RUPIAH.matcher(text).find();
    }

    static Amount itemAtEnd(String text) {
        Amount amount = atEnd(text);
        if (amount != null) return amount;
        Matcher flag = ZERO_TAX_CODE.matcher(text);
        if (flag.find()) {
            Amount value = atEnd(text.substring(0, flag.start()));
            if (value != null && value.end == flag.start() && value.start > 0
                    && text.substring(0, value.start).matches(".*\\p{L}.*")) return value;
        }
        Matcher deposit = DEPOSIT_AMOUNT.matcher(text);
        if (!deposit.find()) return null;
        // A printed deposit return label provides the sign even when the glyph is broken.
        Amount value = exact(text.substring(deposit.end()));
        return value == null ? null : new Amount(-Math.abs(value.minor), deposit.end() - 1, text.length());
    }

    static Amount exact(String text) {
        Amount amount = atEnd(text);
        return amount != null && amount.start == 0 && amount.end == text.length() ? amount : null;
    }

    static Amount withGstCodeAtEnd(String text) {
        Matcher code = GST_CODE_SUFFIX.matcher(text);
        return code.find() ? atEnd(text.substring(0, code.start())) : null;
    }

    static boolean gstCode(String code) {
        return GST_CODE.matcher(code).matches();
    }

    /** Only callers with a recognized amount label may use this narrow OCR repair. */
    static Amount recoverEnding(String text) {
        Matcher match = DAMAGED_DECIMAL.matcher(text);
        if (!match.find()) return null;
        String fractional = match.group(2) == null ? match.group(3) : match.group(2);
        if (match.group(3) == null && fractional.indexOf('O') < 0 && fractional.indexOf('o') < 0) return null;
        String fixed = match.group(1).trim() + "." + fractional.replaceAll("[ .,]", "")
                .replace('O', '0').replace('o', '0');
        int start = match.start();
        while (start < match.end() && Character.isWhitespace(text.charAt(start))) start++;
        return new Amount(minor(fixed), start, match.end());
    }

    private static long minor(String text) {
        boolean negative = text.startsWith("-") || text.startsWith("−") || text.startsWith("–")
                || (text.endsWith("-") && !text.endsWith(":-")) || text.endsWith("−");
        String digits = CURRENCY_TOKEN.matcher(text).replaceAll("").replace(":-", "")
                .replaceAll("[^0-9.,]", "");
        int separator = Math.max(digits.lastIndexOf('.'), digits.lastIndexOf(','));
        long amount = Long.parseLong(digits.replaceAll("[.,]", ""));
        int fractionalDigits = separator < 0 ? 0 : digits.length() - separator - 1;
        if (fractionalDigits == 1) amount *= 10;
        else if (fractionalDigits != 2) amount *= 100;
        return negative ? -amount : amount;
    }

    static final class Amount {
        final long minor;
        final int start;
        final int end;

        Amount(long minor, int start, int end) {
            this.minor = minor;
            this.start = start;
            this.end = end;
        }
    }
}

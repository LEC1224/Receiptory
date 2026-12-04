package se.lecani.Receiptory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Date candidates come from printed transaction context, never the scan timestamp. */
final class ReceiptDate {
    private static final Pattern YMD = Pattern.compile("(?<![\\p{L}\\d./-])(\\d{4})\\s*([./-])\\s*(\\d{1,2})"
            + "\\s*\\2\\s*(\\d{1,2})(?![\\p{L}\\d./-])");
    private static final Pattern SHORT = Pattern.compile("(?<![\\p{L}\\d./-])(\\d{1,2})\\s*([./-])\\s*(\\d{1,2})"
            + "\\s*\\2\\s*(\\d{4}|\\d{2})(?![\\p{L}\\d./-])");
    private static final Pattern COMPACT = Pattern.compile("(?<![\\p{L}\\d./-])(\\d{4})(\\d{2})(\\d{2})(?![\\p{L}\\d./-])");
    private static final String TIME = "(?:[01]?\\d|2[0-3])\\s*:\\s*[0-5]\\d(?:\\s*:\\s*[0-5]\\d)?";
    private static final Pattern CLOCK = Pattern.compile("(?<!\\d)" + TIME + "(?!\\d)");
    private static final Pattern TIME_AFTER_DATE = Pattern.compile(
            "^([01]\\d|2[0-3])(?:\\s*[-:]\\s*|\\s+)?([0-5]\\d)(?::[0-5]\\d)?\\b");
    private static final Pattern REGISTER = Pattern.compile("^(?:kassa|cashier|register|checkout)\\b");
    private static final Pattern SPACED_YMD = Pattern.compile("(?<![\\p{L}\\d./-])(\\d{4}) +(\\d{1,2}) +(\\d{1,2})"
            + "(?= +" + TIME + "\\b| *$)");
    private static final Pattern SPACED = Pattern.compile("(?<![\\p{L}\\d./-])(\\d{1,2}) +(\\d{1,2}) +(\\d{4}|\\d{2})"
            + "(?= +" + TIME + "\\b| *$)");
    private static final Pattern DAY_FIRST_MONTH = Pattern.compile("\\b(\\d{1,2})\\s+([a-z]{3,10})\\.?\\s+(\\d{4})\\b");
    private static final Pattern MONTH_FIRST_DAY = Pattern.compile("\\b([a-z]{3,10})\\.?\\s+(\\d{1,2}),?\\s+(\\d{4})\\b");
    private static final Pattern LABEL = Pattern.compile("\\b(?:datum|date|transaction time|kopdatum|purchase date)\\b");
    private static final Pattern FUSED_LABEL = Pattern.compile(
            "\\d(?:datum|date)\\s*:\\s*(?=\\d{1,4}\\s*[-./]\\s*\\d{1,2}\\s*[-./]\\s*\\d)");
    private static final Pattern LABELLED_ISO_OCR = Pattern.compile(
            "\\b(?:date|datum|[oj]ate|[oj]atum)\\s*[.:]*\\s*(?=20\\d\\d\\s*[-./])");
    private static final Pattern NON_PURCHASE = Pattern.compile(
            "\\b(?:expiry|expires|expiration|valid until|best fore|bast fore|giltig till|"
                    + "forfallodatum|due date|return by|returns? (?:accepted )?(?:until|before)|"
                    + "oppet kop|sista (?:dag|datum)|garanti till|original receipt|ursprungligt kvitto)\\b");
    private static final Pattern SWEDISH = Pattern.compile(
            "\\b(?:sek|kvitto|moms|kassakvitto|att betala|org[. ]*nr|oresavrundning)\\b");
    private static final Pattern US = Pattern.compile("\\b(?:usa|united states|usd)\\b");
    private static final Pattern DAY_FIRST_CURRENCY = Pattern.compile("\\b(?:eur|gbp|nok|dkk|chf)\\b|[€£]");
    private static final Pattern NON_DATE_METADATA = Pattern.compile(
            "^(?:org[. ]*nr|org\\.?|tel|telefon|vat id|vat no|medlemsnr|medlemsnummer|member(?:ship)?|"
                    + "kundnr|customer|loyalty|ref|reference|terminal|auth code|aid|tvr|tsi|rrn)\\b");
    private static final Pattern SEPARATORS = Pattern.compile("^[\\s=_*•-]+$");
    private static final String[] MONTHS = {"jan", "feb", "mar", "apr", "may/maj", "jun", "jul", "aug",
            "sep", "oct/okt", "nov", "dec"};

    private ReceiptDate() {}

    static Result find(List<ReceiptLayout.Row> rows, List<String> keys, String document, Locale locale, int headerEnd) {
        boolean swedish = SWEDISH.matcher(document).find()
                || (!US.matcher(document).find() && "sv".equals(locale.getLanguage()));
        boolean monthFirst = !swedish && !DAY_FIRST_CURRENCY.matcher(document).find()
                && ("US".equals(locale.getCountry()) || US.matcher(document).find());
        Map<String, Candidate> candidates = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String text = keys.get(i);
            if (NON_DATE_METADATA.matcher(text).find() || isNonPurchase(text)) continue;
            boolean clock = hasClock(text);
            boolean isoTimestamp = hasIsoTimestamp(text);
            boolean registerDate = REGISTER.matcher(text).find() && YMD.matcher(text).find();
            boolean labelled = LABEL.matcher(text).find() || FUSED_LABEL.matcher(text).find()
                    || LABELLED_ISO_OCR.matcher(text).find();
            boolean underLabel = i > 0 && LABEL.matcher(keys.get(i - 1)).find()
                    && !looksLikeDate(keys.get(i - 1)) && !isNonPurchase(keys.get(i - 1))
                    && close(rows, i - 1, i);
            boolean header = i < headerEnd && i < 12;
            // A return deadline often continues onto the next line. A clock or an
            // explicit transaction heading is stronger than nearby footer prose.
            if (!clock && !labelled && ((i > 0 && close(rows, i - 1, i) && isNonPurchase(keys.get(i - 1)))
                    || (!header && i + 1 < rows.size() && close(rows, i, i + 1) && isNonPurchase(keys.get(i + 1))))) {
                continue;
            }
            if (!labelled && !underLabel && !clock && !header && !isoTimestamp && !registerDate
                    && !YMD.matcher(text).matches() && !SHORT.matcher(text).matches()) continue;
            // A merchandise row with a year in its name is not transaction metadata.
            if (!labelled && !underLabel && !clock && ReceiptParser.hasLineAmount(text)) continue;

            int context = (labelled ? 9 : underLabel ? 8 : 0) + (clock || isoTimestamp ? 5 : registerDate ? 3 : 0) + (header ? 2 : 0);
            Matcher ymd = YMD.matcher(text);
            while (ymd.find()) {
                // A bare, shortened year-first date in the footer can be an OCR
                // truncation of a repeated checkout timestamp. Require purchase
                // context before promoting it to a conflicting date candidate.
                if (!labelled && !underLabel && !header && !clock && !isoTimestamp
                        && (ymd.group(3).length() != 2 || ymd.group(4).length() != 2)) continue;
                if (!labelled && !underLabel && !header && ymd.group(4).length() == 1
                        && hasMatchingFullTimestamp(keys, i, ymd)) continue;
                add(candidates, isoDate(number(ymd, 1), number(ymd, 3), number(ymd, 4)), i, context + 4);
            }
            Matcher shortDate = SHORT.matcher(text);
            while (shortDate.find()) {
                int a = number(shortDate, 1), b = number(shortDate, 3), year = number(shortDate, 4);
                String value = "";
                if (swedish && "-".equals(shortDate.group(2)) && shortDate.group(4).length() == 2 && a >= 20) {
                    value = isoDate(2000 + a, b, year);
                }
                if (value.isEmpty()) {
                    value = dayMonthDate(a, b, expandYear(year, shortDate.group(4).length()), monthFirst);
                }
                add(candidates, value, i, context + 3);
            }
            if (clock || labelled || underLabel) {
                Matcher compact = COMPACT.matcher(text);
                while (compact.find()) {
                    if (labelled || underLabel || CLOCK.matcher(text.substring(compact.end()).trim()).lookingAt()) {
                        add(candidates, isoDate(number(compact, 1), number(compact, 2), number(compact, 3)), i, context + 3);
                    }
                }
            }
            if (labelled || underLabel || clock) {
                Matcher spacedYearFirst = SPACED_YMD.matcher(text);
                while (spacedYearFirst.find()) {
                    add(candidates, isoDate(number(spacedYearFirst, 1), number(spacedYearFirst, 2),
                            number(spacedYearFirst, 3)), i, context + 2);
                }
            }
            if (labelled || underLabel || (swedish && clock)) {
                // Scan overlapping groups: the date can follow several short terminal identifiers.
                Matcher spaced = SPACED.matcher(text);
                int start = 0;
                while (spaced.find(start)) {
                    start = spaced.start() + 1;
                    String tail = text.substring(spaced.end()).trim();
                    if (tail.isEmpty() && !labelled && !underLabel) continue;
                    if (!tail.isEmpty() && !CLOCK.matcher(tail).lookingAt()) continue;
                    String value = dayMonthDate(number(spaced, 1), number(spaced, 2),
                            expandYear(number(spaced, 3), spaced.group(3).length()), monthFirst);
                    add(candidates, value, i, context + 2);
                }
            }
            Matcher dayFirst = DAY_FIRST_MONTH.matcher(text);
            while (dayFirst.find()) {
                add(candidates, isoDate(number(dayFirst, 3), month(dayFirst.group(2)), number(dayFirst, 1)), i, context + 4);
            }
            Matcher named = MONTH_FIRST_DAY.matcher(text);
            while (named.find()) {
                add(candidates, isoDate(number(named, 3), month(named.group(1)), number(named, 2)), i, context + 4);
            }
        }

        Candidate best = null;
        Candidate second = null;
        for (Candidate candidate : candidates.values()) {
            if (best == null || candidate.score() > best.score()) {
                second = best;
                best = candidate;
            } else if (second == null || candidate.score() > second.score()) {
                second = candidate;
            }
        }
        if (best == null) return new Result("", null, "Purchase date missing.");
        if (second != null && best.score() - second.score() < 2) {
            return new Result("", rows.get(best.row).evidence(), "Conflicting purchase dates.");
        }
        ScanEvidence strongest = rows.get(best.row).evidence();
        List<ScanEvidence> evidence = new ArrayList<>(best.rows.size());
        for (int row : best.rows) evidence.add(row == best.row ? strongest : rows.get(row).evidence());
        return new Result(best.value, strongest, "", evidence);
    }

    private static boolean close(List<ReceiptLayout.Row> rows, int a, int b) {
        ReceiptLayout.Row first = rows.get(a), next = rows.get(b);
        return next.y - first.y <= Math.max(first.height, next.height) * 2.5f
                && !SEPARATORS.matcher(first.text).matches();
    }

    private static void add(Map<String, Candidate> candidates, String value, int row, int score) {
        if (value.isEmpty()) return;
        Candidate old = candidates.get(value);
        if (old == null) {
            candidates.put(value, new Candidate(value, row, score));
        } else {
            if (old.rows.get(old.rows.size() - 1) != row) old.rows.add(row);
            if (score > old.bestScore) {
                old.row = row;
                old.bestScore = score;
            }
        }
    }

    private static boolean hasIsoTimestamp(String text) {
        Matcher date = YMD.matcher(text);
        while (date.find()) {
            // Restrict OCR time repair to a complete year-first date followed by a
            // plausible time. Till IDs elsewhere must not become purchase dates.
            if (TIME_AFTER_DATE.matcher(text.substring(date.end()).trim()).lookingAt()) return true;
        }
        return false;
    }

    private static boolean hasMatchingFullTimestamp(List<String> keys, int row, Matcher shortDate) {
        // A till and card terminal can print the same transaction time separately.
        // Only disregard a shortened day if another printed timestamp completes
        // its exact prefix and agrees to the minute; no date digit is invented.
        if (shortDate.group(3).length() != 2) return false;
        String time = minuteAfter(keys.get(row), shortDate.end());
        if (time.isEmpty()) return false;
        String found = "";
        for (int i = 0; i < keys.size(); i++) {
            String text = keys.get(i);
            if (i == row || NON_DATE_METADATA.matcher(text).find() || isNonPurchase(text)) continue;
            Matcher full = YMD.matcher(text);
            while (full.find()) {
                if (full.group(4).length() != 2 || !full.group(4).startsWith(shortDate.group(4))
                        || !full.group(1).equals(shortDate.group(1)) || !full.group(2).equals(shortDate.group(2))
                        || !full.group(3).equals(shortDate.group(3)) || !minuteAfter(text, full.end()).equals(time)) continue;
                String value = isoDate(number(full, 1), number(full, 3), number(full, 4));
                if (value.isEmpty()) continue;
                if (!found.isEmpty() && !found.equals(value)) return false;
                found = value;
            }
        }
        return !found.isEmpty();
    }

    private static String minuteAfter(String text, int end) {
        Matcher time = TIME_AFTER_DATE.matcher(text.substring(end).trim());
        return time.lookingAt() ? time.group(1) + time.group(2) : "";
    }

    static boolean hasClock(String text) {
        return CLOCK.matcher(text).find();
    }

    static boolean isNonPurchase(String text) {
        return NON_PURCHASE.matcher(text).find();
    }

    static boolean looksLikeDate(String text) {
        return YMD.matcher(text).find() || SHORT.matcher(text).find()
                || DAY_FIRST_MONTH.matcher(text).find() || MONTH_FIRST_DAY.matcher(text).find();
    }

    private static String dayMonthDate(int a, int b, int year, boolean monthFirst) {
        return a > 12 || (b <= 12 && !monthFirst) ? isoDate(year, b, a) : isoDate(year, a, b);
    }

    private static int expandYear(int year, int digits) {
        return digits == 2 ? (year >= 90 ? 1900 : 2000) + year : year;
    }

    private static int month(String name) {
        String prefix = name.substring(0, 3);
        for (int i = 0; i < MONTHS.length; i++) {
            for (String alias : MONTHS[i].split("/")) {
                if (alias.equals(prefix)) return i + 1;
            }
        }
        return 0;
    }

    private static String isoDate(int year, int month, int day) {
        if (year < 1990 || year > 2099 || month < 1 || month > 12 || day < 1) return "";
        boolean leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
        int[] days = {31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        return day > days[month - 1] ? "" : String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day);
    }

    static boolean isIsoDate(String text) {
        Matcher match = YMD.matcher(text);
        return match.matches() && text.equals(isoDate(number(match, 1), number(match, 3), number(match, 4)));
    }

    static Matcher isoComponents(String text) {
        return YMD.matcher(text);
    }

    private static int number(Matcher match, int index) {
        return Integer.parseInt(match.group(index));
    }

    static final class Result {
        final String value;
        final ScanEvidence evidence;
        final String issue;
        final List<ScanEvidence> occurrences;

        Result(String value, ScanEvidence evidence, String issue) {
            this(value, evidence, issue, Collections.emptyList());
        }

        Result(String value, ScanEvidence evidence, String issue, List<ScanEvidence> occurrences) {
            this.value = value;
            this.evidence = evidence;
            this.issue = issue;
            this.occurrences = occurrences;
        }
    }

    private static final class Candidate {
        final String value;
        int row;
        int bestScore;
        final List<Integer> rows = new ArrayList<>();

        Candidate(String value, int row, int bestScore) {
            this.value = value;
            this.row = row;
            this.bestScore = bestScore;
            this.rows.add(row);
        }

        int score() {
            return bestScore + Math.min(3, rows.size() - 1) * 2;
        }
    }
}

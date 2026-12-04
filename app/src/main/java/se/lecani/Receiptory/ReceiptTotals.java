package se.lecani.Receiptory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Resolve printed purchase totals and distinguish them from settlement and tax. */
final class ReceiptTotals {
    private static final String CURRENCY = "(?:" + ReceiptMoney.ISO_CURRENCIES.toLowerCase(Locale.ROOT) + "|kr|rm|rp\\.?|[$€£])";
    private static final Pattern CURRENCY_SUFFIX = Pattern.compile("(?:\\s+" + CURRENCY
            + "|\\s*\\(\\s*" + CURRENCY + "\\s*\\))$");
    private static final Pattern PUNCTUATION = Pattern.compile("[.,:=*]+$");
    private static final Pattern COMPACT_PUNCTUATION = Pattern.compile("[ .,=*:()]");
    private static final Pattern PRINTED_TAX_RATE = Pattern.compile(
            "(?<=gst|vat|tax) *[@( ]{0,4} *\\d{1,2}(?:[.,]\\d{1,2})? *% *\\)?$");
    private static final String TAX = "(?:gst|vat|tax)";
    private static final String INCLUSIVE = "(?:incl(?:usive|uding)?(?:of)?|inc|includes?|with)";
    private static final String TAX_INCLUSIVE =
            "(?:" + INCLUSIVE + TAX + "|" + TAX + INCLUSIVE + ")";
    private static final Pattern PAYABLE = Pattern.compile(
            "(?:attbetala|atterlagga|(?:belopp|summa|total|totalt)attbetala|"
                    + "(?:(?:total|totalt)?abetale|belopabetale)|"
                    + "(?:amount|totalamount|totalamt)(?:due|paid|payable|tobepaid)|"
                    + "(?:total|balance|net)(?:due|topay|payable)|totaldue" + TAX_INCLUSIVE
                    + "|totalpaid|grandtotal|refundtotal|roundedtotal|(?:net)?total(?:afterrounding|rounded)|"
                    + "totalafteradj(?:ustment)?" + TAX_INCLUSIVE + "|"
                    + "zuzahlen|apayer|netapayer|apagar)");
    private static final Pattern FINAL = Pattern.compile("(?:slutsumma|slutbelopp|sluttotal|"
            + "(?:totalt?|summa|totalamount|belopp)inkl(?:usive)?moms|"
            + "(?:takeout|takeaway|dinein)?total(?:sales|amount|amt)?(?:rm)?" + TAX_INCLUSIVE + ")");
    private static final Pattern GENERIC = Pattern.compile("(?:tot|t[o0]ta[l1i]?t?|summa|belopp|totalbelopp|"
            + "kopbelopp|totalamount|nettotal|summe|gesamtbetrag|montanttotal|totalttc|importetotal)"
                    + "(?:\\d{1,5}(?:artik(?:el|lar)|var(?:a|or|e|er)|items?))?");
    private static final Pattern TRAILING_COUNT = Pattern.compile("\\d{1,5}(?:artik(?:el|lar)|var(?:a|or|e|er)|items?)$");
    private static final Pattern DAMAGED = Pattern.compile("(?:[li]o?talt|t[o0a]t[ae][l1i]t?|totat|totaliabetale|"
            + "attbeala(?:\\d{1,5}artik(?:el|lar))?)");
    private static final Pattern AUTHORIZATION = Pattern.compile("(?:kop|purchase|kortkop|cardpurchase)");
    private static final Pattern CARD = Pattern.compile("(?:mottage[tl]kontokort|kontokort|bankkort|bank|kort|betalkort|"
            + "kortbetalning|betaltmedkort|cardpayment|creditcard|debitcard|visa|mastercard|amex)");
    private static final Pattern DAMAGED_CARD = Pattern.compile("mot[a-z]{4,6}kontokort");
    private static final Pattern POST_PAYMENT_TOTAL = Pattern.compile("total(?:t|amount|amt)?|kopbelopp");
    private static final Pattern CASH = Pattern.compile("(?:kontant(?:er|betalning)?|cash(?:tendered)?|paidamount|amounttendered)");
    private static final Pattern CHANGE = Pattern.compile("(?:change(?:due|cash)?|vaxel|tillbaka)");
    private static final Pattern RUPIAH_TOTAL = Pattern.compile("(?:total(?:sales|saes|bayar|pembayaran|(?:qty)?\\d+(?:iten|items?)?)|"
            + "jumlah(?:bayar|pembayaran))");
    private static final Pattern RUPIAH_CASH = Pattern.compile("(?:cashpayment|tunai|uangtunai)");
    private static final Pattern RUPIAH_CHANGE = Pattern.compile("(?:kembali(?:an)?|totalkembali(?:an)?|changed)");
    private static final Pattern RUPIAH_FOOTER_MARKS = Pattern.compile("^[*#=]+ *");
    private static final Pattern OTHER_TENDER = Pattern.compile("(?:tendered|swish|presentkort|giftcard|voucher)");
    private static final Pattern CARD_REFERENCE = Pattern.compile("(?:kort|card|visa|mastercard|amex|debit|credit)");
    private static final Pattern DAMAGED_TOTAL_PREFIX = Pattern.compile("^(?:[il]otal|totai|tota1)");
    private static final Pattern DAMAGED_TAX_INCLUSIVE = Pattern.compile(
            "(?:inclusiye|lnclusive|inci|ingl)(?=(?:of)?(?:gst|6st)$)|(?<=(?:gst|6st|est))(?:inci|ingl)$");
    private static final Pattern DAMAGED_TAX_CODE = Pattern.compile("(?:(?<=incl|of)6st$|(?:est|6st)(?=incl$))");
    private static final Pattern DAMAGED_PAYABLE = Pattern.compile("^total(?:arnt|arrt|amt)payab[il]e$");
    private static final Pattern COUNT = Pattern.compile("t[o0a]t[ae][l1i]t?\\d{1,5}(?:varor|artiklar|items)");
    private static final Pattern TERMINAL_COPY = Pattern.compile("^(?:cardholder copy|merchant copy|kundens exemplar)\\b");

    private ReceiptTotals() {}

    static int labelScore(String text) {
        return score(compactLabel(text));
    }

    static boolean isTenderLabel(String text) {
        return isTenderLabel(text, false);
    }

    static boolean isTenderLabel(String text, boolean rupiah) {
        String label = compactLabel(text);
        return AUTHORIZATION.matcher(label).matches() || CARD.matcher(label).matches()
                || CASH.matcher(label).matches() || CHANGE.matcher(label).matches() || OTHER_TENDER.matcher(label).matches()
                || rupiah && (RUPIAH_CASH.matcher(label).matches() || RUPIAH_CHANGE.matcher(label).matches());
    }

    static boolean isTotalLabel(String text) {
        return isTotalLabel(text, false);
    }

    static boolean isTotalLabel(String text, boolean rupiah) {
        String label = compactLabel(rupiah ? RUPIAH_FOOTER_MARKS.matcher(text).replaceFirst("") : text);
        return score(label, rupiah) > 0 || label.startsWith("attbeala") && DAMAGED.matcher(label).matches();
    }

    private static int score(String label, boolean rupiah) {
        int general = score(label);
        return general > 0 || !rupiah ? general : RUPIAH_TOTAL.matcher(label).matches() ? 1 : 0;
    }

    private static int score(String label) {
        if (PAYABLE.matcher(label).matches()
                || PAYABLE.matcher(TRAILING_COUNT.matcher(label).replaceFirst("")).matches()) return 3;
        if (FINAL.matcher(label).matches()) return 2;
        return GENERIC.matcher(label).matches() ? 1 : 0;
    }

    private static String compactLabel(String text) {
        String label = PUNCTUATION.matcher(ReceiptParser.key(text)).replaceFirst("").trim();
        label = CURRENCY_SUFFIX.matcher(label).replaceFirst("");
        label = PRINTED_TAX_RATE.matcher(label).replaceFirst("");
        return COMPACT_PUNCTUATION.matcher(label).replaceAll("");
    }

    private static int damagedRank(String label) {
        String repaired = DAMAGED_TOTAL_PREFIX.matcher(label).replaceFirst("total");
        if (DAMAGED_PAYABLE.matcher(repaired).matches()) return 3;
        repaired = DAMAGED_TAX_INCLUSIVE.matcher(repaired).replaceFirst("incl");
        repaired = DAMAGED_TAX_CODE.matcher(repaired).replaceFirst("gst");
        // Only a specific final-total phrase may be repaired here. An ambiguous
        // bare "total" is handled by the separate card-confirmed rules below.
        int rank = score(repaired);
        return !repaired.equals(label) && rank >= 2 ? rank : 0;
    }

    static Result find(List<ReceiptLayout.Row> rows, List<String> keys, boolean rupiah) {
        List<Candidate> candidates = new ArrayList<>();
        List<Tender> payments = new ArrayList<>();
        List<Tender> uncertainPayments = new ArrayList<>();
        List<Tender> cashRows = new ArrayList<>();
        List<Tender> changeRows = new ArrayList<>();
        int boundary = rows.size();
        boolean inVat = false, mixedTender = false, terminalCopy = false, otherTender = false, cardSeen = false;
        for (int i = 0; i < rows.size(); i++) {
            ReceiptLayout.Row row = rows.get(i);
            String key = keys.get(i);
            if (TERMINAL_COPY.matcher(key).find()) terminalCopy = true;
            if (ReceiptParser.isTaxTable(key)) {
                inVat = true;
                continue;
            }
            if (ReceiptDate.isNonPurchase(key)) continue;

            ReceiptMoney.Amount amount = rupiah ? ReceiptMoney.rupiahAtEnd(row.text) : ReceiptMoney.totalAtEnd(row.text);
            String prefix = amount == null ? row.text : row.text.substring(0, amount.start);
            String label = compactLabel(rupiah ? RUPIAH_FOOTER_MARKS.matcher(prefix).replaceFirst("") : prefix);
            if (amount != null && score(label, rupiah) == 0 && !CARD.matcher(label).matches()) {
                // Merged OCR passes may print the same amount twice on one physical line.
                String priorText = row.text.substring(0, amount.start).trim();
                ReceiptMoney.Amount earlier = printedAmount(priorText, rupiah);
                if (earlier != null && earlier.minor == amount.minor) {
                    String before = compactLabel(row.text.substring(0, earlier.start));
                    if (score(before, rupiah) > 0 || DAMAGED.matcher(before).matches()
                            || AUTHORIZATION.matcher(before).matches() || CARD.matcher(before).matches()) {
                        label = before;
                    }
                }
            }
            int rank = score(label, rupiah);
            boolean damaged = rank == 0 && DAMAGED.matcher(label).matches();
            int damagedSpecific = rank == 0 ? damagedRank(label) : 0;
            boolean auth = AUTHORIZATION.matcher(label).matches();
            boolean card = CARD.matcher(label).matches();
            boolean cash = CASH.matcher(label).matches() || rupiah && RUPIAH_CASH.matcher(label).matches();
            boolean change = CHANGE.matcher(label).matches() || rupiah && RUPIAH_CHANGE.matcher(label).matches();
            boolean other = cash || change || OTHER_TENDER.matcher(label).matches();
            boolean repaired = false;
            if (!card && amount != null && DAMAGED_CARD.matcher(label).matches()
                    && printedAmount(row.text, rupiah) != null) {
                // Keep this only as weak evidence: a product may mention a
                // card, and the first word was not read as "Mottaget".
                uncertainPayments.add(new Tender(label, amount.minor, i, null, false, false));
                continue;
            }
            if (!rupiah && rank == 0 && !damaged && damagedSpecific == 0 && !auth && !card && !other) {
                ReceiptMoney.Amount recovered = ReceiptMoney.recoverEnding(row.text);
                if (recovered != null) {
                    String before = compactLabel(row.text.substring(0, recovered.start));
                    int recoveredRank = score(before);
                    boolean recoveredAuth = AUTHORIZATION.matcher(before).matches();
                    boolean recoveredCard = CARD.matcher(before).matches();
                    if (recoveredRank > 0 || recoveredAuth || recoveredCard) {
                        amount = recovered;
                        label = before;
                        rank = recoveredRank;
                        auth = recoveredAuth;
                        card = recoveredCard;
                        repaired = true;
                    }
                }
            }
            if (rank == 0 && !damaged && damagedSpecific == 0 && !auth && !card && !other) continue;

            ReceiptLayout.Row source = row;
            if (amount == null && i > 0 && (rank > 0 || damagedSpecific > 0 || card || cash || change)) {
                ReceiptLayout.Row prior = rows.get(i - 1);
                ReceiptMoney.Amount value = rupiah ? ReceiptMoney.rupiahAtEnd(prior.text) : ReceiptMoney.exact(prior.text);
                if (value != null && value.start == 0 && raisedPriceCell(prior, row)
                        && (i < 2 || prior.y - rows.get(i - 2).y > row.y - prior.y)) {
                    amount = value;
                    source = prior;
                }
            }
            if (amount == null && i + 1 < rows.size()) {
                ReceiptLayout.Row next = rows.get(i + 1);
                ReceiptMoney.Amount value = rupiah ? ReceiptMoney.rupiahAtEnd(next.text) : ReceiptMoney.totalAtEnd(next.text);
                if (value != null && value.start == 0 && ReceiptParser.close(row, next, 2.8f)) {
                    amount = value;
                    source = next;
                }
            }
            if (other) {
                if (amount != null) {
                    if (amount.minor != 0) mixedTender = true;
                    if ((cash || change) && printedAmount(source.text, rupiah) != null && !inVat) {
                        (cash ? cashRows : changeRows).add(new Tender(label, Math.abs(amount.minor), i,
                                null, false, false));
                    } else if (!cash && !change && amount.minor != 0) otherTender = true;
                }
                continue;
            }
            if (auth || card) {
                inVat = false;
                cardSeen = true;
                if (amount != null && (printedAmount(source.text, rupiah) != null || repaired)
                        && (!CARD_REFERENCE.matcher(label).matches() || !bareInteger(source.text, amount))) {
                    payments.add(new Tender(label, amount.minor, i, source.evidence(amount.start, amount.end),
                            auth, repaired));
                }
                continue;
            }
            if (rank > 0 && terminalCopy && !candidates.isEmpty()) {
                if (amount != null) payments.add(new Tender(label, amount.minor, i,
                        source.evidence(amount.start, amount.end), false, repaired));
                continue;
            }
            // A row named Total inside the tax breakdown is about tax. An explicit
            // payable or tax-inclusive label can still finish a printed invoice.
            if (inVat && rank < 2 && damagedSpecific < 2) continue;
            if (rank > 0 || label.startsWith("attbeala")) boundary = Math.min(boundary, i);
            if (amount != null) candidates.add(new Candidate(label, amount.minor, i,
                    source.evidence(amount.start, amount.end), Math.max(rank, damagedSpecific), repaired, damagedSpecific > 0));
        }

        Candidate best = null;
        boolean conflict = false;
        for (Candidate candidate : candidates) {
            boolean counted = candidate.rank == 0 && hasNearbyCount(keys, candidate.index);
            for (Tender payment : payments) {
                if (!payment.repaired && payment.minor == candidate.minor && payment.index > candidate.index
                        && payment.index - candidate.index <= 45 && !mixedTender) {
                    candidate.support = true;
                    if (payment.authorization) candidate.authorized = true;
                }
            }
            if (candidate.rank > 0 && !cardSeen && !otherTender) {
                candidate.support |= cashConfirms(candidate, cashRows, changeRows);
            }
            if (candidate.damagedLabel && !candidate.support) continue;
            if (counted && !candidate.repaired && !candidate.support && !mixedTender) {
                for (Tender possible : uncertainPayments) {
                    if (possible.minor != candidate.minor || possible.index <= candidate.index
                            || possible.index - candidate.index > 3) continue;
                    for (Tender payment : payments) {
                        if (payment.authorization && payment.minor == candidate.minor
                                && payment.index > possible.index && payment.index - possible.index <= 4) {
                            candidate.support = true;
                            break;
                        }
                    }
                }
            }
            if (candidate.rank == 0 && (!candidate.support || (!candidate.authorized
                    && !counted))) continue;
            if (best == null || candidate.strength() > best.strength()) {
                best = candidate;
                conflict = false;
            } else if (candidate.strength() == best.strength() && candidate.minor != best.minor) {
                conflict = true;
            }
        }
        if (best != null) {
            if (conflict) return new Result(null, boundary, best.evidence, "Conflicting purchase totals.", false);
            if (!mixedTender && !best.support) {
                for (Tender payment : payments) {
                    if (!payment.authorization || payment.repaired || payment.minor != best.minor
                            || best.index <= payment.index || best.index - payment.index > 4
                            || !POST_PAYMENT_TOTAL.matcher(best.label).matches()) continue;
                    // A terminal can print its amount first and repeat it in
                    // a nearby "Total SEK" row. Look for an earlier checkout
                    // heading that independently printed the same amount.
                    for (Candidate checkout : candidates) {
                        if (checkout.index < payment.index && payment.index - checkout.index <= 30
                                && checkout.minor == best.minor && !checkout.repaired) {
                            best.support = true;
                            break;
                        }
                    }
                }
            }
            String issue = best.repaired && !best.support ? "Check the digits in the printed total." : "";
            if (rupiah && !best.support && !cardSeen && !otherTender && cashRows.size() == 1 && changeRows.size() == 1
                    && cashFollows(best, cashRows.get(0), changeRows.get(0))) {
                issue = "The printed total and cash minus change differ.";
            }
            if (!mixedTender && !best.support) {
                for (Tender payment : payments) {
                    if (payment.authorization && !payment.repaired && payment.index > best.index
                            && payment.index - best.index <= 45) {
                        issue = "The printed total and card purchase amount differ.";
                        break;
                    }
                }
            }
            if (issue.isEmpty() && !best.support && best.evidence != null && best.evidence.confidence != null
                    && best.evidence.confidence < .35f) issue = "Check the digits in the printed total.";
            return new Result(best.minor, best.index, best.evidence, issue, best.support);
        }

        // A purchase authorization plus another distinct card amount can confirm a
        // damaged or missing label. Never use a card portion from a split payment.
        Tender first = null;
        boolean distinct = false, authorized = false;
        if (!mixedTender) for (Tender payment : payments) {
            if (payment.repaired) continue;
            if (first == null) first = payment;
            if (payment.minor != first.minor) { first = null; break; }
            distinct |= !first.label.equals(payment.label);
            authorized |= payment.authorization;
        }
        if (first != null && distinct && authorized) {
            return new Result(first.minor, Math.min(boundary, first.index), first.evidence, "", false);
        }
        return new Result(null, boundary, null, "Purchase total missing.", false);
    }

    private static ReceiptMoney.Amount printedAmount(String text, boolean rupiah) {
        return rupiah ? ReceiptMoney.rupiahAtEnd(text) : ReceiptMoney.atEnd(text);
    }

    private static boolean hasNearbyCount(List<String> keys, int index) {
        for (int i = Math.max(0, index - 3); i < index; i++) {
            if (COUNT.matcher(compactLabel(keys.get(i))).matches()) return true;
        }
        return false;
    }

    private static boolean cashConfirms(Candidate candidate, List<Tender> cashRows, List<Tender> changeRows) {
        if (cashRows.size() != 1 || changeRows.size() != 1) return false;
        Tender cash = cashRows.get(0), change = changeRows.get(0);
        return cashFollows(candidate, cash, change) && cash.minor - change.minor == candidate.minor;
    }

    private static boolean cashFollows(Candidate candidate, Tender cash, Tender change) {
        return cash.index > candidate.index && cash.index - candidate.index <= 6
                && change.index > cash.index && change.index - cash.index <= 3
                && cash.minor >= change.minor;
    }

    private static boolean raisedPriceCell(ReceiptLayout.Row price, ReceiptLayout.Row label) {
        // Some tills use tall digits with their centers above the shorter labels.
        // Their right-hand cells must still overlap the vertical band of the label.
        float height = price.words.get(0).height;
        float labelHeight = label.words.get(label.words.size() - 1).height;
        return height >= labelHeight * 1.2f && label.y - price.y < height * .66f
                && price.left - label.rightAt(label.text.length() - 1) >= labelHeight;
    }

    private static boolean bareInteger(String text, ReceiptMoney.Amount amount) {
        for (int i = amount.start; i < amount.end; i++) if (!Character.isDigit(text.charAt(i))) return false;
        return true;
    }

    private static final class Tender {
        final String label;
        final long minor;
        final int index;
        final ScanEvidence evidence;
        final boolean authorization;
        final boolean repaired;

        Tender(String label, long minor, int index, ScanEvidence evidence, boolean authorization, boolean repaired) {
            this.label = label;
            this.minor = minor;
            this.index = index;
            this.evidence = evidence;
            this.authorization = authorization;
            this.repaired = repaired;
        }
    }

    private static final class Candidate {
        final String label;
        final long minor;
        final int index;
        final ScanEvidence evidence;
        final int rank;
        final boolean repaired;
        final boolean damagedLabel;
        boolean support;
        boolean authorized;

        Candidate(String label, long minor, int index, ScanEvidence evidence, int rank, boolean repaired, boolean damagedLabel) {
            this.label = label;
            this.minor = minor;
            this.index = index;
            this.evidence = evidence;
            this.rank = rank;
            this.repaired = repaired;
            this.damagedLabel = damagedLabel;
        }

        int strength() {
            return rank * 8 + (authorized ? 3 : support ? 2 : 0) + (repaired || damagedLabel ? 0 : 1);
        }
    }

    static final class Result {
        final Long minor;
        final int index;
        final ScanEvidence evidence;
        final String issue;
        final boolean corroborated;

        Result(Long minor, int index, ScanEvidence evidence, String issue, boolean corroborated) {
            this.minor = minor;
            this.index = index;
            this.evidence = evidence;
            this.issue = issue;
            this.corroborated = corroborated;
        }
    }
}

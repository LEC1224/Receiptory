package se.lecani.Receiptory;

import java.util.List;
import java.util.regex.Pattern;

/** A card authorization can prove a payment without listing what was purchased. */
enum ReceiptDocument {
    RECEIPT, CARD_SLIP;

    private static final Pattern DISCLAIMER = Pattern.compile("\\bej\\s*kvitto\\s*pa\\s*kop\\b|"
            + "\\bnot (?:a |an )?(?:purchase|tax|itemized) receipt\\b");
    private static final Pattern WATERMARK_EJ = Pattern.compile("(?:^| )ej(?:$| )|\\bejkvitto\\b");
    private static final Pattern WATERMARK_RECEIPT = Pattern.compile("(?:^| )(?:[a-z]{0,2})?kvitto$");
    private static final Pattern WATERMARK_PA = Pattern.compile("(?:^| )pa$");
    private static final Pattern WATERMARK_KOP = Pattern.compile("(?:^| )kop$");
    private static final Pattern TERMINAL = Pattern.compile("\\b(?:terminal|term|mastercard|visa|contactless|kontaktlos|"
            + "aid|tvr|approved|godkant|authorization|auth code|merchant copy|cardholder copy)\\b");
    private static final Pattern VOID = Pattern.compile("\\b(?:declined|avvisad|avbrutet|nekad|annullerad|void|not approved)\\b");
    private static final Pattern APPROVED = Pattern.compile("\\b(?:approved|godkant|godkand)\\b");
    private static final Pattern ITEMIZED = Pattern.compile("\\b(?:artikel(?:nummer)?\\s+antal|(?:description|beskrivning)\\s+"
            + "(?:qty|quantity|antal)|slut\\s+sjalvskanning|delsumma|summa\\s+exkl|total(?:t)?\\s+inkl|"
            + "faktura(?:nr|nummer)?|invoice(?: number| no)?)\\b");
    private static final Pattern CARD_AMOUNT = Pattern.compile("(?:[z2]?amount|transactionamount|saleamount|purchaseamount|"
            + "belopp|kopbelopp|total|totalt|kop|purchase|sale)");
    private static final Pattern POSSIBLE_CURRENCY = Pattern.compile("(?:[se]{1,2}k|kr)");
    private static final Pattern PURCHASE = Pattern.compile("^kop(?: (?:ej|sek|nok))?$");
    private static final Pattern NON_AMOUNT = Pattern.compile("[^a-z0-9]");
    private static final Pattern SALE_DOCUMENT = Pattern.compile(
            "\\b(?:kassakvitto|kopkvitto|kontantfaktura|faktura|invoice|payment received|"
                    + "betalt belopp|betalt med|fakturanr|fakturanummer|invoice no|invoice number)\\b");
    private static final Pattern INSURANCE_OFFER = Pattern.compile("\\b(?:forlangningserbjudande|insurance renewal offer)\\b");
    private static final Pattern INSURANCE_DETAILS = Pattern.compile(
            "\\b(?:forsakringsnummer|forsakringsperiod|forsakringsbevis|ars premie|arspremie|insurance policy)\\b");
    private static final Pattern INSPECTION_REPORT = Pattern.compile("\\b(?:besiktningsprotokoll|vehicle inspection report)\\b");
    private static final Pattern INSPECTION_RESULT = Pattern.compile(
            "\\b(?:besiktningsresultat|kontrollbesiktning|inspection result|roadworthiness)\\b");
    private static final Pattern SERVICE_A = Pattern.compile("\\bservice +a\\b");
    private static final Pattern SERVICE_B = Pattern.compile("\\bservice +b\\b");
    private static final Pattern SERVICE_DETAILS = Pattern.compile(
            "\\b(?:oljeservi(?:ce|ee)|underhallsservice|tillaggsomfattning|service checklist)\\b");
    private static final Pattern SERVICE_MILEAGE = Pattern.compile(
            "\\b(?:km +\\d{3,}|\\d{1,3}[ .]\\d{3} *km|\\d{4,7} *km|mileage|matarstallning)\\b");
    private static final Pattern SERVICE_SCHEDULE = Pattern.compile("\\b(?:tillaggsomfattning|serviceblad)\\b");
    private static final Pattern SERVICE_A_DESCRIPTION = Pattern.compile("\\bservice +a *\\(oljeservi(?:ce|ee)\\b");
    private static final Pattern SERVICE_B_DESCRIPTION = Pattern.compile("\\bservice +b *\\(underhallsservice\\b");
    private static final Pattern ORDER_HEADER = Pattern.compile("^order(?:nummer|nr)?(?: *[:#]| +[a-z0-9-]{2,})");
    private static final Pattern PACKING_FIELDS = Pattern.compile(
            "\\b(?:foljesedel|packing slip|delivery note)\\b|\\b(?:artikel|article) +(?:beskrivning|description) +(?:referens|reference)\\b");
    private static final Pattern SHIPPING_FIELDS = Pattern.compile("\\b(?:skicka till|ship to)\\b");
    private static final Pattern BILLING_FIELDS = Pattern.compile("\\b(?:fakturera till|bill to|fakturera ttll)\\b");

    /** A stopping hint for readable paperwork with no evidence of a purchase total. */
    static boolean isNonReceipt(String raw) {
        String text = ReceiptParser.key(raw);
        if (SALE_DOCUMENT.matcher(text).find()) return false;
        String[] lines = raw.split("\\n");
        // A completed transaction or printed amount due takes precedence over
        // a service or inspection schedule attached on the same sheet.
        for (String line : lines) {
            ReceiptMoney.Amount amount = ReceiptMoney.atEnd(line);
            if (amount == null) continue;
            String label = ReceiptParser.key(line.substring(0, amount.start));
            if (ReceiptTotals.labelScore(label) > 0 || ReceiptTotals.isTenderLabel(label)) return false;
        }
        if (INSURANCE_OFFER.matcher(text).find() && INSURANCE_DETAILS.matcher(text).find()) return true;
        if (INSPECTION_REPORT.matcher(text).find() && INSPECTION_RESULT.matcher(text).find()) return true;
        if (SERVICE_A.matcher(text).find() && SERVICE_B.matcher(text).find()
                && SERVICE_DETAILS.matcher(text).find()
                && (SERVICE_MILEAGE.matcher(text).find() || SERVICE_SCHEDULE.matcher(text).find()
                && SERVICE_A_DESCRIPTION.matcher(text).find() && SERVICE_B_DESCRIPTION.matcher(text).find())) return true;
        boolean order = false;
        for (String line : lines) {
            if (ORDER_HEADER.matcher(ReceiptParser.key(line)).find()) { order = true; break; }
        }
        return order && (PACKING_FIELDS.matcher(text).find()
                || SHIPPING_FIELDS.matcher(text).find() && BILLING_FIELDS.matcher(text).find());
    }

    static ReceiptDocument detect(List<String> keys) {
        int terminal = 0, receipts = 0, markers = 0;
        boolean disclaimer = false;
        for (String row : keys) {
            if (ITEMIZED.matcher(row).find()) return RECEIPT;
            if (TERMINAL.matcher(row).find()) terminal++;
            if (DISCLAIMER.matcher(row).find()) disclaimer = true;
            if (WATERMARK_RECEIPT.matcher(row).find()) receipts++;
            if (WATERMARK_EJ.matcher(row).find()) markers |= 1;
            if (WATERMARK_PA.matcher(row).find()) markers |= 2;
            if (WATERMARK_KOP.matcher(row).find()) markers |= 4;
        }
        return terminal >= 2 && (disclaimer || receipts >= 1 && markers == 7) ? CARD_SLIP : RECEIPT;
    }

    static ReceiptTotals.Result cardTotal(List<ReceiptLayout.Row> rows, List<String> keys) {
        Long total = null;
        ScanEvidence evidence = null;
        int index = rows.size();
        boolean uncertain = false, conflict = false, confirmed = false, declined = false;
        for (String row : keys) {
            confirmed |= APPROVED.matcher(row).find();
            declined |= VOID.matcher(row).find();
        }
        if (declined) return new ReceiptTotals.Result(null, index, null, "The card payment was not completed.", false);
        for (int i = 0; i < rows.size(); i++) {
            ReceiptLayout.Row row = rows.get(i);
            ReceiptMoney.Amount amount = ReceiptMoney.atEnd(row.text);
            if (amount == null) continue;
            String label = NON_AMOUNT.matcher(ReceiptParser.key(row.text.substring(0, amount.start))).replaceAll("");
            boolean explicit = CARD_AMOUNT.matcher(label).matches();
            if (!explicit && i > 0 && confirmed && POSSIBLE_CURRENCY.matcher(label).matches()
                    && PURCHASE.matcher(keys.get(i - 1)).matches() && ReceiptParser.close(rows.get(i - 1), row, 2.8f)) {
                // A receipt can print KÖP over a currency and amount, with the S of SEK faded.
                explicit = true;
            }
            if (!explicit) continue;
            if (total != null && total != amount.minor) {
                conflict = true;
                continue;
            }
            total = amount.minor;
            evidence = row.evidence(amount.start, amount.end);
            index = Math.min(index, i);
            uncertain = !confirmed;
        }
        if (conflict) return new ReceiptTotals.Result(null, index, evidence, "Conflicting card purchase amounts.", false);
        return new ReceiptTotals.Result(total, index, evidence, total == null ? "Card purchase amount missing."
                : uncertain ? "Check that the card payment was approved." : "", false);
    }
}

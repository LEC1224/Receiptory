package se.lecani.Receiptory;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Interpret geometry, printed fields and receipt sections independently of OCR. */
final class ReceiptParser {
    static final String LINE_SUM_MISMATCH = "The line amounts do not add up to the printed total.";
    private static final Pattern SWEDISH = Pattern.compile(
            "\\b(?:sek|kvitto|moms|kassakvitto|att betala|org[. ]*nr|oresavrundning)\\b");
    private static final Pattern SUBTOTAL = Pattern.compile(
            "^(?:(?:\\d{1,4} +)?sub[- ]?total|delsumma|nettosumma|bruttosumma|(?:summa|totalt?) (?:netto|exkl(?:usive)? moms)|"
                    + "exkl(?:usive)? moms|"
                    + "sales tax|tax(?: added)?|vat added|moms tillkommer|(?:service|sv) charge|tip|dricks)\\b");
    private static final Pattern VAT_TABLE = Pattern.compile(
            "^(?:(?:moms(?:specifikation|\\s*%)?|vat(?: breakdown|\\s*%)?|mva)\\b.*"
                    + "\\b(?:netto|brutto|net|gross|underlag|grunnlag|belopp)\\b|"
                    + "(?:moms|vat|mva)\\s*%.*|momsspecifikation\\b.*|"
                    + "gst\\s*(?:summary|analysis|[-:]+\\s*rate)\\b.*)");
    private static final Pattern INCLUDED_TAX = Pattern.compile(
            "^(?:(?:(?:varav|darav|herav)\\s+)?(?:moms|mva|mervardesskatt|vat)(?!\\s+(?:tillkommer|added)\\b)|"
                    + "(?:tax|sales tax)\\b.*\\b(?:included|inclusive|inkl)\\b)");
    private static final Pattern NET_SUBTOTAL = Pattern.compile(
            "^(?:(?:\\d{1,4} +)?sub[- ]?total|delsumma|nettosumma|bruttosumma|(?:summa|totalt?) (?:netto|exkl(?:usive)?)|"
                    + "exkl(?:usive)?[. ]+moms)\\b");
    private static final Pattern TAX_CODE_ROW = Pattern.compile("^(?:se|vat)\\s*\\d{1,2}%?$");
    private static final Pattern SAVINGS_INFO = Pattern.compile(
            "^(?:fr\\s*an +\\d[\\d., ]+ +till\\b|(?:summer\\s*i\\s*ng|sammanstallning) +(?:av +)?rabatter\\b|"
                    + "erhallen rabatt\\b|total (?:discount|rabatt)\\b|summa rabatter\\b|"
                    + "bonusgrundande\\b|som klubbmedlem\\b|ordinarie pris\\b)");
    private static final Pattern DISCOUNT_SUMMARY = Pattern.compile(
            "^(?:erhallen rabatt|total (?:discount|rabatt)|summa rabatter)\\s*[:=]?$");
    private static final Pattern OFFER_PRICE_CHANGE = Pattern.compile("^fr\\s*an +\\d[\\d., ]+ +till\\s*$");
    private static final Pattern COUNT_UNIT = Pattern.compile("^(\\d{1,4})\\s+(artik(?:el|lar)|st|stk|pcs)\\s+(?:a|@|x)$");
    private static final Pattern PRODUCT_VARIANT = Pattern.compile(
            "^(?:\\d{1,3} *-? *(?:pack|packning|st)|x{1,3}[sl]|xs|s|m|l|small|medium|large|"
                    + "extra (?:small|large)|storlek +[a-z0-9]{1,5})$");
    private static final Pattern QUANTITY_HEADER = Pattern.compile("\\b(?:qty|quantity|antal)\\b");
    private static final Pattern PAYMENT = Pattern.compile(
            "^(?:cash|kontant|change|vaxel|visa|mastercard|amex|kortkop|card payment|kortbetalning|"
                    + "bankkort|mottaget|kop|purchase|kontokort|betalt|paid by|payment method|tendered|"
                    + "betalmedel|betalsatt|payment details|swish)\\b");
    private static final Pattern PAYMENT_LABEL = Pattern.compile(
            "^(?:card|credit|debit|kort|betalkort|payment)(?: payment| purchase)?$");
    private static final Pattern META = Pattern.compile(
            "^(?:org[. ]*nr|momsnr|vat no|vat id|tel|telefon|datum|date|time|tid|kassor|kassa|"
                    + "kvittonr|kvitto nr|receipt(?: no| number)?|terminal|ref|reference|referens|"
                    + "butiksnr|store (?:no|number)|cashier|transaction|transaktion|tack|thank you|"
                    + "customer|kund(?:nr)?|member(?:ship)?|medlem(?:snr|snummer)?|loyalty|points|poang\\w*|"
                    + "org\\.?|butik|totalt? \\d+ varor|antal artiklar|spara kvittot|du betjanades|"
                    + "authorization|auth code|a id|aid|tvr|tsi|rrn|order(?:nr)?|table|bord|"
                    + "total savings|du sparade|oppen(?:t)? alla|start sjalvskanning|slut sjalvskanning|"
                    + "medlemsnummer|digitala kvitton|villkor|kontaktuppgifter)\\b");
    private static final Pattern ITEM_HEADER = Pattern.compile(
            "^(?:(?:article|artikel|vara|varor|description|beskrivning|item|items|produkt)\\s+"
                    + "(?:pris|price|amount|[bte]elopp|qty|antal|quantity)\\b|"
                    + "(?:qty|quantity) +(?:item|description) +(?:price|amount|total)\\b|"
                    + "(?:description|items|varor|artiklar|produkter|article|artikel)$)");
    private static final Pattern RECEIPT_HEADING = Pattern.compile(
            "^(?:kvitto|kassa[ -]?kvitto|kop[ -]?kvitto|receipt|sales receipt)$");
    private static final Pattern ITEM_COUNT = Pattern.compile(
            "^t[o0a]t[ae][l1i]t?\\s*\\d{1,5}\\s+varor\\b");
    private static final Pattern ITEM_END = Pattern.compile("\\b(?:slut\\s*s\\s*jalvskanning|antal artiklar)\\b");
    private static final Pattern SELF_SCAN = Pattern.compile("\\b(?:start|slut)\\s*s\\s*jalvskanning\\b");
    private static final Pattern WEB = Pattern.compile("\\b(?:https?://|www\\.|[a-z0-9-]+\\.(?:se|com|org|net)\\b)");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern DROPPED_DECIMAL = Pattern.compile("(?<!\\d)\\d{2,6}(?: \\d{2})?$");
    private static final Pattern ITEM_DECIMAL = Pattern.compile("[-−+]? *\\d+[.,] *\\d{2}");
    private static final Pattern RUPIAH_COUNTED_ROW = Pattern.compile("^(\\d{1,3})\\s+(.+)$");
    private static final Pattern RUPIAH_TAX = Pattern.compile("^(?:pb[ -]?[1i]|ppn|pajak)(?: +\\d{1,2}(?:[.,]\\d{1,2})? *%)?$|"
            + "^\\d{1,2}(?:[.,]\\d{1,2})? *% +pb[ -]?[1i]$");
    private static final Pattern RUPIAH_FEE = Pattern.compile("^(?:service(?: (?:charge|chrg))?|biaya layanan)$");
    private static final Pattern RUPIAH_SUBTOTAL = Pattern.compile("^(?:su[b8s] ?t[o08]?[tf][a4]?[li1]|subttl)$");

    private ReceiptParser() {}

    static ReceiptExtraction parse(List<ReceiptLayout.Word> words, Locale locale) {
        List<ReceiptLayout.Row> rows = ReceiptLayout.rows(words);
        List<String> keys = new ArrayList<>(rows.size());
        StringBuilder raw = new StringBuilder();
        for (ReceiptLayout.Row row : rows) {
            if (raw.length() > 0) raw.append('\n');
            raw.append(row.text);
            keys.add(key(row.text));
        }
        String document = key(raw.toString());
        boolean rupiah = ReceiptCurrency.rupiahFormat(rows, document, locale);
        int headerEnd = headerEnd(rows, keys, rupiah);
        boolean swedish = SWEDISH.matcher(document).find() || "sv".equals(locale.getLanguage());
        boolean cardSlip = ReceiptDocument.detect(keys) == ReceiptDocument.CARD_SLIP;
        ReceiptMerchant.Match merchant = ReceiptMerchant.resolve(rows, keys, headerEnd);
        ReceiptDate.Result date = ReceiptDate.find(rows, keys, document, locale, headerEnd);
        ReceiptTotals.Result total = cardSlip ? ReceiptDocument.cardTotal(rows, keys) : ReceiptTotals.find(rows, keys, rupiah);
        Items items = cardSlip ? new Items() : findItems(rows, keys, headerEnd, total, swedish, false, rupiah);
        if (!rupiah && !cardSlip && total.corroborated && total.issue.isEmpty()) {
            items.recoverDiscount(rows, total);
            if (!items.reconciles(total.minor) && items.charged >= 3) {
                Items withDecimal = findItems(rows, keys, headerEnd, total, swedish, true, false);
                if (withDecimal.recoveredDecimals == 1 && withDecimal.charged == items.charged + 1
                        && withDecimal.reconciles(total.minor)) items = withDecimal;
            }
        }
        if (!rupiah && !cardSlip && !items.reconciles(total.minor) && (total.issue.isEmpty() || total.minor == null
                && total.issue.equals("Purchase total missing."))) {
            ReceiptInvoiceTable.Result invoice = ReceiptInvoiceTable.recover(words, document, total.minor);
            if (invoice != null) {
                items = new Items();
                for (ReceiptItem item : invoice.items) items.add(item);
                total = new ReceiptTotals.Result(invoice.total, total.index, invoice.evidence, "", true);
            }
        }
        ReceiptCurrency.Result currency = ReceiptCurrency.detect(rows, document, total, rupiah);
        boolean reconciles = cardSlip || items.reconciles(total.minor);
        if (cardSlip && merchant.id.isEmpty() && !ReceiptMerchant.companyName(key(merchant.name))) {
            merchant = new ReceiptMerchant.Match("", "", "", null, "Merchant missing from card slip.");
        }

        Map<ReceiptExtraction.Field, ScanEvidence> evidence = new EnumMap<>(ReceiptExtraction.Field.class);
        Map<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);
        field(ReceiptExtraction.Field.MERCHANT, merchant.evidence, merchant.issue, evidence, issues);
        field(ReceiptExtraction.Field.DATE, date.evidence, date.issue, evidence, issues);
        field(ReceiptExtraction.Field.TOTAL, total.evidence, total.issue, evidence, issues);
        field(ReceiptExtraction.Field.CURRENCY, currency.evidence, currency.issue, evidence, issues);
        ScanEvidence uncertain = null;
        String itemIssue = "";
        for (ReceiptItem item : items.rows) {
            if (!item.reviewReason.isEmpty()) {
                uncertain = item.evidence.isEmpty() ? null : item.evidence.get(0);
                itemIssue = item.reviewReason;
                break;
            }
        }
        if (!reconciles) {
            itemIssue = items.rows.isEmpty() ? "No purchase lines found." : total.minor == null
                    ? "The line amounts cannot be checked without a total."
                    : LINE_SUM_MISMATCH;
        }
        field(ReceiptExtraction.Field.ITEMS, uncertain, itemIssue, evidence, issues);
        return new ReceiptExtraction(merchant.name, date.value, total.minor, raw.toString(), items.rows,
                !reconciles, merchant.id, merchant.branch, evidence, issues, total.corroborated, cardSlip, date.occurrences,
                currency.code);
    }

    private static void field(ReceiptExtraction.Field field, ScanEvidence source, String issue,
                              Map<ReceiptExtraction.Field, ScanEvidence> evidence,
                              Map<ReceiptExtraction.Field, String> issues) {
        if (source != null) evidence.put(field, source);
        if (!issue.isEmpty()) issues.put(field, issue);
    }

    private static int headerEnd(List<ReceiptLayout.Row> rows, List<String> keys, boolean rupiah) {
        for (int i = 0; i < rows.size(); i++) {
            String text = keys.get(i);
            if (ITEM_HEADER.matcher(text).find() || SELF_SCAN.matcher(text).find()
                    || itemEnd(text) || ReceiptTotals.labelScore(text) > 0 || PAYMENT.matcher(text).find()
                    || (itemAmount(rows.get(i), rupiah) != null && !metadata(text))) return i;
        }
        return rows.size();
    }

    private static boolean itemEnd(String text) {
        return ITEM_COUNT.matcher(text).find() || ITEM_END.matcher(text).find();
    }

    private static Items findItems(List<ReceiptLayout.Row> rows, List<String> keys, int headerEnd,
                                   ReceiptTotals.Result total, boolean swedish, boolean recoverDecimal, boolean rupiah) {
        Items items = new Items();
        int pendingName = -1;
        int previousItemRow = -1;
        boolean summary = false, terminal = false, quantityColumn = false;
        boolean quantityFirst = false;
        int skuCount = 0;
        for (int i = 0; i < total.index; i++) {
            String row = rows.get(i).text;
            ReceiptMoney.Amount amount = itemAmount(rows.get(i), rupiah);
            if (ReceiptLine.hasSkuPrefix(amount == null ? row : row.substring(0, amount.start).trim())) skuCount++;
        }

        // Include the last header row: it may be the beginning of a wrapped product.
        int start = Math.max(0, headerEnd - 1);
        if (start > 0 && COUNT_UNIT.matcher(keys.get(start)).matches()
                && close(rows.get(start - 1), rows.get(start), 2.5f)) start--;
        if (start > 0 && variantRow(keys.get(start)) && nameAboveVariant(rows, keys, start)) start--;
        for (int i = start; i < total.index; i++) {
            ReceiptLayout.Row row = rows.get(i);
            String text = keys.get(i);
            ReceiptMoney.Amount amount = itemAmount(row, rupiah);
            if (!rupiah && amount == null && quantityFirst) amount = ReceiptMoney.withGstCodeAtEnd(row.text);
            boolean repaired = false;
            if (amount == null && recoverDecimal && !summary && !terminal && i > start && i + 1 < total.index) {
                amount = amountWithoutDecimal(rows, i);
                repaired = amount != null;
            }
            String rawPrefix = amount == null ? row.text : row.text.substring(0, amount.start).trim();
            if (amount != null && !rupiah) rawPrefix = removeDuplicatePrice(rawPrefix, amount.minor);
            String prefixKey = key(rawPrefix);

            if (ITEM_HEADER.matcher(text).find() && QUANTITY_HEADER.matcher(text).find()) {
                quantityColumn = true;
                quantityFirst = text.startsWith("qty ") || text.startsWith("quantity ");
            }
            if (INCLUDED_TAX.matcher(prefixKey).find() && !isTaxTable(text)) {
                pendingName = -1;
                continue;
            }
            if (isTaxTable(text) || PAYMENT.matcher(text).find()
                    || PAYMENT_LABEL.matcher(prefixKey).matches() || ReceiptTotals.isTenderLabel(prefixKey, rupiah)) {
                terminal = !items.rows.isEmpty();
                pendingName = -1;
                continue;
            }
            if (SAVINGS_INFO.matcher(text).find()) continue;
            boolean totalLabel = ReceiptTotals.isTotalLabel(prefixKey, rupiah);
            boolean localSubtotal = rupiah && RUPIAH_SUBTOTAL.matcher(prefixKey).matches();
            if (SUBTOTAL.matcher(text).find() || localSubtotal || totalLabel || itemEnd(text)) {
                summary = !items.rows.isEmpty() || summary;
                pendingName = -1;
            }
            if (terminal || metadata(text) || NET_SUBTOTAL.matcher(prefixKey).find() || localSubtotal
                    || TAX_CODE_ROW.matcher(prefixKey).matches()
                    || ITEM_HEADER.matcher(text).find() || RECEIPT_HEADING.matcher(text).matches()
                    || SELF_SCAN.matcher(text).find()
                    || ReceiptDate.hasClock(text) || ReceiptDate.isNonPurchase(text) || totalLabel
                    || (amount == null && ReceiptDate.looksLikeDate(text))) {
                pendingName = -1;
                continue;
            }
            boolean detailOnly = !rupiah && amount != null && ReceiptLine.quantityOnly(row.text, amount.minor)
                    && ReceiptLine.hasName(row.text) && (pendingName < 0 || pendingName != i - 1);
            if (detailOnly) {
                if (previousItemRow >= 0 && previousItemRow == i - 1 && close(rows.get(i - 1), row, 2.5f)) {
                    items.continueQuantity(row.text, row.evidence());
                }
                pendingName = -1;
                continue;
            }
            if (amount == null) {
                if (!summary && pendingName >= 0 && pendingName >= i - 2 && i + 1 < total.index
                        && close(rows.get(pendingName), row, 4) && close(row, rows.get(i + 1), 2.5f)) {
                    Matcher count = COUNT_UNIT.matcher(text);
                    ReceiptLayout.Row next = rows.get(i + 1);
                    ReceiptMoney.Amount priced = ReceiptMoney.atEnd(next.text);
                    if (count.matches() && priced != null) {
                        ReceiptLayout.Row prior = rows.get(pendingName);
                        String unit = ReceiptLine.confirmUnitPrice(next.text.substring(0, priced.start),
                                new BigDecimal(count.group(1)), priced.minor);
                        if (unit != null && pendingName == i - 2
                                && !confirmsOfferUnit(prior, rows.get(i - 1), row, unit)) unit = null;
                        String name = unit == null ? null : prior.text + " " + count.group(1) + " "
                                + count.group(2) + " x " + unit;
                        if (name != null) {
                            List<ScanEvidence> evidence = Arrays.asList(prior.evidence(), row.evidence(),
                                    next.evidence(priced.start, priced.end));
                            ReceiptItem item = ReceiptLine.parse(name, priced, evidence, skuCount >= 2,
                                    swedish, false, quantityColumn, "");
                            if (item != null) {
                                items.add(item);
                                previousItemRow = ++i;
                                pendingName = -1;
                                continue;
                            }
                        }
                    }
                }
                pendingName = !summary && LETTER.matcher(text).find() && !ReceiptMerchant.location(text) ? i : -1;
                continue;
            }

            ReceiptItem.Kind kind = ReceiptLine.classify(ReceiptLine.classificationKey(prefixKey), amount.minor, summary);
            boolean localTax = rupiah && summary && RUPIAH_TAX.matcher(prefixKey).matches();
            boolean localFee = rupiah && summary && RUPIAH_FEE.matcher(prefixKey).matches();
            if (summary && !localTax && !localFee && (kind == ReceiptItem.Kind.PRODUCT || kind == ReceiptItem.Kind.RETURN
                    || kind == ReceiptItem.Kind.DEPOSIT)) {
                pendingName = -1;
                continue;
            }

            boolean continuation = ReceiptLine.quantityOnly(rawPrefix, amount.minor);
            boolean brokenQuantity = !continuation && ReceiptLine.startsWithPriceExpression(rawPrefix);
            List<ScanEvidence> source = new ArrayList<>(2);
            String tax = row.text.substring(amount.end).trim();
            String taxCode = tax.matches("[A-Fa-f0]") || (quantityFirst && ReceiptMoney.gstCode(tax)) ? tax : "";
            boolean localSplit = false;
            ReceiptMoney.Amount localPrefixAmount = rupiah && ReceiptMoney.printedRupiah(rawPrefix)
                    ? ReceiptMoney.rupiahAtEnd(rawPrefix) : null;
            boolean prefixIsRupiah = localPrefixAmount != null && localPrefixAmount.start == 0;
            if (rupiah && !summary && pendingName == i - 1 && pendingName >= 0
                    && close(rows.get(pendingName), row, 2.5f)) {
                ReceiptLayout.Row prior = rows.get(pendingName);
                if (prefixIsRupiah && localPrefixAmount.minor == amount.minor
                        && ReceiptMoney.printedRupiah(row.text.substring(amount.start))) {
                    rawPrefix = prior.text;
                    source.add(prior.evidence());
                    localSplit = true;
                    continuation = false;
                }
            }
            if (!rupiah && pendingName == i - 1 && pendingName >= 0 && close(rows.get(pendingName), row, 2.5f)) {
                ReceiptLayout.Row prior = rows.get(pendingName);
                String oneItem = !summary && ReceiptLine.hasSkuPrefix(prior.text)
                        && row.rightAt(amount.end - 1) > prior.left + 4 * row.height
                        ? ReceiptLine.repairOneItemMark(rawPrefix, amount.minor) : null;
                if (oneItem != null) rawPrefix = oneItem;
                if (!summary && row.rightAt(amount.end - 1) > prior.left + 2 * row.height
                        && Math.abs(row.left - prior.left) < row.height * 2) {
                    String articleName = prior.text;
                    List<ScanEvidence> articleEvidence = new ArrayList<>(4);
                    if (pendingName > start && pendingName - 1 > previousItemRow
                            && variantRow(keys.get(pendingName)) && nameAboveVariant(rows, keys, pendingName)) {
                        ReceiptLayout.Row first = rows.get(pendingName - 1);
                        articleName = first.text + " " + articleName;
                        articleEvidence.add(first.evidence());
                    }
                    articleEvidence.add(prior.evidence());
                    articleEvidence.add(row.evidence(0, amount.start));
                    articleEvidence.add(row.evidence(amount.start, amount.end));
                    ReceiptItem article = ReceiptLine.splitNamedArticle(articleName, rawPrefix, amount,
                            articleEvidence, taxCode);
                        if (article != null) {
                        items.add(article);
                        previousItemRow = i;
                        pendingName = -1;
                        continue;
                    }
                }
                if (!summary && brokenQuantity && i + 1 < total.index
                        && close(row, rows.get(i + 1), 2.5f)) {
                    ReceiptItem discounted = ReceiptLine.splitWeightedPromotion(prior.text, rawPrefix, amount,
                            rows.get(i + 1).text, Arrays.asList(prior.evidence(), row.evidence(0, amount.start),
                                    row.evidence(amount.start, amount.end)), taxCode);
                    if (discounted != null) {
                        items.add(discounted);
                        previousItemRow = i;
                        pendingName = -1;
                        continue;
                    }
                }
                String split = !summary && row.rightAt(amount.end - 1) > prior.left + 2 * row.height
                        ? ReceiptLine.splitPrice(prior.text, rawPrefix, amount.minor) : null;
                if (split != null) {
                    rawPrefix = split;
                    source.add(prior.evidence());
                    continuation = false;
                } else if ((continuation || brokenQuantity)
                        && row.rightAt(amount.end - 1) > prior.left + 2 * row.height) {
                    rawPrefix = (prior.text + " " + rawPrefix).trim();
                    source.add(prior.evidence());
                    continuation = false;
                } else if (!continuation && row.left - prior.left > row.height * 0.6f
                        && row.left - prior.left < row.height * 3 && kind == ReceiptItem.Kind.PRODUCT) {
                    rawPrefix = prior.text + " " + rawPrefix;
                    source.add(prior.evidence());
                }
            }
            pendingName = -1;
            if (continuation) continue;

            // Description confidence is independent of the OCR confidence in its amount.
            if (amount.start > 0 && !localSplit) source.add(row.evidence(0, amount.start));
            source.add(row.evidence(amount.start, amount.end));
            ReceiptItem item = null;
            if (quantityColumn && i + 1 < total.index && close(row, rows.get(i + 1), 2.5f)) {
                ReceiptLayout.Row next = rows.get(i + 1);
                item = ReceiptLine.namedArticle(rawPrefix, next.text, amount,
                        Arrays.asList(next.evidence(), row.evidence(amount.start, amount.end)), taxCode);
                if (item == null && quantityFirst && !summary && !metadata(keys.get(i + 1))
                        && !ReceiptMerchant.address(keys.get(i + 1)) && !hasLineAmount(next.text)
                        && next.left - row.left >= row.height * .45f) {
                    item = ReceiptLine.countedDescription(rawPrefix, next.text, amount,
                            Arrays.asList(next.evidence(), row.evidence(amount.start, amount.end)), taxCode);
                }
                if (item != null) i++;
            }
            if (item == null && (!ReceiptLine.hasName(rawPrefix) || prefixIsRupiah && !localSplit)) continue;
            if (localTax || localFee) {
                item = new ReceiptItem(rawPrefix, rawPrefix, localTax ? ReceiptItem.Kind.TAX : ReceiptItem.Kind.FEE,
                        null, "", null, amount.minor, "", "", source, "");
            } else if (item == null) {
                Matcher count = RUPIAH_COUNTED_ROW.matcher(rawPrefix);
                String name = rupiah && !summary && count.matches() && ReceiptLine.hasName(count.group(2))
                        ? count.group(1) + " x " + count.group(2) : rawPrefix;
                item = ReceiptLine.parse(name, amount, source, skuCount >= 2, swedish, summary, quantityColumn, taxCode);
            }
            if (item != null) {
                if (swedish && !summary && previousItemRow >= 0 && previousItemRow == i - 1
                        && close(rows.get(previousItemRow), row, 2.5f)) {
                    item = ReceiptLine.corroborateMultiBuy(items.rows.get(items.rows.size() - 1), item);
                }
                items.add(item);
                if (repaired) items.recoveredDecimals++;
                previousItemRow = i;
            }
        }
        return items;
    }

    private static ReceiptMoney.Amount itemAmount(ReceiptLayout.Row row, boolean rupiah) {
        if (!rupiah) return ReceiptMoney.itemAtEnd(row.text);
        ReceiptMoney.Amount amount = ReceiptMoney.rupiahAtEnd(row.text);
        if (amount == null || amount.start == 0) return amount;
        // A trailing bare number needs a distinct column. It may otherwise
        // be part of a product name, date, address or article number.
        String prefix = row.text.substring(0, amount.start);
        if (ReceiptMoney.printedRupiah(row.text.substring(amount.start))
                || (Math.abs(amount.minor) >= 10_000 && (prefix.endsWith("  ")
                || row.leftAt(amount.start) - row.rightAt(prefix.trim().length() - 1) > row.height * .85f))) return amount;
        return null;
    }

    private static boolean confirmsOfferUnit(ReceiptLayout.Row name, ReceiptLayout.Row offer,
                                             ReceiptLayout.Row count, String unit) {
        if (!close(name, offer, 2.5f) || !close(offer, count, 2.5f)
                || Math.abs(offer.left - name.left) > 3 * name.height) return false;
        ReceiptMoney.Amount advertised = ReceiptMoney.atEnd(offer.text);
        ReceiptMoney.Amount unitAmount = ReceiptMoney.exact(unit);
        return advertised != null && unitAmount != null && advertised.minor == unitAmount.minor
                && OFFER_PRICE_CHANGE.matcher(key(offer.text.substring(0, advertised.start))).matches();
    }

    private static boolean variantRow(String key) {
        return PRODUCT_VARIANT.matcher(key.replaceFirst(" *[|]{1,3}$", "").trim()).matches();
    }

    private static boolean nameAboveVariant(List<ReceiptLayout.Row> rows, List<String> keys, int variant) {
        ReceiptLayout.Row previous = rows.get(variant - 1), current = rows.get(variant);
        String key = keys.get(variant - 1);
        return Math.abs(previous.left - current.left) < current.height
                && close(previous, current, 1.6f) && key.length() >= 8 && key.length() <= 64
                && key.contains(" ") && LETTER.matcher(key).find() && !hasLineAmount(previous.text)
                && !metadata(key) && !ITEM_HEADER.matcher(key).find() && !PAYMENT.matcher(key).find()
                && !ReceiptDate.hasClock(key) && !ReceiptDate.looksLikeDate(key) && !ReceiptMerchant.location(key);
    }

    private static ReceiptMoney.Amount amountWithoutDecimal(List<ReceiptLayout.Row> rows, int index) {
        ReceiptLayout.Row row = rows.get(index);
        Matcher damaged = DROPPED_DECIMAL.matcher(row.text);
        if (!damaged.find() || damaged.start() < 3
                || !row.text.substring(0, damaged.start()).endsWith("  ")) return null;
        String digits = damaged.group().replace(" ", "");
        if (digits.length() < 3 || digits.length() > 6 || digits.charAt(0) == '0') return null;
        String label = row.text.substring(0, damaged.start()).trim();
        if (!LETTER.matcher(label).find() || ReceiptLine.looksLikeQuantity(label)
                || label.endsWith("+") || label.endsWith("-")
                || ReceiptLine.classify(key(label), 1, false) != ReceiptItem.Kind.PRODUCT) return null;
        float right = row.rightAt(damaged.end() - 1);
        // Both adjacent rows must put an intact decimal amount in this
        // column. This rejects descriptions ending in a model number or size.
        if (!alignedDecimal(rows.get(index - 1), row, right)
                || !alignedDecimal(rows.get(index + 1), row, right)) return null;
        return new ReceiptMoney.Amount(Long.parseLong(digits), damaged.start(), damaged.end());
    }

    private static boolean alignedDecimal(ReceiptLayout.Row neighbor, ReceiptLayout.Row row, float right) {
        ReceiptMoney.Amount amount = ReceiptMoney.itemAtEnd(neighbor.text);
        if (amount == null || amount.start < 3
                || !ITEM_DECIMAL.matcher(neighbor.text.substring(amount.start, amount.end).trim()).matches()) return false;
        return Math.abs(row.y - neighbor.y) <= 2.2f * Math.max(row.height, neighbor.height)
                && Math.abs(neighbor.rightAt(amount.end - 1) - right) <= row.height * 1.25f;
    }

    private static String removeDuplicatePrice(String prefix, long lineAmount) {
        while (!prefix.isEmpty()) {
            ReceiptMoney.Amount last = ReceiptMoney.atEnd(prefix);
            if (last == null || last.minor != lineAmount) return prefix;
            if (ReceiptLine.hasPriceExpression(prefix, lineAmount)) return prefix;
            String before = prefix.substring(0, last.start).trim();
            ReceiptMoney.Amount previous = ReceiptMoney.atEnd(before);
            if (previous == null && ReceiptLine.classify(ReceiptLine.classificationKey(key(before)), lineAmount, false)
                    != ReceiptItem.Kind.DISCOUNT) return prefix;
            prefix = before;
        }
        return prefix;
    }

    static boolean close(ReceiptLayout.Row previous, ReceiptLayout.Row current, float factor) {
        return current.y - previous.y <= Math.max(previous.height, current.height) * factor;
    }

    static boolean isTaxTable(String text) {
        return VAT_TABLE.matcher(text).find();
    }

    private static boolean metadata(String text) {
        return META.matcher(text).find() || WEB.matcher(text).find();
    }

    static boolean isIsoDate(String text) {
        return ReceiptDate.isIsoDate(text);
    }

    static boolean hasLineAmount(String text) {
        return ReceiptMoney.itemAtEnd(text) != null;
    }

    static String key(String text) {
        return MARKS.matcher(Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD))
                .replaceAll("").toLowerCase(Locale.ROOT).replaceAll("[\\s\\u00a0\\u202f]+", " ").trim();
    }

    private static final class Items {
        final List<ReceiptItem> rows = new ArrayList<>();
        long sum;
        int charged;
        int recoveredDecimals;

        void add(ReceiptItem item) {
            rows.add(item);
            if (item.kind.affectsTotal()) {
                sum += item.amountMinor;
                charged++;
            }
        }

        boolean reconciles(Long total) {
            return total != null && charged > 0 && sum == total;
        }

        void continueQuantity(String text, ScanEvidence source) {
            if (rows.isEmpty()) return;
            int index = rows.size() - 1;
            ReceiptItem previous = rows.get(index);
            ReceiptItem enriched = ReceiptLine.continueQuantity(previous, text, source);
            if (enriched != previous) rows.set(index, enriched);
        }

        void recoverDiscount(List<ReceiptLayout.Row> document, ReceiptTotals.Result total) {
            if (reconciles(total.minor) || charged < 2 || total.minor == null) return;
            ReceiptLayout.Row summary = null;
            ReceiptMoney.Amount saving = null;
            // A printed savings summary can follow the checkout total. Skip it
            // as a separate charge, but keep its amount available as evidence.
            for (int i = 0; i < Math.min(document.size(), total.index + 24); i++) {
                ReceiptLayout.Row row = document.get(i);
                ReceiptMoney.Amount candidate = ReceiptMoney.atEnd(row.text);
                if (candidate == null || candidate.minor <= 0
                        || !DISCOUNT_SUMMARY.matcher(key(row.text.substring(0, candidate.start))).matches()) continue;
                if (saving != null && candidate.minor != saving.minor) return;
                summary = row;
                saving = candidate;
            }
            if (saving == null) return;
            int index = -1;
            for (int i = 0; i < rows.size(); i++) {
                ReceiptItem item = rows.get(i);
                if (item.kind != ReceiptItem.Kind.DISCOUNT) continue;
                if (index >= 0 || item.amountMinor >= 0 || item.evidence.size() < 2) return;
                index = i;
            }
            if (index < 0) return;
            ReceiptItem item = rows.get(index);
            long corrected = -saving.minor;
            // Require a missing leading digit in an existing discount, a
            // separately printed value, and an exact reconciled receipt.
            String observed = Long.toString(-item.amountMinor);
            String printed = Long.toString(saving.minor);
            if (!item.evidence.get(item.evidence.size() - 1).text.trim().matches("[-−]?\\s*\\d{1,8}[.,]\\s*\\d{2}-?")
                    || printed.length() != observed.length() + 1 || !printed.endsWith(observed)
                    || sum - item.amountMinor + corrected != total.minor) return;
            List<ScanEvidence> evidence = new ArrayList<>(item.evidence);
            evidence.add(summary.evidence(saving.start, saving.end));
            rows.set(index, new ReceiptItem(item.name, item.rawName, item.kind, item.quantity,
                    item.quantityUnit, item.unitPriceMinor, corrected, item.sku, item.taxCode, evidence, ""));
            sum = total.minor;
        }
    }
}

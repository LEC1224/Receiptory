package se.lecani.Receiptory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse a physical purchase or adjustment row while keeping its charged amount authoritative. */
final class ReceiptLine {
    static final String CHECK_DESCRIPTION = "Check the product description.";
    static final String CHECK_QUANTITY = "Check the quantity and unit price.";
    static final String QUANTITY_DISAGREES = "Quantity and unit price do not match the line amount.";
    static final String CHECK_AMOUNT = "Check the line amount.";
    private static final String UNIT = "kg|g|lb|st|pcs|ea|5t|stk|artik(?:el|lar)";
    private static final Pattern QUANTITY_HEAD = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d.,])(\\d{1,5}(?:[.,] *\\d{1,3})?|[.,] *\\d{1,3}(?= *kg\\b))"
                    + "\\s*(" + UNIT + ")?\\s*(?:[x×*@à]|a\\s)\\s*");
    private static final Pattern PREFIX_COUNT = Pattern.compile("(?iu)^(\\d{1,3})\\s*[x×]\\s+(?=\\p{L})");
    private static final Pattern RATE_UNIT = Pattern.compile(
            "(?iu)(?:\\s*(?:/|per)\\s*|(?<=kr)\\s*)(" + UNIT + ")$");
    private static final Pattern DAMAGED_KG_RATE = Pattern.compile("(?iu)(?:krlk[g9s]|kr */ *k[9s])$");
    private static final Pattern PROMOTION_KG_RATE = Pattern.compile("(?iu)(\\d{1,5}[.,] *\\d{2}) *(?:kr *)?/ *kg$");
    private static final Pattern SPLIT_DECIMAL = Pattern.compile("^[+]?\\d{1,5} +\\d{2}(?: *kr)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DAMAGED_PRICE_DECIMAL = Pattern.compile(
            "(?iu)^\\d{1,5}[.,] *[0-9o][0-9o](?: *kr)?$");
    private static final Pattern PRICE_EXPRESSION_TAIL = Pattern.compile(
            "(?iu)^(?:[$€£]|(?:kr|sek)\\s*)?\\d[\\d .,'’]*(?:(?:kr|sek|eur|usd)\\b.*)?$");
    private static final Pattern COLUMN_QUANTITY = Pattern.compile("\\d{1,5}(?:[.,]\\d{1,3})?");
    private static final Pattern SKU = Pattern.compile(
            "(?i)^(?:([a-f])\\s+)?((?:\\d{2,5}-\\d{3,7}(?:-\\d{1,3})?)|\\d{5,14})\\s+(.+)$");
    private static final Pattern SEPARATED_SKU = Pattern.compile(
            "(?i)^(?:[a-f]\\s+)?(?:\\d{2,5}-\\d{3,7}(?:-\\d{1,3})?|\\d{5,14}) {2,}.*");
    private static final Pattern DISCOUNT = Pattern.compile(
            "^(?:(?:member|loyalty|item|coupon|store) discount|discount|rabatt|medlemsrabatt?|kupong|"
                    + "anvan(?:d[at]?|t)\\s+medlemserbjudande)\\b");
    private static final Pattern DAMAGED_DISCOUNT = Pattern.compile("^(?:rabat\\s+t|rabatti\\b|klubb\\s*p[re]is|klubbe?ris)");
    private static final Pattern COUNTED_DISCOUNT = Pattern.compile("^\\d{1,3}\\s*[*x]?\\s+");
    private static final Pattern DEPOSIT = Pattern.compile("^(?:pant(?: ?retur)?|deposit|pfand)\\b");
    private static final Pattern DEPOSIT_RETURN = Pattern.compile("^pant ?retur\\b");
    private static final Pattern LEADING_MARKS = Pattern.compile("^[*+•&]+\\s*(?:[+*•&]+\\s*)*");
    private static final Pattern COUPON_INFO = Pattern.compile(
            "\\b(?:bonus ?checke?|coupon code|kupongkod|loyalty voucher)\\b");
    private static final Pattern OFFER = Pattern.compile("\\b\\d{1,3}\\s+(?:for|for only)\\s+\\d");
    private static final Pattern DAMAGED_MULTIBUY = Pattern.compile(
            "^([a-z]{4,})(?: [a-z]{2,}){0,3} +(\\d{1,3}) *f *(\\d{1,5}[.,] *\\d{2}) *kr$");
    private static final Pattern FIRST_WORD = Pattern.compile("^[a-z]{4,}");
    private static final Pattern ROUNDING = Pattern.compile("^(?:rounding|oresavrundning|avrundning)\\b");
    private static final Pattern CHARGED_TAX = Pattern.compile(
            "^(?:(?:sales tax|tax(?: added)?|vat added|moms tillkommer|add gst)\\b|"
                    + "gst +(?:s\\.? *rate +)?[0-9]{1,2}(?:[.,][0-9]{1,2})? *%(?:$| ))");
    private static final Pattern CHARGED_FEE = Pattern.compile(
            "^(?:(?:service|sv) charge|environmental fee|miljoavgift|tip|dricks)\\b");
    private static final Pattern UNREADABLE = Pattern.compile("[?\\ufffd]|[\\p{L}][!|][\\p{L}]");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern ARTICLE_ID = Pattern.compile("(?iu)^art(?:\\.|ikel)?\\s*:?\\s*([a-z0-9-]{5,16})\\s+(.+)$");
    private static final Pattern INLINE_ARTICLE = Pattern.compile("(?iu)^([a-z]\\d{3,9})\\s+(.+)$");
    private static final Pattern ALPHANUMERIC_ARTICLE = Pattern.compile(
            "(?i)^([a-z]{2,8}(?:-[a-z0-9]{1,8}){1,3}) {2,}(.+)$");
    private static final Pattern SPLIT_BARCODE_PRICE = Pattern.compile("^(\\d{12,14}) {2,}(.+)$");
    private static final Pattern SPLIT_NUMBERED_PRICE = Pattern.compile(
            "(?iu)^(\\d{5,14})( +)(\\d{1,5} *(?:st|pcs|ea|stk)? *[x×*@].*)$");
    private static final Pattern DEPOSIT_DECIMAL_ARTIFACT = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])[.]([1-9]\\d{0,2} *st *[x×*@] *)");
    private static final Pattern ONE_ITEM_MARK = Pattern.compile("(?iu)^[il|] *([x×*@]) *(.+)$");
    private static final Pattern LOST_COUNT = Pattern.compile("(?iu)^[x×*] *(.+)$");
    private static final Pattern NAMED = Pattern.compile("(?iu)^(?:namn|name)\\s*:\\s*(.+)$");
    private static final Pattern BARE_QUANTITY = Pattern.compile("^(?:[1Il|] *[*x×@] *|[*x×@] *)?$");
    private static final Pattern COUNTED_ARTICLE = Pattern.compile("^([1-9][0-9]{0,2})(?: +([*xX]?[A-Z0-9]{2,9}))?$");

    private ReceiptLine() {}

    static boolean hasSkuPrefix(String text) {
        return SKU.matcher(text).matches();
    }

    static boolean damagedDescription(String text) {
        return UNREADABLE.matcher(text).find();
    }

    static boolean hasPriceExpression(String text, long lineAmount) {
        String normalized = DEPOSIT.matcher(ReceiptParser.key(LEADING_MARKS.matcher(text.trim()).replaceFirst(""))).find()
                ? DEPOSIT_DECIMAL_ARTIFACT.matcher(text).replaceFirst("$1") : text;
        Quantity value = quantity(normalized, lineAmount);
        return value != null && agrees(value.count, value.unitPrice, lineAmount);
    }

    static boolean quantityOnly(String raw, long amount) {
        String cleaned = raw.trim();
        if (cleaned.isEmpty()) return true;
        Quantity quantity = quantity(cleaned, amount);
        return quantity != null && quantity.start == 0;
    }

    static ReceiptItem parse(String rawName, ReceiptMoney.Amount amount, List<ScanEvidence> evidence,
                             boolean repeatedSku, boolean swedish, boolean summary, boolean quantityColumn, String trailingTaxCode) {
        String name = LEADING_MARKS.matcher(rawName.trim()).replaceFirst("").replaceAll("\\s*[:=]+$", "");
        String key = ReceiptParser.key(name);
        ReceiptItem.Kind kind = classify(key, amount.minor, summary);
        long lineAmount = amount.minor;
        if (kind == ReceiptItem.Kind.DISCOUNT && discount(key)) {
            lineAmount = -Math.abs(lineAmount);
        }
        if (kind == ReceiptItem.Kind.DEPOSIT && DEPOSIT_RETURN.matcher(key).find()) {
            lineAmount = -Math.abs(lineAmount);
        }
        String sku = "", taxCode = trailingTaxCode, review = "";
        BigDecimal quantity = null;
        String quantityUnit = "";
        Long unitPrice = null;

        if (kind == ReceiptItem.Kind.DISCOUNT) {
            Matcher counted = COUNTED_DISCOUNT.matcher(name);
            if (counted.find() && discount(ReceiptParser.key(name.substring(counted.end())))) {
                name = name.substring(counted.end());
            }
        }

        if (kind == ReceiptItem.Kind.PRODUCT || kind == ReceiptItem.Kind.RETURN || kind == ReceiptItem.Kind.DEPOSIT) {
            Matcher code = SKU.matcher(name);
            if (code.matches() && (repeatedSku || SEPARATED_SKU.matcher(name).matches())
                    && LETTER.matcher(code.group(3)).find()) {
                sku = code.group(2);
                if (code.group(1) != null) taxCode = code.group(1);
                name = code.group(3);
            }
            String expressionText = kind == ReceiptItem.Kind.DEPOSIT
                    ? DEPOSIT_DECIMAL_ARTIFACT.matcher(name).replaceFirst("$1") : name;
            Quantity expression = quantity(expressionText, lineAmount);
            if (!expressionText.equals(name) && expression != null && agrees(expression.count, expression.unitPrice, lineAmount)) {
                name = expressionText;
            } else if (!expressionText.equals(name)) {
                expression = null;
            }
            Matcher prefix = PREFIX_COUNT.matcher(name);
            if (expression != null && expression.start > 0 && LETTER.matcher(name.substring(0, expression.start)).find()) {
                quantity = expression.count;
                quantityUnit = expression.unit;
                unitPrice = expression.unitPrice;
                name = name.substring(0, expression.start).trim();
                if (!agrees(quantity, unitPrice, lineAmount)) review = QUANTITY_DISAGREES;
            } else {
                String[] columns = name.split(" {2,}");
                if (columns.length >= 3 && COLUMN_QUANTITY.matcher(columns[columns.length - 2]).matches()) {
                    ReceiptMoney.Amount unit = ReceiptMoney.exact(columns[columns.length - 1]);
                    BigDecimal count = decimal(columns[columns.length - 2]);
                    if (unit != null && count.signum() > 0 && (quantityColumn || agrees(count, unit.minor, lineAmount))) {
                        quantity = count;
                        unitPrice = unit.minor;
                        name = beforeColumns(columns, 2);
                        if (!agrees(quantity, unitPrice, lineAmount)) review = QUANTITY_DISAGREES;
                    }
                } else if (quantityColumn && columns.length >= 2
                        && COLUMN_QUANTITY.matcher(columns[columns.length - 1]).matches()) {
                    BigDecimal count = decimal(columns[columns.length - 1]);
                    if (count.signum() > 0) {
                        quantity = count;
                        name = beforeColumns(columns, 1);
                    }
                }
            }
            if (quantity == null && kind == ReceiptItem.Kind.PRODUCT && prefix.find()) {
                BigDecimal count = decimal(prefix.group(1));
                if (count.signum() > 0) {
                    quantity = count;
                    name = name.substring(prefix.end()).trim();
                }
            } else if (expression == null && looksLikeQuantity(name)) {
                review = CHECK_QUANTITY;
            }
        }

        if (kind == ReceiptItem.Kind.INFORMATION && amount.minor == 0 && COUPON_INFO.matcher(key).find()) {
            name = name.replaceFirst("^(?i)(?=[\\w-]*\\d)[\\w-]+\\s+", "");
        }

        name = name.replaceAll("\\s+", " ").trim();
        if (swedish && (kind == ReceiptItem.Kind.PRODUCT || kind == ReceiptItem.Kind.DEPOSIT)) {
            // Restore accents in a small set of complete, unambiguous words only.
            // Ambiguous substitutions and product specifications remain as printed.
            name = name.replaceAll("(?<!\\p{L})NOTTER(?!\\p{L})", "NÖTTER")
                    .replaceAll("(?<!\\p{L})TOMATSAS(?!\\p{L})", "TOMATSÅS");
        }
        if (review.isEmpty() && (kind == ReceiptItem.Kind.PRODUCT || kind == ReceiptItem.Kind.RETURN)) {
            // A separated quantity expression has already passed arithmetic checks.
            // Its OCR confidence should not be attributed to the product name.
            int descriptionSources = Math.max(0, evidence.size() - 1);
            if (descriptionSources == 2 && quantity != null && unitPrice != null
                    && quantityOnly(evidence.get(1).text, lineAmount)) descriptionSources--;
            if (UNREADABLE.matcher(name).find()
                    || lowConfidence(evidence.subList(0, descriptionSources))) {
                review = CHECK_DESCRIPTION;
            }
        }
        if (review.isEmpty() && kind.affectsTotal() && !evidence.isEmpty()) {
            ScanEvidence priceSource = evidence.get(evidence.size() - 1);
            if (priceSource.confidence != null && priceSource.confidence < .35f) review = CHECK_AMOUNT;
        }
        return LETTER.matcher(name).find() ? new ReceiptItem(name, rawName, kind, quantity, quantityUnit,
                unitPrice, lineAmount, sku, taxCode, evidence, review) : null;
    }

    static ReceiptItem.Kind classify(String key, long amount, boolean summary) {
        if (COUPON_INFO.matcher(key).find() && amount == 0) return ReceiptItem.Kind.INFORMATION;
        if (ROUNDING.matcher(key).find()) return ReceiptItem.Kind.ROUNDING;
        if (summary && CHARGED_TAX.matcher(key).find()) return ReceiptItem.Kind.TAX;
        if (summary && CHARGED_FEE.matcher(key).find()) return ReceiptItem.Kind.FEE;
        if (DEPOSIT.matcher(key).find()) return ReceiptItem.Kind.DEPOSIT;
        if (discount(key) || (amount < 0 && (OFFER.matcher(key).find()
                || DAMAGED_DISCOUNT.matcher(COUNTED_DISCOUNT.matcher(key).replaceFirst("")).find()))) {
            return ReceiptItem.Kind.DISCOUNT;
        }
        return amount < 0 ? ReceiptItem.Kind.RETURN : ReceiptItem.Kind.PRODUCT;
    }

    private static boolean discount(String key) {
        return DISCOUNT.matcher(key).find() || DISCOUNT.matcher(COUNTED_DISCOUNT.matcher(key).replaceFirst("")).find();
    }

    static String classificationKey(String key) {
        return LEADING_MARKS.matcher(key).replaceFirst("");
    }

    static boolean hasName(String text) {
        return LETTER.matcher(text).find();
    }

    static ReceiptItem namedArticle(String raw, String nameRow, ReceiptMoney.Amount amount,
                                    List<ScanEvidence> evidence, String taxCode) {
        Matcher id = ARTICLE_ID.matcher(raw);
        Matcher name = NAMED.matcher(nameRow);
        if (!id.matches() || !name.matches()) return null;
        String[] fields = id.group(2).trim().split(" {2,}");
        BigDecimal count = fields.length == 2 && COLUMN_QUANTITY.matcher(fields[0]).matches()
                ? decimal(fields[0]) : null;
        ReceiptMoney.Amount unit = fields.length == 2 ? ReceiptMoney.exact(fields[1]) : null;
        boolean verified = count != null && unit != null && agrees(count, unit.minor, amount.minor);
        String label = name.group(1).trim().replaceAll("\\s+", " ");
        String review = UNREADABLE.matcher(label).find() || lowConfidence(evidence.subList(0, 1))
                ? CHECK_DESCRIPTION : "";
        if (count != null && unit != null && !verified) review = QUANTITY_DISAGREES;
        return new ReceiptItem(label, raw + "\n" + nameRow, amount.minor < 0 ? ReceiptItem.Kind.RETURN : ReceiptItem.Kind.PRODUCT,
                verified ? count : null, "", verified ? unit.minor : null, amount.minor, id.group(1), taxCode, evidence, review);
    }

    static ReceiptItem countedDescription(String raw, String nameRow, ReceiptMoney.Amount amount,
                                          List<ScanEvidence> evidence, String taxCode) {
        Matcher id = COUNTED_ARTICLE.matcher(raw);
        if (!id.matches() || !ReceiptMoney.gstCode(taxCode) || !hasName(nameRow) || amount.minor <= 0
                || nameRow.length() > 80 || looksLikeQuantity(nameRow)) return null;
        String code = id.group(2) == null ? "" : id.group(2);
        if (!code.isEmpty() && code.chars().noneMatch(Character::isDigit)) return null;
        String label = nameRow.trim().replaceAll("\\s+", " ");
        String issue = damagedDescription(label) || lowConfidence(evidence.subList(0, 1)) ? CHECK_DESCRIPTION : "";
        return new ReceiptItem(label, raw + "\n" + nameRow, ReceiptItem.Kind.PRODUCT, decimal(id.group(1)), "",
                null, amount.minor, code, taxCode, evidence, issue);
    }

    static ReceiptItem continueQuantity(ReceiptItem item, String text, ScanEvidence source) {
        if (item.quantity != null || item.kind != ReceiptItem.Kind.PRODUCT) return item;
        Quantity value = quantity(text, item.amountMinor);
        if (value == null || value.start != 0 || !agrees(value.count, value.unitPrice, item.amountMinor)) return item;
        List<ScanEvidence> evidence = new ArrayList<>(item.evidence);
        evidence.add(Math.max(0, evidence.size() - 1), source);
        return new ReceiptItem(item.name, item.rawName + "\n" + text, item.kind, value.count, value.unit,
                value.unitPrice, item.amountMinor, item.sku, item.taxCode, evidence, item.reviewReason);
    }

    static ReceiptItem corroborateMultiBuy(ReceiptItem previous, ReceiptItem adjustment) {
        if (previous.kind != ReceiptItem.Kind.PRODUCT || adjustment.kind != ReceiptItem.Kind.RETURN
                || !previous.rawName.trim().startsWith("*") || previous.quantity == null
                || !previous.reviewReason.isEmpty() || previous.amountMinor <= 0 || adjustment.amountMinor >= 0) {
            return adjustment;
        }
        // A shortened Swedish "2 för … kr" can lose its middle letters.
        // Require the starred preceding purchase, matching name and count, and the exact saving.
        Matcher offer = DAMAGED_MULTIBUY.matcher(ReceiptParser.key(adjustment.name));
        Matcher product = FIRST_WORD.matcher(ReceiptParser.key(previous.name));
        if (!offer.matches() || !product.find() || !offer.group(1).startsWith(product.group())
                || previous.quantity.compareTo(new BigDecimal(offer.group(2))) != 0
                || previous.quantity.compareTo(BigDecimal.ONE) <= 0) return adjustment;
        ReceiptMoney.Amount advertised = ReceiptMoney.exact(offer.group(3));
        if (advertised == null || advertised.minor <= 0
                || previous.amountMinor + adjustment.amountMinor != advertised.minor) return adjustment;
        return new ReceiptItem(adjustment.name, adjustment.rawName, ReceiptItem.Kind.DISCOUNT,
                adjustment.quantity, adjustment.quantityUnit, adjustment.unitPriceMinor, adjustment.amountMinor,
                adjustment.sku, adjustment.taxCode, adjustment.evidence, adjustment.reviewReason);
    }

    static String splitPrice(String name, String pricePrefix, long amount) {
        String normalized = pricePrefix.trim();
        Quantity value = quantity(normalized, amount);
        if (value != null && value.start == 0 && agrees(value.count, value.unitPrice, amount)) return name + " " + normalized;
        ReceiptMoney.Amount unit = ReceiptMoney.atEnd(normalized);
        if (unit == null || !hasSkuPrefix(name)) return null;
        String marker = normalized.substring(0, unit.start).trim();
        if (BARE_QUANTITY.matcher(marker).matches() || COLUMN_QUANTITY.matcher(marker).matches()) {
            // Only the line amount is needed to recover an item. Do not infer a count
            // when a missing operator or digits make the quantity unreadable.
            if (COLUMN_QUANTITY.matcher(marker).matches()) {
                BigDecimal count = decimal(marker);
                if (agrees(count, unit.minor, amount)) return name + " " + marker + " x " + normalized.substring(unit.start);
            }
            return name;
        }
        // A damaged unit price such as 19.90 with a separate, aligned line amount
        // can still identify the product and its charged amount.
        return null;
    }

    static String repairOneItemMark(String pricePrefix, long amount) {
        Matcher mark = ONE_ITEM_MARK.matcher(pricePrefix.trim());
        if (!mark.matches() || amount <= 0) return null;
        ReceiptMoney.Amount unit = ReceiptMoney.exact(mark.group(2));
        return unit != null && unit.minor == amount ? "1 " + mark.group(1) + " " + mark.group(2) : null;
    }

    static String confirmUnitPrice(String raw, BigDecimal count, long lineAmount) {
        String text = raw.trim();
        if (DAMAGED_PRICE_DECIMAL.matcher(text).matches()) text = text.replace('o', '0').replace('O', '0');
        ReceiptMoney.Amount unit = ReceiptMoney.exact(text);
        return unit != null && unit.minor > 0 && agrees(count, unit.minor, lineAmount) ? text : null;
    }

    static ReceiptItem splitNamedArticle(String name, String columns, ReceiptMoney.Amount amount,
                                         List<ScanEvidence> evidence, String taxCode) {
        Matcher id = INLINE_ARTICLE.matcher(columns);
        if (!hasName(name) || looksLikeQuantity(name)) return null;
        boolean inline = id.matches();
        String code, priceColumns;
        if (inline) {
            code = id.group(1);
            priceColumns = id.group(2);
        } else {
            Matcher numeric = SPLIT_NUMBERED_PRICE.matcher(columns);
            Matcher barcode = SPLIT_BARCODE_PRICE.matcher(columns);
            Matcher segmented = ALPHANUMERIC_ARTICLE.matcher(columns);
            if (numeric.matches() && (numeric.group(2).length() >= 2 || numeric.group(1).length() >= 12)) {
                code = numeric.group(1);
                priceColumns = numeric.group(3);
            } else if (barcode.matches()) {
                code = barcode.group(1);
                priceColumns = barcode.group(2);
            } else if (segmented.matches() && hasName(name) && name.indexOf(' ') >= 0
                    && segmented.group(1).equals(segmented.group(1).toUpperCase(java.util.Locale.ROOT))) {
                code = segmented.group(1);
                priceColumns = segmented.group(2);
                inline = true; // A missing quantity is only recoverable for a numeric barcode.
            } else return null;
        }
        Quantity value = quantity(priceColumns, amount.minor);
        if (value == null && !inline && code.length() >= 12 && amount.minor > 0) {
            // A named row plus a separate barcode/price row sometimes loses
            // the digit before X. Retain the unit price and only recover a
            // positive integer count when the two printed prices prove it.
            Matcher missing = LOST_COUNT.matcher(priceColumns);
            if (!missing.matches()) return null;
            ReceiptMoney.Amount unit = ReceiptMoney.exact(missing.group(1));
            if (unit == null || unit.minor <= 0 || amount.minor % unit.minor != 0) return null;
            long count = amount.minor / unit.minor;
            if (count < 2 || count > 999) return null;
            value = new Quantity(BigDecimal.valueOf(count), "", unit.minor, 0);
        }
        if (value == null || value.start != 0 || !agrees(value.count, value.unitPrice, amount.minor)) return null;
        String label = name.trim().replaceAll("\\s*\\|{1,3}(?=\\s|$)", " ").replaceAll("\\s+", " ").trim();
        String issue = UNREADABLE.matcher(label).find() || lowConfidence(evidence.subList(0, evidence.size() - 2))
                ? CHECK_DESCRIPTION : "";
        return new ReceiptItem(label, name + "\n" + columns,
                amount.minor < 0 ? ReceiptItem.Kind.RETURN : ReceiptItem.Kind.PRODUCT,
                value.count, value.unit, value.unitPrice, amount.minor, code, taxCode, evidence, issue);
    }

    static ReceiptItem splitWeightedPromotion(String name, String expression, ReceiptMoney.Amount amount,
                                               String discount, List<ScanEvidence> evidence, String taxCode) {
        ReceiptMoney.Amount adjustment = ReceiptMoney.atEnd(discount);
        if (adjustment == null || amount.minor <= 0 || adjustment.minor == 0
                || Math.abs(adjustment.minor) >= amount.minor || !hasName(name) || looksLikeQuantity(name)) return null;
        String caption = ReceiptParser.key(discount.substring(0, adjustment.start));
        String product = ReceiptParser.key(name);
        if (product.length() < 5 || !caption.startsWith("rabatt:")) return null;
        caption = caption.substring("rabatt:".length()).trim();
        // The very next printed line must repeat the product's first word and
        // exactly the rate used above it. A generic voucher cannot do this.
        String first = product.split(" ", 2)[0];
        if (first.length() < 5 || !caption.startsWith(first + " ")) return null;
        Matcher discountedRate = PROMOTION_KG_RATE.matcher(caption);
        if (!discountedRate.find()) return null;
        ReceiptMoney.Amount rate = ReceiptMoney.exact(discountedRate.group(1));
        long net = amount.minor - Math.abs(adjustment.minor);
        Quantity value = quantity(expression, net);
        if (rate == null || value == null || value.start != 0 || !value.unit.equals("kg")
                || rate.minor != value.unitPrice || !agrees(value.count, value.unitPrice, net)) return null;
        String label = name.trim().replaceAll("\\s+", " ");
        String review = UNREADABLE.matcher(label).find() || lowConfidence(evidence.subList(0, 1))
                ? CHECK_DESCRIPTION : "";
        return new ReceiptItem(label, name + "\n" + expression, ReceiptItem.Kind.PRODUCT,
                value.count, value.unit, value.unitPrice, amount.minor, "", taxCode, evidence, review);
    }

    private static String beforeColumns(String[] columns, int count) {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < columns.length - count; i++) {
            if (i > 0) name.append("  ");
            name.append(columns[i]);
        }
        return name.toString();
    }

    static boolean looksLikeQuantity(String raw) {
        // Product sizes such as 30x22cm do not express unit-price arithmetic.
        Matcher expression = QUANTITY_HEAD.matcher(raw);
        while (expression.find()) {
            if (hasPriceTail(raw, expression)) return true;
        }
        return false;
    }

    static boolean startsWithPriceExpression(String raw) {
        Matcher expression = QUANTITY_HEAD.matcher(raw);
        return expression.lookingAt() && hasPriceTail(raw, expression);
    }

    private static boolean hasPriceTail(String raw, Matcher expression) {
        return expression.end() < raw.length() && (expression.group(2) != null
                || PRICE_EXPRESSION_TAIL.matcher(raw.substring(expression.end()).trim()).matches());
    }

    private static Quantity quantity(String raw, long lineAmount) {
        Matcher expression = QUANTITY_HEAD.matcher(raw);
        Quantity candidate = null;
        // A size such as "3 X 15" can appear before the actual "2 * 9.90".
        // The marker match ends before the price, so later markers are still visible.
        while (expression.find()) {
            String unit = expression.group(2);
            String countText = expression.group(1);
            BigDecimal count = decimal(countText.replace(" ", ""));
            if (count.signum() <= 0) continue;
            String priceText = raw.substring(expression.end()).trim();
            Matcher rate = RATE_UNIT.matcher(priceText);
            boolean repairedCount = countText.indexOf(' ') >= 0 || countText.startsWith(",") || countText.startsWith(".");
            if (repairedCount && !"kg".equalsIgnoreCase(unit)) continue;
            boolean repaired = "5t".equalsIgnoreCase(unit) || repairedCount;
            if (rate.find() && unit != null && unit.equalsIgnoreCase(rate.group(1))) {
                priceText = priceText.substring(0, rate.start()).trim();
            } else if ("kg".equalsIgnoreCase(unit)) {
                Matcher damaged = DAMAGED_KG_RATE.matcher(priceText);
                if (damaged.find()) {
                    priceText = priceText.substring(0, damaged.start()).trim();
                    repaired = true;
                }
            }
            ReceiptMoney.Amount price = ReceiptMoney.exact(priceText);
            if (price == null && SPLIT_DECIMAL.matcher(priceText).matches()) {
                price = ReceiptMoney.exact(priceText.replaceFirst(" +", "."));
                repaired = true;
            }
            if (price == null && DAMAGED_PRICE_DECIMAL.matcher(priceText).matches()) {
                price = ReceiptMoney.exact(priceText.replace('o', '0').replace('O', '0'));
                repaired = true;
            }
            if (price == null || price.minor < 0) continue;
            if (repaired && !agrees(count, price.minor, lineAmount)) continue;
            Quantity found = new Quantity(count, unit == null ? "" : "5t".equalsIgnoreCase(unit) ? "st" : unit.toLowerCase(java.util.Locale.ROOT),
                    price.minor, expression.start());
            if (agrees(count, price.minor, lineAmount)) return found;
            if (candidate == null) candidate = found;
        }
        return candidate;
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value.replace(',', '.'));
    }

    private static boolean agrees(BigDecimal quantity, long unitPrice, long lineAmount) {
        return quantity.multiply(BigDecimal.valueOf(unitPrice)).setScale(0, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(Math.abs(lineAmount))) == 0;
    }

    private static boolean lowConfidence(List<ScanEvidence> evidence) {
        for (ScanEvidence source : evidence) {
            if (source.confidence != null && source.confidence < .38f) return true;
        }
        return false;
    }

    private static final class Quantity {
        final BigDecimal count;
        final String unit;
        final long unitPrice;
        final int start;

        Quantity(BigDecimal count, String unit, long unitPrice, int start) {
            this.count = count;
            this.unit = unit;
            this.unitPrice = unitPrice;
            this.start = start;
        }
    }
}

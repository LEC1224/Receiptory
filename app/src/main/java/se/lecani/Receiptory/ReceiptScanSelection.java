package se.lecani.Receiptory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static se.lecani.Receiptory.ReceiptExtraction.Field.CURRENCY;
import static se.lecani.Receiptory.ReceiptExtraction.Field.DATE;
import static se.lecani.Receiptory.ReceiptExtraction.Field.MERCHANT;
import static se.lecani.Receiptory.ReceiptExtraction.Field.TOTAL;

/** Choose a complete reading, using receipt arithmetic to resolve OCR disagreements. */
final class ReceiptScanSelection {
    private static final Pattern PRODUCT_CODE = Pattern.compile(
            "^(?:([a-fA-F]) +)?(\\d{2,5} *- *\\d{3,7}(?: *- *\\d{1,3})?|\\d{5,14}) +(.+)$");
    private static final Pattern HYPHENATED_CODE = Pattern.compile(
            "^(?:[a-f] +)?([a-z0-9]{2,5} *- *\\d{3,7}(?: *- *\\d{1,3})?) +");
    private static final Pattern MEASUREMENT_NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?%?");
    private static final Pattern CLEAN_MEASUREMENT = Pattern.compile(
            "(?i)(\\d{1,4}(?:[.,]\\d{1,3})?(?: *[x×] *\\d{1,4}(?:[.,]\\d{1,3})?)?) *(ml|cl|dl|l|cm|mm|kg|g|m)$");
    private static final Pattern DAMAGED_DIMENSION_UNIT = Pattern.compile(
            "(?i)(\\d{1,4} *[x×] *\\d{1,4}) *(?:c|ca|cn|ma|mn)$");
    private static final Pattern DAMAGED_DECIMAL_UNIT = Pattern.compile("(\\d{1,3}[.,]\\d{1,2})1$");

    private ReceiptScanSelection() {}

    static boolean complete(ReceiptExtraction receipt) {
        return receipt.total != null && !receipt.merchant.isEmpty() && !receipt.date.isEmpty()
                && !receipt.itemsNeedReview && receipt.issues.isEmpty();
    }

    static ReceiptExtraction choose(List<ReceiptExtraction> readings) {
        return choose(readings, Collections.emptyList());
    }

    static ReceiptExtraction choose(List<ReceiptExtraction> readings, List<ReceiptItem> croppedQuantities) {
        ReceiptExtraction best = readings.get(0);
        for (ReceiptExtraction reading : readings) {
            if (quality(reading) > quality(best)) {
                best = reading;
            }
        }
        ReceiptExtraction backed = null;
        boolean backedConflict = false;
        for (ReceiptExtraction reading : readings) {
            if (reading.totalMinor == null || !reading.totalCorroborated) continue;
            if (backed != null && !reading.totalMinor.equals(backed.totalMinor)) backedConflict = true;
            if (backed == null || quality(reading) > quality(backed)) backed = reading;
        }
        if (!backedConflict && backed != null && (best.totalMinor == null
                || (!best.totalMinor.equals(backed.totalMinor) && best.itemsNeedReview))) {
            best = backed;
        }
        boolean totalConflict = backedConflict;
        boolean backedBest = backed != null && backed.totalMinor.equals(best.totalMinor);
        for (ReceiptExtraction reading : readings) {
            if (reading.totalMinor != null && best.totalMinor != null
                    && !reading.totalMinor.equals(best.totalMinor)) {
                if ((!backedBest && best.itemsNeedReview) || !reading.itemsNeedReview) totalConflict = true;
            }
        }
        Map<ReceiptExtraction.Field, ScanEvidence> sources = new EnumMap<>(ReceiptExtraction.Field.class);
        sources.putAll(best.evidence);
        Map<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);
        issues.putAll(best.issues);
        Set<String> text = new LinkedHashSet<>();
        text.add(best.rawText);
        if (totalConflict) {
            // Keep contradictory printed totals visible for review.
            for (ReceiptExtraction reading : readings) {
                if (reading != best && reading.totalMinor != null
                        && !reading.totalMinor.equals(best.totalMinor)) text.add(reading.rawText);
            }
            sources.remove(TOTAL);
            issues.put(TOTAL, "Different readings disagree on the total.");
        }
        ReceiptExtraction merchant = independentField(best, readings, MERCHANT, sources, issues, text);
        if (merchant.merchantId.isEmpty() && !merchant.merchant.isEmpty()) {
            merchant = preferClearOriginalMerchant(merchant, readings, sources, issues, text);
        }
        String dateIssue = issues.get(DATE);
        ReceiptExtraction date = chooseDate(best, readings, sources, issues, text);
        String currencyIssue = issues.get(CURRENCY);
        String currency = chooseCurrency(best, readings, sources, issues);
        List<ReceiptItem> items = corroboratedItems(best, readings, croppedQuantities, text);
        boolean arithmeticReview = best.itemsNeedReview || totalConflict;
        if (items != best.items && !arithmeticReview) refreshItemReview(items, sources, issues);
        if (best.itemsNeedReview && !totalConflict && backedBest
                && !issues.containsKey(TOTAL) && !issues.containsKey(CURRENCY)) {
            List<ReceiptItem> repaired = reconcileOneAmount(best, readings, items, text);
            if (repaired != items) {
                items = repaired;
                arithmeticReview = false;
                refreshItemReview(items, sources, issues);
            }
        }
        if (!totalConflict && merchant == best && date == best && items == best.items
                && Objects.equals(dateIssue, issues.get(DATE)) && currency.equals(best.currencyCode)
                && Objects.equals(currencyIssue, issues.get(CURRENCY))) return best;
        return new ReceiptExtraction(merchant.merchant, date.date, totalConflict ? null : best.totalMinor,
                joinedReadings(text), items, arithmeticReview,
                merchant.merchantId, merchant.branch, sources, issues, !totalConflict && best.totalCorroborated,
                best.cardSlip, date.dateOccurrences, currency);
    }

    private static String joinedReadings(Set<String> text) {
        StringBuilder raw = new StringBuilder();
        for (String reading : text) {
            if (raw.length() != 0) raw.append("\n\nAdditional reading:\n");
            raw.append(reading);
        }
        return raw.toString();
    }

    static void refreshItemReview(List<ReceiptItem> items,
                                          Map<ReceiptExtraction.Field, ScanEvidence> sources,
                                          Map<ReceiptExtraction.Field, String> issues) {
        sources.remove(ReceiptExtraction.Field.ITEMS);
        issues.remove(ReceiptExtraction.Field.ITEMS);
        for (ReceiptItem item : items) {
            if (item.reviewReason.isEmpty()) continue;
            issues.put(ReceiptExtraction.Field.ITEMS, item.reviewReason);
            if (!item.evidence.isEmpty()) sources.put(ReceiptExtraction.Field.ITEMS,
                    item.reviewReason.equals(ReceiptLine.CHECK_AMOUNT) ? amountEvidence(item) : item.evidence.get(0));
            break;
        }
    }

    /**
     * The discrepancy can choose between observed prices for a row. It cannot
     * propose a price, replace a missing product, or settle competing repairs.
     */
    private static List<ReceiptItem> reconcileOneAmount(ReceiptExtraction best, List<ReceiptExtraction> readings,
                                                         List<ReceiptItem> items, Set<String> text) {
        if (best.cardSlip || items.size() > 150) return items;
        long sum = 0;
        for (ReceiptItem item : items) if (item.kind.affectsTotal()) sum += item.amountMinor;
        long difference = best.totalMinor - sum;
        if (difference == 0) return items;
        RowCandidate repair = null;
        int index = -1;
        for (int i = 0; i < items.size(); i++) {
            ReceiptItem item = items.get(i);
            long corrected = item.amountMinor + difference;
            if (item.kind != ReceiptItem.Kind.PRODUCT || item.userEdited || item.amountMinor <= 0 || corrected <= 0
                    || !oneDifferentDigit(item.amountMinor, corrected)) continue;
            ScanEvidence originalPrice = amountEvidence(item);
            if (!printedAmount(originalPrice, item.amountMinor) || item.evidence.size() < 2) continue;
            ScanEvidence originalName = item.evidence.get(0);
            for (ReceiptExtraction reading : readings) {
                if (reading == best || reading.cardSlip || !Objects.equals(reading.totalMinor, best.totalMinor)
                        || reading.issues.containsKey(TOTAL) || reading.issues.containsKey(CURRENCY)
                        || !best.currencyCode.isEmpty() && !reading.currencyCode.isEmpty()
                        && !best.currencyCode.equals(reading.currencyCode)) continue;
                for (ReceiptItem candidate : reading.items) {
                    if (candidate.kind != item.kind || candidate.userEdited || candidate.amountMinor != corrected
                            || candidate.evidence.size() < 2 || !matchingDescription(item, candidate)) continue;
                    ScanEvidence price = amountEvidence(candidate);
                    ScanEvidence label = candidate.evidence.get(0);
                    if (!printedAmount(price, corrected) || price.pass.equals(originalPrice.pass)
                            || price.pass.isEmpty() || price.pass.equals("Combined") || confidence(price) < .50f
                            || !samePosition(originalPrice, price) || !samePosition(originalName, label)) continue;
                    if (index >= 0 && index != i) return items;
                    index = i;
                    if (repair == null || confidence(price) > repair.confidence) {
                        repair = new RowCandidate(candidate, reading, confidence(price));
                    }
                }
            }
        }
        if (repair == null) return items;
        return replaceAmount(items, index, repair.item.amountMinor, amountEvidence(repair.item),
                repair.reading.rawText, text);
    }

    static ReceiptExtraction withVerifiedPrice(ReceiptExtraction original, int index, long corrected,
                                                ScanEvidence price) {
        if (original.cardSlip || !original.itemsNeedReview || !original.totalCorroborated || original.totalMinor == null
                || original.issues.containsKey(TOTAL) || original.issues.containsKey(CURRENCY)
                || index < 0 || index >= original.items.size()) return original;
        Set<String> text = new LinkedHashSet<>();
        text.add(original.rawText);
        ReceiptItem item = original.items.get(index);
        if (item.kind != ReceiptItem.Kind.PRODUCT || item.userEdited || item.amountMinor <= 0 || corrected <= 0
                || !oneDifferentDigit(item.amountMinor, corrected) || !printedAmount(price, corrected)
                || !samePosition(amountEvidence(item), price)) return original;
        long sum = corrected - item.amountMinor;
        for (ReceiptItem line : original.items) if (line.kind.affectsTotal()) sum += line.amountMinor;
        if (sum != original.totalMinor) return original;
        List<ReceiptItem> items = replaceAmount(original.items, index, corrected, price,
                item.name + "  " + price.text, text);
        return revisedItems(original, items, joinedReadings(text));
    }

    private static List<ReceiptItem> replaceAmount(List<ReceiptItem> items, int index, long corrected,
                                                   ScanEvidence price, String raw, Set<String> text) {
        ReceiptItem original = items.get(index);
        List<ScanEvidence> evidence = new ArrayList<>(original.evidence);
        evidence.set(evidence.size() - 1, price);
        boolean quantityStillAgrees = original.quantity == null || original.unitPriceMinor == null
                || original.quantity.multiply(BigDecimal.valueOf(original.unitPriceMinor)).setScale(0, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(corrected)) == 0;
        String review = original.reviewReason.equals(ReceiptLine.CHECK_AMOUNT) ? "" : original.reviewReason;
        if (!quantityStillAgrees) review = ReceiptLine.CHECK_QUANTITY;
        if (quantityStillAgrees && review.equals(ReceiptLine.QUANTITY_DISAGREES)) review = "";
        ReceiptItem replacement = new ReceiptItem(original.name, original.rawName, original.kind,
                quantityStillAgrees ? original.quantity : null, quantityStillAgrees ? original.quantityUnit : "",
                quantityStillAgrees ? original.unitPriceMinor : null, corrected, original.sku, original.taxCode,
                evidence, review);
        List<ReceiptItem> result = new ArrayList<>(items);
        result.set(index, replacement);
        text.add(raw);
        return result;
    }

    private static ReceiptExtraction revisedItems(ReceiptExtraction original, List<ReceiptItem> items, String raw) {
        Map<ReceiptExtraction.Field, ScanEvidence> sources = new EnumMap<>(ReceiptExtraction.Field.class);
        sources.putAll(original.evidence);
        Map<ReceiptExtraction.Field, String> issues = new EnumMap<>(ReceiptExtraction.Field.class);
        issues.putAll(original.issues);
        refreshItemReview(items, sources, issues);
        return new ReceiptExtraction(original.merchant, original.date, original.totalMinor,
                raw, items, false, original.merchantId, original.branch, sources, issues,
                original.totalCorroborated, original.cardSlip, original.dateOccurrences, original.currencyCode);
    }

    static ReceiptExtraction withDescription(ReceiptExtraction base, int index, ScanEvidence first, ScanEvidence second) {
        if (base.cardSlip || base.itemsNeedReview || index < 0 || index >= base.items.size()) return base;
        ReceiptItem item = base.items.get(index);
        if (item.kind != ReceiptItem.Kind.PRODUCT || item.userEdited || item.evidence.size() < 2
                || !item.reviewReason.equals(ReceiptLine.CHECK_DESCRIPTION)) return base;
        ReceiptItem replacement = verifiedDescription(item, first, second, .56f, .52f);
        if (replacement == item) return base;
        List<ReceiptItem> items = new ArrayList<>(base.items);
        items.set(index, replacement);
        return revisedItems(base, items, base.rawText + "\n\nAdditional reading:\n" + first.text);
    }

    private static ReceiptItem verifiedDescription(ReceiptItem item, ScanEvidence first, ScanEvidence second,
                                                    float minimum, float secondMinimum) {
        ScanEvidence old = item.evidence.get(0);
        if (!samePosition(old, first) || confidence(first) < minimum
                || first.text.length() > 80 || ReceiptLine.damagedDescription(first.text)) return item;
        String name = first.text.replaceAll("\\s+", " ").trim();
        String sku = item.sku;
        Matcher code = PRODUCT_CODE.matcher(name);
        if (code.matches()) {
            String printed = code.group(2).replace(" ", "");
            if (!sku.isEmpty() && !sku.equals(printed)) return item;
            if (sku.isEmpty() && printed.indexOf('-') < 0) return item;
            sku = printed;
            name = code.group(3);
        } else if (!sku.isEmpty()) {
            // A label crop that misses an existing code may have missed the rest of the label too.
            return item;
        }
        String previous = normalizedLabel(item.name, item.sku.isEmpty());
        String proposed = normalizedLabel(name, false);
        if (previous.length() < 4 || proposed.length() < 4 || !ReceiptLine.hasName(name)) return item;
        boolean unchanged = previous.equals(proposed) && item.sku.equals(sku);
        if (unchanged && ReceiptLine.damagedDescription(item.name)) return item;
        if (!unchanged) {
            if (!samePosition(old, second) || confidence(second) < secondMinimum || first.pass.equals(second.pass)
                    || !observedLabel(first.text).equals(observedLabel(second.text))
                    || !protectedNumbers(withoutDamagedCode(item.name, item.sku.isEmpty())).equals(protectedNumbers(name))) {
                return item;
            }
            // A small glyph or spacing correction is plausible; changing the
            // identity of the product or its printed measurements is not.
            int distance = labelDistance(previous, proposed);
            if (distance > Math.min(3, Math.max(1, previous.length() / 6))) return item;
            if (item.sku.isEmpty() && !sku.isEmpty()) {
                Matcher damaged = HYPHENATED_CODE.matcher(ReceiptParser.key(item.name));
                if (!damaged.find() || !sku.equals(damaged.group(1).replace(" ", "")
                        .replace('a', '4').replace('o', '0').replace('l', '1').replace('i', '1')
                        .replace('s', '5').replace('b', '8'))) return item;
            }
        }
        // Keep original capitalization and formatting if the second read only confirms it.
        if (unchanged) name = item.name;
        List<ScanEvidence> evidence = new ArrayList<>(item.evidence);
        evidence.set(0, first);
        ScanEvidence price = amountEvidence(item);
        String issue = confidence(price) > 0 && confidence(price) < .35f ? ReceiptLine.CHECK_AMOUNT : "";
        return new ReceiptItem(name, item.rawName, item.kind, item.quantity, item.quantityUnit,
                item.unitPriceMinor, item.amountMinor, sku, item.taxCode, evidence, issue);
    }

    private static String cropLabel(String text) {
        return ReceiptParser.key(text).replaceAll("[^a-z0-9%]", "");
    }

    private static String observedLabel(String text) {
        Matcher code = PRODUCT_CODE.matcher(text.replaceAll("\\s+", " ").trim());
        // A tax column can be outside a crop while the SKU and the full description agree.
        return code.matches() ? cropLabel(code.group(2) + " " + code.group(3)) : cropLabel(text);
    }

    private static String normalizedLabel(String text, boolean stripDamagedCode) {
        return cropLabel(withoutDamagedCode(text, stripDamagedCode));
    }

    private static String withoutDamagedCode(String text, boolean strip) {
        String key = ReceiptParser.key(text);
        return strip ? HYPHENATED_CODE.matcher(key).replaceFirst("") : key;
    }

    private static List<String> protectedNumbers(String text) {
        List<String> result = new ArrayList<>();
        Matcher number = MEASUREMENT_NUMBER.matcher(text);
        while (number.find()) result.add(number.group().replace(',', '.'));
        return result;
    }

    private static int labelDistance(String old, String replacement) {
        int[] distance = new int[replacement.length() + 1];
        for (int i = 1; i < distance.length; i++) distance[i] = i;
        for (int i = 0; i < old.length(); i++) {
            int previous = distance[0]++;
            for (int j = 0; j < replacement.length(); j++) {
                int saved = distance[j + 1];
                distance[j + 1] = Math.min(Math.min(distance[j] + 1, saved + 1),
                        previous + (old.charAt(i) == replacement.charAt(j) ? 0 : 1));
                previous = saved;
            }
        }
        return distance[replacement.length()];
    }

    static boolean printedAmount(ScanEvidence evidence, long amount) {
        ReceiptMoney.Amount printed = evidence == null ? null : ReceiptMoney.exact(evidence.text.trim());
        return printed != null && printed.minor == amount;
    }

    static boolean oneDifferentDigit(long a, long b) {
        String first = Long.toString(a), second = Long.toString(b);
        if (first.length() != second.length()) return false;
        int changed = 0;
        for (int i = 0; i < first.length(); i++) if (first.charAt(i) != second.charAt(i)) changed++;
        return changed == 1;
    }

    private static String chooseCurrency(ReceiptExtraction best, List<ReceiptExtraction> readings,
                                         Map<ReceiptExtraction.Field, ScanEvidence> sources,
                                         Map<ReceiptExtraction.Field, String> issues) {
        String currency = best.currencyCode;
        for (ReceiptExtraction reading : readings) {
            ScanEvidence source = reading.evidence.get(CURRENCY);
            if (source == null || reading.currencyCode.isEmpty() || reading.issues.containsKey(CURRENCY)
                    || !Objects.equals(best.totalMinor, reading.totalMinor)) continue;
            if (!currency.isEmpty() && !currency.equals(reading.currencyCode)) {
                issues.put(CURRENCY, "Different readings disagree on the currency.");
                sources.remove(CURRENCY);
                return "";
            }
            currency = reading.currencyCode;
            sources.put(CURRENCY, source);
        }
        return currency;
    }

    private static ReceiptExtraction chooseDate(ReceiptExtraction best, List<ReceiptExtraction> readings,
                                                Map<ReceiptExtraction.Field, ScanEvidence> sources,
                                                Map<ReceiptExtraction.Field, String> issues, Set<String> text) {
        Map<String, DateObservation> dates = new LinkedHashMap<>();
        for (ReceiptExtraction reading : readings) {
            ScanEvidence source = reading.evidence.get(DATE);
            if (reading.date.isEmpty() || source == null || reading.issues.containsKey(DATE)
                    || !reading.cardSlip && best.cardSlip) continue;
            DateObservation group = dates.get(reading.date);
            if (group == null) {
                group = new DateObservation();
                dates.put(reading.date, group);
            }
            for (ScanEvidence occurrence : reading.dateOccurrences) {
                if (!occurrence.pass.isEmpty() && !occurrence.pass.equals("Combined")) group.passes.add(occurrence.pass);
                group.sources.add(occurrence);
            }
            int count = reading.dateOccurrences.size();
            group.occurrences = Math.max(group.occurrences, count);
            if (group.reading == null || count > group.reading.dateOccurrences.size()
                    || count == group.reading.dateOccurrences.size()
                    && confidence(source) > confidence(group.reading.evidence.get(DATE))) group.reading = reading;
        }
        if (dates.size() < 2) return independentField(best, readings, DATE, sources, issues, text);

        DateObservation winner = null, runner = null;
        for (DateObservation value : dates.values()) {
            if (winner == null || value.score() > winner.score()) { runner = winner; winner = value; }
            else if (runner == null || value.score() > runner.score()) runner = value;
        }
        ScanEvidence high = winner.reading.evidence.get(DATE), low = runner.reading.evidence.get(DATE);
        boolean aligned = false, abbreviated = false, reverseAbbreviated = false;
        for (ScanEvidence a : winner.sources) {
            for (ScanEvidence b : runner.sources) {
                if (!samePosition(a, b)) continue;
                aligned = true;
                abbreviated |= abbreviatedDate(b.text, a.text);
                reverseAbbreviated |= abbreviatedDate(a.text, b.text);
            }
        }
        // A card terminal can print the same date a second time. Match any
        // physical occurrence before comparing votes, so an unrelated invoice
        // or terminal date elsewhere on the page does not settle the conflict.
        boolean decisive = aligned && (winner.score() - runner.score() >= 2 || abbreviated);
        if (decisive) {
            if (winner.reading.date.equals(best.date)) return best;
            sources.put(DATE, high);
            issues.remove(DATE);
            text.add(winner.reading.rawText);
            return winner.reading;
        }
        if (!best.date.isEmpty()) {
            issues.put(DATE, "Different readings disagree on the purchase date.");
            text.add(winner.reading.rawText);
            text.add(runner.reading.rawText);
        }
        if (dates.size() == 2 && winner.score() == runner.score() && reverseAbbreviated) {
            issues.remove(DATE);
            sources.put(DATE, low);
            return runner.reading;
        }
        return best;
    }

    private static boolean abbreviatedDate(String shortText, String fullText) {
        java.util.regex.Matcher shortDate = ReceiptDate.isoComponents(shortText);
        java.util.regex.Matcher fullDate = ReceiptDate.isoComponents(fullText);
        if (!shortDate.find() || !fullDate.find() || !shortDate.group(1).equals(fullDate.group(1))) return false;
        return shortDate.group(3).length() == 1 && fullDate.group(3).length() == 2
                && fullDate.group(3).endsWith(shortDate.group(3)) && shortDate.group(4).equals(fullDate.group(4))
                || shortDate.group(4).length() == 1 && fullDate.group(4).length() == 2
                && fullDate.group(4).endsWith(shortDate.group(4)) && shortDate.group(3).equals(fullDate.group(3));
    }

    private static final class DateObservation {
        final Set<String> passes = new LinkedHashSet<>();
        final List<ScanEvidence> sources = new ArrayList<>();
        ReceiptExtraction reading;
        int occurrences;

        int score() {
            return Math.min(4, passes.size()) * 2 + Math.max(0, Math.min(3, occurrences - 1));
        }
    }

    private static List<ReceiptItem> corroboratedItems(ReceiptExtraction best,
                                                      List<ReceiptExtraction> readings,
                                                      List<ReceiptItem> croppedQuantities, Set<String> text) {
        List<ReceiptItem> items = best.items;
        for (int i = 0; i < best.items.size(); i++) {
            ReceiptItem original = best.items.get(i);
            if (original.kind != ReceiptItem.Kind.PRODUCT || original.userEdited || original.amountMinor <= 0) {
                continue;
            }
            ScanEvidence amount = amountEvidence(original);
            if (amount == null) continue;
            Set<String> passes = new LinkedHashSet<>();
            RowCandidate deposit = null, quantity = null;
            boolean quantityConflict = false;
            Map<String, ScanEvidence> labels = new LinkedHashMap<>();
            for (ReceiptExtraction reading : readings) {
                if (reading == best) continue;
                for (ReceiptItem candidate : reading.items) {
                    if (candidate.amountMinor != original.amountMinor) continue;
                    ScanEvidence candidateAmount = amountEvidence(candidate);
                    ScanEvidence label = candidate.evidence.isEmpty() ? null : candidate.evidence.get(0);
                    if (candidateAmount == null || label == null || label == candidateAmount
                            || label.pass.isEmpty() || label.pass.equals("Combined")
                            || !label.pass.equals(candidateAmount.pass) || !samePosition(amount, candidateAmount)) {
                        continue;
                    }
                    RowCandidate observed = new RowCandidate(candidate, reading, confidence(label));
                    if (candidate.kind == ReceiptItem.Kind.DEPOSIT && candidate.reviewReason.isEmpty()) {
                        passes.add(label.pass);
                        if (deposit == null || observed.confidence > deposit.confidence) deposit = observed;
                    } else if (candidate.kind == ReceiptItem.Kind.PRODUCT) {
                        if (candidate.reviewReason.isEmpty() && original.quantity == null
                                && validQuantity(candidate) && matchingDescription(original, candidate)) {
                            if (quantity != null && !sameQuantity(quantity.item, candidate)) quantityConflict = true;
                            if (quantity == null || observed.confidence > quantity.confidence) quantity = observed;
                        }
                        if (original.reviewReason.equals(ReceiptLine.CHECK_DESCRIPTION) && original.evidence.size() >= 2
                                && observed.confidence >= .40f && samePosition(original.evidence.get(0), label)
                                && !label.pass.equals(original.evidence.get(0).pass)) {
                            ScanEvidence prior = labels.get(label.pass);
                            if (prior == null || observed.confidence > confidence(prior)) labels.put(label.pass, label);
                        }
                    }
                }
            }
            // Alternate transforms are correlated, so only recover an explicitly observed label
            // on the same physical amount. Never change the charged value or add/remove a row.
            RowCandidate replacement = passes.size() >= 2 ? deposit : quantityConflict ? null : quantity;
            if (replacement != null || quantityConflict) {
                if (items == best.items) items = new ArrayList<>(items);
                if (replacement != null) {
                    items.set(i, replacement.item);
                    text.add(replacement.reading.rawText);
                } else {
                    items.set(i, new ReceiptItem(original.name, original.rawName, original.kind,
                            null, "", null, original.amountMinor, original.sku, original.taxCode,
                            original.evidence, "Different readings disagree on the quantity."));
                }
            } else {
                ReceiptItem verified = labels.isEmpty() ? original
                        : corroboratedDescription(original, new ArrayList<>(labels.values()));
                if (verified == original && !best.itemsNeedReview) verified = recoverPrintedMeasurement(original, readings);
                if (verified != original) text.add(verified.evidence.get(0).text);
                if (!best.itemsNeedReview && verified.quantity == null && !croppedQuantities.isEmpty()) {
                    ScanEvidence detail = corroboratedQuantity(original, amount, croppedQuantities);
                    if (detail != null) {
                        verified = ReceiptLine.continueQuantity(verified, detail.text, detail);
                        text.add(detail.text);
                    }
                }
                if (verified != original) {
                    if (items == best.items) items = new ArrayList<>(items);
                    items.set(i, verified);
                }
            }
        }
        return items;
    }

    private static ScanEvidence corroboratedQuantity(ReceiptItem original, ScanEvidence price,
                                                      List<ReceiptItem> croppedQuantities) {
        ScanEvidence detail = separateDetail(original);
        if (detail == null || original.sku.isEmpty() || !printedAmount(price, original.amountMinor)) return null;
        Set<String> passes = new LinkedHashSet<>();
        ReceiptItem verified = null;
        ScanEvidence best = null;
        for (ReceiptItem candidate : croppedQuantities) {
            if (candidate.kind != ReceiptItem.Kind.PRODUCT || candidate.amountMinor != original.amountMinor
                    || !original.sku.equals(candidate.sku) || !validQuantity(candidate)) continue;
            ScanEvidence candidatePrice = amountEvidence(candidate), explicit = separateQuantity(candidate);
            if (explicit == null || !printedAmount(candidatePrice, candidate.amountMinor)
                    || !samePosition(price, candidatePrice) || !samePosition(detail, explicit)
                    || !samePosition(original.evidence.get(0), candidate.evidence.get(0))) continue;
            if (verified != null && !sameQuantity(verified, candidate)) return null;
            verified = candidate;
            passes.add(explicit.pass);
            if (best == null || confidence(explicit) > confidence(best)) best = explicit;
        }
        return passes.size() >= 2 && best != null && confidence(best) >= .45f ? best : null;
    }

    private static ReceiptItem corroboratedDescription(ReceiptItem original, List<ScanEvidence> labels) {
        ReceiptItem verified = original;
        for (int a = 0; a < labels.size(); a++) {
            ScanEvidence first = labels.get(a);
            for (int b = a + 1; b < labels.size(); b++) {
                ScanEvidence second = labels.get(b);
                ScanEvidence reference = confidence(first) >= confidence(second) ? first : second;
                ScanEvidence other = reference == first ? second : first;
                ReceiptItem candidate = verifiedDescription(original, reference, other, .46f, .40f);
                if (candidate == original) continue;
                // Relax the second confidence threshold only when both readings
                // also see the same hyphenated article number.
                if (confidence(other) < .43f && candidate.sku.indexOf('-') < 0) continue;
                if (verified != original && (!cropLabel(verified.name).equals(cropLabel(candidate.name))
                        || !verified.sku.equals(candidate.sku))) return original;
                if (verified == original || confidence(reference) > confidence(verified.evidence.get(0))) {
                    verified = candidate;
                }
            }
        }
        return verified;
    }

    private static ReceiptItem recoverPrintedMeasurement(ReceiptItem original, List<ReceiptExtraction> readings) {
        if (original.evidence.size() != 2 || original.name.length() > 80 || original.amountMinor <= 0
                || !printedAmount(amountEvidence(original), original.amountMinor)) return original;
        Matcher damage = DAMAGED_DIMENSION_UNIT.matcher(original.name);
        String value, expectedUnit;
        int start;
        if (damage.find()) {
            value = compactMeasurement(damage.group(1));
            String suffix = ReceiptParser.key(original.name.substring(damage.end(1)));
            expectedUnit = suffix.startsWith("c") ? "cm" : "mm";
            start = damage.start();
        } else {
            damage = DAMAGED_DECIMAL_UNIT.matcher(original.name);
            if (!damage.find() || damage.start() == 0) return original;
            value = compactMeasurement(damage.group(1));
            expectedUnit = "l";
            start = damage.start();
        }
        String prefix = cropLabel(original.name.substring(0, start));
        if (prefix.length() < 5) return original;
        ScanEvidence best = null;
        String oldPass = original.evidence.get(0).pass;
        ScanEvidence currentAmount = amountEvidence(original);
        String restored = null;
        Set<String> passes = new LinkedHashSet<>();
        for (ReceiptExtraction reading : readings) {
            if (reading.cardSlip) continue;
            for (ReceiptItem candidate : reading.items) {
                if (candidate == original || candidate.kind != original.kind || candidate.amountMinor != original.amountMinor
                        || candidate.evidence.size() != 2 || !candidate.sku.equals(original.sku)) continue;
                ScanEvidence name = candidate.evidence.get(0), price = amountEvidence(candidate);
                if (name.pass.isEmpty() || name.pass.equals("Combined") || name.pass.equals(oldPass)
                        || !price.pass.equals(name.pass) || !printedAmount(price, original.amountMinor)
                        || confidence(name) < .58f || !samePosition(name, original.evidence.get(0))
                        || !samePosition(currentAmount, price)) continue;
                String observed = candidate.name.replaceFirst("[.]+$", "");
                Matcher clean = CLEAN_MEASUREMENT.matcher(observed);
                if (!clean.find() || !expectedUnit.equals(ReceiptParser.key(clean.group(2)))
                        || !value.equals(compactMeasurement(clean.group(1)))
                        || !prefix.equals(cropLabel(observed.substring(0, clean.start())))) continue;
                passes.add(name.pass);
                if (best == null || confidence(name) > confidence(best)) {
                    best = name;
                    restored = observed;
                }
            }
        }
        // Keep decimal-digit repairs stricter: a trailing 1 may be a real
        // fraction unless two other image transforms both show the unit.
        if (best == null || (passes.size() == 1 && (expectedUnit.equals("l") || confidence(best) < .74f
                || confidence(best) - confidence(original.evidence.get(0)) < .05f))) return original;
        return new ReceiptItem(restored, original.rawName, original.kind, original.quantity, original.quantityUnit,
                original.unitPriceMinor, original.amountMinor, original.sku, original.taxCode,
                java.util.Arrays.asList(best, amountEvidence(original)), original.reviewReason);
    }

    private static String compactMeasurement(String text) {
        return ReceiptParser.key(text).replace(" ", "").replace(',', '.').replace('×', 'x');
    }

    private static boolean validQuantity(ReceiptItem item) {
        return item.quantity != null && item.quantity.signum() > 0
                && item.unitPriceMinor != null && item.unitPriceMinor > 0
                && item.quantity.multiply(BigDecimal.valueOf(item.unitPriceMinor)).setScale(0, RoundingMode.HALF_UP)
                .compareTo(BigDecimal.valueOf(item.amountMinor)) == 0;
    }

    private static ScanEvidence separateQuantity(ReceiptItem item) {
        ScanEvidence detail = separateDetail(item);
        return detail != null
                && ReceiptLine.quantityOnly(detail.text, item.amountMinor)
                && ReceiptLine.hasPriceExpression(detail.text, item.amountMinor) ? detail : null;
    }

    private static ScanEvidence separateDetail(ReceiptItem item) {
        if (item.evidence.size() < 3) return null;
        ScanEvidence detail = item.evidence.get(item.evidence.size() - 2);
        return detail.pass.equals(amountEvidence(item).pass) && !detail.pass.isEmpty()
                && !detail.pass.equals("Combined") ? detail : null;
    }

    private static boolean sameQuantity(ReceiptItem a, ReceiptItem b) {
        return a.quantity.compareTo(b.quantity) == 0 && a.unitPriceMinor.equals(b.unitPriceMinor)
                && a.quantityUnit.equalsIgnoreCase(b.quantityUnit);
    }

    private static boolean matchingDescription(ReceiptItem original, ReceiptItem candidate) {
        if (!original.sku.isEmpty() && !candidate.sku.isEmpty()) return original.sku.equals(candidate.sku);
        String[] words = ReceiptParser.key(candidate.name).split("\\W+");
        String previous = " " + ReceiptParser.key(original.name).replaceAll("\\W+", " ") + " ";
        for (String word : words) if (word.length() >= 4 && previous.contains(" " + word + " ")) return true;
        return false;
    }

    private static final class RowCandidate {
        final ReceiptItem item;
        final ReceiptExtraction reading;
        final float confidence;

        RowCandidate(ReceiptItem item, ReceiptExtraction reading, float confidence) {
            this.item = item;
            this.reading = reading;
            this.confidence = confidence;
        }
    }

    static ScanEvidence amountEvidence(ReceiptItem item) {
        return item.evidence.isEmpty() ? null : item.evidence.get(item.evidence.size() - 1);
    }

    static boolean samePosition(ScanEvidence first, ScanEvidence second) {
        if (first == null || second == null) return false;
        float[] a = bounds(first.polygon()), b = bounds(second.polygon());
        if (a == null || b == null) return false;
        float overlapX = Math.min(a[2], b[2]) - Math.max(a[0], b[0]);
        float overlapY = Math.min(a[3], b[3]) - Math.max(a[1], b[1]);
        return overlapX >= 0.55f * Math.min(a[2] - a[0], b[2] - b[0])
                && overlapY >= 0.55f * Math.min(a[3] - a[1], b[3] - b[1]);
    }

    private static float[] bounds(float[] polygon) {
        if (polygon == null) return null;
        float left = polygon[0], right = left, top = polygon[1], bottom = top;
        for (int i = 2; i < polygon.length; i += 2) {
            left = Math.min(left, polygon[i]);
            right = Math.max(right, polygon[i]);
            top = Math.min(top, polygon[i + 1]);
            bottom = Math.max(bottom, polygon[i + 1]);
        }
        return left < right && top < bottom ? new float[]{left, top, right, bottom} : null;
    }

    private static ReceiptExtraction independentField(ReceiptExtraction best, List<ReceiptExtraction> readings,
                                                       ReceiptExtraction.Field field,
                                                       Map<ReceiptExtraction.Field, ScanEvidence> sources,
                                                       Map<ReceiptExtraction.Field, String> issues, Set<String> text) {
        String original = value(best, field);
        boolean canonicalUpgrade = field == MERCHANT && best.merchantId.isEmpty();
        if (!original.isEmpty() && !issues.containsKey(field) && !canonicalUpgrade) return best;
        ReceiptExtraction winner = null;
        String chosen = "";
        for (ReceiptExtraction reading : readings) {
            String candidate = value(reading, field);
            if (reading == best || candidate.isEmpty() || reading.issues.containsKey(field)
                    || reading.evidence.get(field) == null
                    || (field == MERCHANT && best.cardSlip && !reading.cardSlip)
                    || (canonicalUpgrade && !original.isEmpty() && reading.merchantId.isEmpty())) continue;
            if (winner != null && !chosen.equals(candidate)) return best;
            if (winner == null || confidence(reading.evidence.get(field)) > confidence(winner.evidence.get(field))) {
                winner = reading;
                chosen = candidate;
            }
        }
        if (winner == null) return best;
        sources.put(field, winner.evidence.get(field));
        issues.remove(field);
        text.add(winner.rawText);
        return winner;
    }

    private static ReceiptExtraction preferClearOriginalMerchant(ReceiptExtraction selected,
                                                                  List<ReceiptExtraction> readings,
                                                                  Map<ReceiptExtraction.Field, ScanEvidence> sources,
                                                                  Map<ReceiptExtraction.Field, String> issues,
                                                                  Set<String> text) {
        ScanEvidence current = selected.evidence.get(MERCHANT);
        if (current == null || current.pass.equals("Original") || current.confidence == null) return selected;
        String old = cropLabel(selected.merchant);
        String tail = merchantTail(selected.merchant);
        if (old.length() < 8 || tail.length() < 4) return selected;
        // A leading dash attached to a word can be part of a damaged first glyph.
        // Require a larger confidence gain before preferring the original in that case.
        boolean damagedStart = selected.merchant.matches("^[-–—]\\p{L}.*");
        float minimum = damagedStart ? .80f : .82f;
        float gain = damagedStart ? .12f : .05f;
        for (ReceiptExtraction reading : readings) {
            ScanEvidence original = reading.evidence.get(MERCHANT);
            if (original == null || !original.pass.equals("Original") || reading.cardSlip != selected.cardSlip
                    || !reading.merchantId.isEmpty() || reading.issues.containsKey(MERCHANT)
                    || confidence(original) < minimum || confidence(original) - confidence(current) < gain
                    || !samePosition(current, original) || !merchantTail(reading.merchant).equals(tail)
                    || !ReceiptParser.key(reading.merchant).matches("^\\p{L}.*")) continue;
            String candidate = cropLabel(reading.merchant);
            int distance = labelDistance(old, candidate);
            if (distance == 0 || distance > (old.length() >= 14 ? 3 : 1)
                    || !protectedNumbers(selected.merchant).equals(protectedNumbers(reading.merchant))) continue;
            sources.put(MERCHANT, original);
            issues.remove(MERCHANT);
            text.add(reading.rawText);
            return reading;
        }
        return selected;
    }

    private static String merchantTail(String merchant) {
        int space = merchant.indexOf(' ');
        return space < 0 ? "" : cropLabel(merchant.substring(space + 1));
    }

    private static String value(ReceiptExtraction receipt, ReceiptExtraction.Field field) {
        return field == MERCHANT ? receipt.merchant : receipt.date;
    }

    private static float confidence(ScanEvidence evidence) {
        return evidence.confidence == null ? 0 : evidence.confidence;
    }

    static int quality(ReceiptExtraction receipt) {
        int damagedItems = 0;
        for (ReceiptItem item : receipt.items) {
            if (!item.reviewReason.isEmpty()) damagedItems++;
        }
        return (receipt.totalMinor == null ? 0 : 100)
                + (receipt.itemsNeedReview ? 0 : receipt.cardSlip ? 1050 : 1000)
                + (receipt.merchant.isEmpty() ? 0 : 20)
                + (receipt.date.isEmpty() ? 0 : 20)
                + (receipt.merchantId.isEmpty() ? 0 : 8)
                + (receipt.totalCorroborated ? 5 : 0)
                - 10 * receipt.issues.size()
                - Math.min(15, damagedItems)
                + evidenceQuality(receipt);
    }

    private static int evidenceQuality(ReceiptExtraction receipt) {
        float sum = 0;
        for (ScanEvidence evidence : receipt.evidence.values()) sum += confidence(evidence);
        float itemSum = 0;
        int count = 0;
        for (ReceiptItem item : receipt.items) {
            if (!item.kind.affectsTotal()) continue;
            for (ScanEvidence evidence : item.evidence) {
                itemSum += confidence(evidence);
                count++;
            }
        }
        // Mean confidence cannot reward extra rows from a noisy OCR pass.
        return Math.round(sum * 2 + (count == 0 ? 0 : 8 * itemSum / count));
    }
}

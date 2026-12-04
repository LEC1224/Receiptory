package se.lecani.Receiptory;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

final class ReceiptExtraction {
    enum Field { MERCHANT, DATE, TOTAL, ITEMS, CURRENCY }

    public final String merchant;
    public final String date;
    public final Double total;
    final Long totalMinor;
    public final String rawText;
    public final List<ReceiptItem> items;
    public final boolean itemsNeedReview;
    final String merchantId;
    final String branch;
    final Map<Field, ScanEvidence> evidence;
    final Map<Field, String> issues;
    final boolean totalCorroborated;
    final boolean cardSlip;
    final List<ScanEvidence> dateOccurrences;
    final String currencyCode;

    public ReceiptExtraction(
            String merchant,
            String date,
            Double total,
            String rawText,
            List<ReceiptItem> items,
            boolean itemsNeedReview
    ) {
        this(merchant, date, total == null ? null : Math.round(total * 100), rawText, items,
                itemsNeedReview, "", "", Collections.emptyMap(), Collections.emptyMap());
    }

    ReceiptExtraction(String merchant, String date, Long totalMinor, String rawText,
                      List<ReceiptItem> items, boolean itemsNeedReview, String merchantId,
                      String branch, Map<Field, ScanEvidence> evidence, Map<Field, String> issues) {
        this(merchant, date, totalMinor, rawText, items, itemsNeedReview, merchantId, branch,
                evidence, issues, false, false);
    }

    ReceiptExtraction(String merchant, String date, Long totalMinor, String rawText,
                      List<ReceiptItem> items, boolean itemsNeedReview, String merchantId,
                      String branch, Map<Field, ScanEvidence> evidence, Map<Field, String> issues,
                      boolean totalCorroborated) {
        this(merchant, date, totalMinor, rawText, items, itemsNeedReview, merchantId, branch,
                evidence, issues, totalCorroborated, false);
    }

    ReceiptExtraction(String merchant, String date, Long totalMinor, String rawText,
                      List<ReceiptItem> items, boolean itemsNeedReview, String merchantId,
                      String branch, Map<Field, ScanEvidence> evidence, Map<Field, String> issues,
                      boolean totalCorroborated, boolean cardSlip) {
        this(merchant, date, totalMinor, rawText, items, itemsNeedReview, merchantId, branch, evidence, issues,
                totalCorroborated, cardSlip, date.isEmpty() || evidence.get(Field.DATE) == null
                        ? Collections.emptyList() : Collections.singletonList(evidence.get(Field.DATE)), "");
    }

    ReceiptExtraction(String merchant, String date, Long totalMinor, String rawText,
                      List<ReceiptItem> items, boolean itemsNeedReview, String merchantId,
                      String branch, Map<Field, ScanEvidence> evidence, Map<Field, String> issues,
                      boolean totalCorroborated, boolean cardSlip, List<ScanEvidence> dateOccurrences, String currencyCode) {
        this.merchant = merchant;
        this.date = date;
        this.totalMinor = totalMinor;
        this.totalCorroborated = totalCorroborated;
        this.cardSlip = cardSlip;
        this.dateOccurrences = Collections.unmodifiableList(new ArrayList<>(dateOccurrences));
        this.currencyCode = currencyCode;
        this.total = totalMinor == null ? null : totalMinor / 100.0;
        this.rawText = rawText;
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.itemsNeedReview = itemsNeedReview;
        this.merchantId = merchantId == null ? "" : merchantId;
        this.branch = branch == null ? "" : branch;
        EnumMap<Field, ScanEvidence> sources = new EnumMap<>(Field.class);
        sources.putAll(evidence);
        this.evidence = Collections.unmodifiableMap(sources);
        EnumMap<Field, String> review = new EnumMap<>(Field.class);
        review.putAll(issues);
        this.issues = Collections.unmodifiableMap(review);
    }
}

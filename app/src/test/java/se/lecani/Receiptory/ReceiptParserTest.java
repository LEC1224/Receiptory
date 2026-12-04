package se.lecani.Receiptory;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class ReceiptParserTest {
    @Test
    public void swedishGroceryWithQuantityDiscountDepositAndTender() {
        ReceiptExtraction receipt = parse(Locale.US,
                "KASSAKVITTO",
                "Willys Nacka",
                "Stationsgatan 4",
                "Org.nr 556000-1234",
                "Datum 12/08/2026 17:45",
                "Vara\tPris",
                "Ekologisk mjölk 1 x 15,95\t15,95 A",
                "Bananer",
                "0,540 kg x 24,90\t13,45",
                "Pant\t2,00",
                "Medlemsrabatt\t5,00-",
                "ATT BETALA\t26,40 SEK",
                "Kontant\t100,00",
                "Växel\t73,60",
                "Moms 12,00%\t2,83");
        assertEquals("Willys Nacka", receipt.merchant);
        assertEquals("2026-08-12", receipt.date);
        assertEquals(26.40, receipt.total, 0.001);
        assertItems(receipt, new String[]{"Ekologisk mjölk", "Bananer", "Pant", "Medlemsrabatt"},
                15.95, 13.45, 2.00, -5.00);
        assertFalse(receipt.itemsNeedReview);
        assertTrue(receipt.rawText.contains("100,00"));
    }

    @Test
    public void usRestaurantWithSeparatePricesAndTax() {
        ReceiptExtraction receipt = parse(Locale.US,
                "Oak Street Cafe",
                "234 Oak St",
                "12/08/2026 10:35 AM",
                "Item\tQty\tAmount",
                "Latte\t2\t$4.00\t$8.00",
                "Sandwich\t$10.00",
                "Subtotal\t$18.00",
                "Sales Tax\t$1.53",
                "TOTAL\t$19.53",
                "VISA\t$19.53");
        assertEquals("Oak Street Cafe", receipt.merchant);
        assertEquals("2026-12-08", receipt.date);
        assertEquals(19.53, receipt.total, 0.001);
        assertItems(receipt, new String[]{"Latte", "Sandwich", "Sales Tax"}, 8.00, 10.00, 1.53);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void europeanAmountsAndTotalOnNextRow() {
        ReceiptExtraction receipt = parse(Locale.US,
                "BUTIK: Fotoateljén",
                "2026-10-07",
                "Stor print\t1 249,50",
                "ATT BETALA:",
                "\t1.249,50 EUR");
        assertEquals("Fotoateljén", receipt.merchant);
        assertEquals("2026-10-07", receipt.date);
        assertEquals(1249.50, receipt.total, 0.001);
        assertItems(receipt, new String[]{"Stor print"}, 1249.50);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void printedAmountDueWinsOverUnroundedTotal() {
        ReceiptExtraction receipt = parse(Locale.US,
                "ICA Nära Dalby",
                "Datum 26-10-11",
                "Kaffe\t39,95",
                "SUMMA\t39,95",
                "Öresavrundning\t0,05",
                "ATT BETALA\t40:-",
                "Kontant\t100");
        assertEquals("2026-10-11", receipt.date);
        assertEquals(40.00, receipt.total, 0.001);
        assertItems(receipt, new String[]{"Kaffe", "Öresavrundning"}, 39.95, 0.05);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void partialReceiptDoesNotGuessTotalMerchantOrDate() {
        ReceiptExtraction receipt = parse(Locale.US,
                "Kvitto",
                "Datum 2025-02-29",
                "Yoghurt\t12,50",
                "Moms 12%\t1,34",
                "Kontant\t50,00",
                "Växel\t37,50");
        assertEquals("", receipt.merchant);
        assertEquals("", receipt.date);
        assertNull(receipt.total);
        assertItems(receipt, new String[]{"Yoghurt"}, 12.50);
        assertTrue(receipt.itemsNeedReview);
    }

    @Test
    public void conflictingTotalsAndDatesAreNotGuessed() {
        ReceiptExtraction receipt = parse(Locale.US,
                "Cedar Market",
                "Date 2025-04-12",
                "Date 2025-04-13",
                "Batteries\t7.00",
                "TOTAL\t7.00",
                "TOTAL\t10.00");
        assertEquals("", receipt.date);
        assertNull(receipt.total);
        assertTrue(receipt.itemsNeedReview);
    }

    @Test
    public void mismatchedItemsKeepPrintedTotalAndFlagReview() {
        ReceiptExtraction receipt = parse(Locale.UK,
                "Coffee House",
                "11 Nov 2026",
                "Large coffee\t£4.50",
                "Amount paid\t£6.00",
                "Returns accepted until 30 Nov 2026");
        assertEquals("2026-11-11", receipt.date);
        assertEquals(6.00, receipt.total, 0.001);
        assertTrue(receipt.itemsNeedReview);
    }

    @Test
    public void negativeReturnsAndZeroAreLegitimateAmounts() {
        ReceiptExtraction refund = parse(Locale.US,
                "Cedar Market", "Nov 11, 2026", "Shirt\t(23.99)", "TOTAL\t-$23.99");
        assertEquals(-23.99, refund.total, 0.001);
        assertItems(refund, new String[]{"Shirt"}, -23.99);
        assertFalse(refund.itemsNeedReview);
        ReceiptExtraction zero = parse(Locale.US,
                "Cedar Market", "2026-11-11", "Sample\t0.00", "TOTAL\t0");
        assertEquals(0.0, zero.total, 0.001);
        assertFalse(zero.itemsNeedReview);
    }

    @Test
    public void shortenedMultiBuyOfferNeedsThePrintedCountAndSaving() {
        Locale swedish = Locale.forLanguageTag("sv-SE");
        ReceiptExtraction deal = parse(swedish, "Kvarnens Livs", "2026-07-04",
                "*Choklad Marsipan 2st*19,50\t39,00", "Chokladen 2f30.00kr\t-9,00", "TOTAL\t30,00");
        assertEquals(ReceiptItem.Kind.DISCOUNT, deal.items.get(1).kind);
        assertFalse(deal.itemsNeedReview);

        for (String label : new String[]{"Chokladen 3f30.00kr", "Chokladen 2f35.00kr", "Marsipan 2f30.00kr"}) {
            ReceiptExtraction notProven = parse(swedish, "Kvarnens Livs", "2026-07-04",
                    "*Choklad Marsipan 2st*19,50\t39,00", label + "\t-9,00", "TOTAL\t30,00");
            assertEquals(ReceiptItem.Kind.RETURN, notProven.items.get(1).kind);
        }
    }

    @Test
    public void indentedWrappedNameIsJoinedToItsPriceRow() {
        ReceiptExtraction receipt = parse(Locale.US,
                "Spring Market",
                "2026-11-11",
                "Stone ground",
                "  mustard\t2.99",
                "TOTAL\t2.99");
        assertItems(receipt, new String[]{"Stone ground mustard"}, 2.99);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void thermalReceiptWithSpacedTotalDecimalsMultipacksAndDiscount() {
        ReceiptExtraction receipt = parse(Locale.US,
                "CITY GROSS", "City Gross Uddevalla", "Östra Torpvägen 2", "45176 Uddevalla",
                "Org. nr 556597-2451",
                "SUR SMULTRON 27G\t3,95", "PINGVINST SALT/HALLO\t3,95",
                "PEPSI MAX 20P 2st*119,00\t238,00",
                "2 * Rabatt PEPSI, JULMUST\t-58, 10",
                "*PANT ALUMINIUMBU. 2st*40,00\t80,00",
                "MAKRILL TOMT 3P\t41,95",
                "Totalt 5 varor", "T o t a l t:\t309, 75 SEK",
                "Mottaget Kontokort\t309,75", "MASTERCARD\t********9525",
                "KÖP\t309,75 SEK", "2026-11-11 21:52:09",
                "Moms% Moms Netto Brutto", "6.00\t17,52\t292,23\t309,75");
        assertEquals("CITY GROSS", receipt.merchant);
        assertEquals("2026-11-11", receipt.date);
        assertEquals(309.75, receipt.total, 0.001);
        assertItems(receipt, new String[]{"SUR SMULTRON 27G", "PINGVINST SALT/HALLO", "PEPSI MAX 20P",
                "Rabatt PEPSI, JULMUST", "PANT ALUMINIUMBU.", "MAKRILL TOMT 3P"},
                3.95, 3.95, 238.00, -58.10, 80.00, 41.95);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void truncatedTotalLabelAndSplitDecimalAreReadable() {
        ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11",
                "Coffee\t30,75", "Tota\t30 , 75 SEK");
        assertEquals(30.75, receipt.total, 0.001);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void matchingCardPurchaseAmountsRecoverDamagedTotal() {
        ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,75",
                "TOTAL", "Mottaget Kontokort\t30,75", "KÖP\t30,75 SEK", "VISA\t1234");
        assertEquals(30.75, receipt.total, 0.001);
        assertItems(receipt, new String[]{"Coffee"}, 30.75);
        assertFalse(receipt.itemsNeedReview);
    }

    @Test
    public void paymentFallbackRequiresAgreementAndNeverUsesTenderedCash() {
        for (String[] payment : new String[][]{
                {"KÖP\t30,75 SEK"}, {"Mottaget Kontokort\t30,75", "KÖP\t40,75 SEK"},
                {"Kontant\t100,00", "Mottaget\t100,00", "Växel\t69,25"}}) {
            List<String> rows = new ArrayList<>();
            Collections.addAll(rows, "Corner Store", "2026-11-11", "Coffee\t30,75", "TOTAL");
            Collections.addAll(rows, payment);
            assertNull(parse(Locale.US, rows.toArray(new String[0])).total);
        }
    }

    @Test
    public void subtotalsSavingsAndItemCountsDoNotBecomeTotals() {
        ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,75",
                "Subtotal\t30,75", "Total savings\t10,00", "Totalt 5 varor", "Moms\t1,74");
        assertNull(receipt.total);
        assertItems(receipt, new String[]{"Coffee"}, 30.75);
    }

    @Test
    public void namedTotalsAllowCurrencyAnnotationsAndItemCounts() {
        for (String label : new String[]{"Totalt ( SEK ):", "Totalt 1 artikel", "ATT BETALA (1 ARTIKEL)",
                "SLUTSUMMA SEK", "TOTALT Å BETALE"}) {
            ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,75",
                    label + "\t30,75", "Kort\t30,75", "KÖP SEK\t30.75", "MVA % Grunnlag MVA Totalt",
                    "TOTAL\t28,75");
            assertEquals(label, Long.valueOf(3075), receipt.totalMinor);
            assertItems(receipt, new String[]{"Coffee"}, 30.75);
            assertFalse(label, receipt.itemsNeedReview);
        }
    }

    @Test
    public void conflictingInvoiceSubtotalsAndTaxDoNotReplaceGrossTotal() {
        ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t31,00",
                "Delsumma inkl. moms\t31,00", "Totalt, SEK\t25,00", "Varav moms\t6,00",
                "Totalt inkl. moms, SEK\t31,00", "Moms % Brutto Moms Netto", "Total\t25,00");
        assertEquals(Long.valueOf(3100), receipt.totalMinor);
        assertItems(receipt, new String[]{"Coffee"}, 31.00);
    }

    @Test
    public void repairedDigitsRequireReviewUnlessSupportedByAnotherPrintedLabel() {
        ReceiptExtraction corroborated = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "ATT BETALA\t30,0Okr", "KORT\t30,00kr", "KÖP, SEK\t30,00");
        assertEquals(Long.valueOf(3000), corroborated.totalMinor);
        assertFalse(corroborated.issues.containsKey(ReceiptExtraction.Field.TOTAL));
        ReceiptExtraction uncertain = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "ATT BETALA\t30 00 SEK");
        assertEquals(Long.valueOf(3000), uncertain.totalMinor);
        assertTrue(uncertain.issues.containsKey(ReceiptExtraction.Field.TOTAL));
    }

    @Test
    public void splitTenderIsNotAStandaloneTotalOrAContradiction() {
        ReceiptExtraction partial = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "Kontant\t10,00", "Bank\t20,00", "KÖP SEK\t20,00");
        assertNull(partial.totalMinor);
        ReceiptExtraction complete = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "SLUTSUMMA SEK\t30,00", "Kontant\t10,00", "Bank\t20,00", "KÖP SEK\t20,00");
        assertEquals(Long.valueOf(3000), complete.totalMinor);
        assertFalse(complete.issues.containsKey(ReceiptExtraction.Field.TOTAL));
    }

    @Test
    public void receiptTotalAndTerminalCopyAreSeparateEvidence() {
        ReceiptExtraction receipt = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "Totalt\t30,00", "Cardholder Copy", "TOTAL SEK\t30,00");
        assertTrue(receipt.totalCorroborated);
        assertItems(receipt, new String[]{"Coffee"}, 30.00);
        ReceiptExtraction noisy = parse(Locale.US, "Corner Store", "2026-11-11", "Coffee\t30,00",
                "Totalt\t80,00", "Cardholder Copy", "TOTAL SEK\t30,00");
        ReceiptExtraction selected = ReceiptScanSelection.choose(java.util.Arrays.asList(noisy, receipt));
        assertEquals(Long.valueOf(3000), selected.totalMinor);
    }

    @Test
    public void cardSlipKeepsApprovedAmountWithoutInventingProducts() {
        ReceiptExtraction scan = parse(Locale.US, "EJ", "KVITTO", "SISJÖN",
                "Phone 012 345 67 89 PÅ", "TERMINAL 4321", "DATE 2026-11-11 12:30",
                "MASTERCARD", "CONTACTLESS", "KÖP EJ", "EK\t180,00", "VARAV MOMS\t36,00",
                "GODKÄNT", "KÖP");
        assertTrue(scan.cardSlip);
        assertEquals("", scan.merchant);
        assertEquals(Long.valueOf(18000), scan.totalMinor);
        assertTrue(scan.items.isEmpty());
        assertFalse(scan.itemsNeedReview);
        assertFalse(scan.issues.containsKey(ReceiptExtraction.Field.ITEMS));
    }

    @Test
    public void declinedCardSlipAndCombinedInvoiceRemainDistinct() {
        ReceiptExtraction declined = parse(Locale.US, "EJ KVITTO PÅ KÖP", "Alder Market AB", "TERMINAL 1234",
                "VISA", "DECLINED", "AMOUNT\t15,00");
        assertTrue(declined.cardSlip);
        assertNull(declined.totalMinor);
        assertEquals("Alder Market AB", declined.merchant);
        assertTrue(declined.items.isEmpty());

        ReceiptExtraction invoice = parse(Locale.US, "Alder Market AB", "Faktura 1234", "Datum 2026-11-11",
                "Coffee\t15,00", "Totalt inkl. moms\t15,00", "EJ KVITTO PÅ KÖP", "TERMINAL 1234",
                "VISA", "GODKÄNT", "AMOUNT\t15,00");
        assertFalse(invoice.cardSlip);
        assertItems(invoice, new String[]{"Coffee"}, 15.00);
    }

    @Test
    public void currencyComesFromPrintedTotalOrReceiptLanguage() {
        ReceiptExtraction norwegian = parse(Locale.forLanguageTag("sv-SE"), "Local Market", "2026-11-11",
                "Foretaksregisteret NO", "Coffee\t15.00", "TOTALT Å BETALE\t15.00", "MVA % Grunnlag MVA Totalt");
        assertEquals("NOK", norwegian.currencyCode);
        ReceiptExtraction dollar = parse(Locale.forLanguageTag("sv-SE"), "Local Market", "2026-11-11",
                "Coffee\t$15.00", "TOTAL\t$15.00");
        assertEquals("", dollar.currencyCode);
        ReceiptExtraction euro = parse(Locale.US, "Local Market", "2026-11-11", "Coffee USD\t15.00",
                "TOTAL ( EUR ):\t15.00", "VISA CAD\t15.00");
        assertEquals("EUR", euro.currencyCode);
        ReceiptExtraction ambiguous = parse(Locale.US, "Local Market", "2026-11-11", "Coffee\t15.00",
                "TOTAL EUR\t15.00 USD");
        assertEquals("", ambiguous.currencyCode);
        assertTrue(ambiguous.issues.containsKey(ReceiptExtraction.Field.CURRENCY));
    }

    @Test
    public void oneDecimalPricesAndOneCentConflictsAreHandledExactly() {
        ReceiptExtraction shortDecimal = parse(Locale.US, "Corner Store", "2026-11-11",
                "Coffee\t19.9", "TOTAL\t19.90");
        assertEquals(19.90, shortDecimal.items.get(0).cost, .001);
        assertFalse(shortDecimal.itemsNeedReview);
        ReceiptExtraction mismatch = parse(Locale.US, "Corner Store", "2026-11-11",
                "Coffee\t19.90", "TOTAL\t19.91");
        assertTrue(mismatch.itemsNeedReview);
    }

    @Test
    public void printedRupiahSupportsGroupedAndBareIntegersWithoutChangingSwedishPrices() {
        ReceiptExtraction rupiah = parse(Locale.US, "Restaurant", "2026-11-11",
                "2 Teh Tarik\t25.000", "Roti\t15000", "SUBTOTAL\t40.000", "PB1 10%\t4.000",
                "TOTAL\tRp44.000", "CASH\t50.000", "CHANGE\t6.000");
        assertEquals("IDR", rupiah.currencyCode);
        assertEquals(Long.valueOf(4_400_000), rupiah.totalMinor);
        assertItems(rupiah, new String[]{"Teh Tarik", "Roti", "PB1 10%"}, 25000, 15000, 4000);
        assertEquals(ReceiptItem.Kind.TAX, rupiah.items.get(2).kind);
        assertEquals(new java.math.BigDecimal("2"), rupiah.items.get(0).quantity);
        assertFalse(rupiah.itemsNeedReview);
        assertTrue(rupiah.totalCorroborated);

        ReceiptExtraction swedish = parse(Locale.forLanguageTag("id-ID"), "KASSAKVITTO", "2026-11-11",
                "Kaffe\t63.00", "ATT BETALA SEK\t63.00");
        assertEquals(Long.valueOf(6300), swedish.totalMinor);
        assertEquals("SEK", swedish.currencyCode);

        ReceiptExtraction foreign = parse(Locale.forLanguageTag("id-ID"), "Market", "2026-11-11",
                "Tea\t19.95", "TOTAL\t19.95 EUR");
        assertEquals(Long.valueOf(1995), foreign.totalMinor);
        assertEquals("EUR", foreign.currencyCode);
    }

    @Test
    public void ambiguousRupiahDigitsDoNotBecomeADecimalTotalOrAProductPrice() {
        ReceiptExtraction rupiah = parse(Locale.forLanguageTag("id-ID"), "Restaurant", "2026-11-11",
                "Store No 17000", "Lemon Tea\t25.000", "Caramel\t38.000",
                "TOTAL\t63.00", "TUNAI\t70.000", "KEMBALIAN\t7.000");
        assertNull(rupiah.totalMinor);
        assertTrue(rupiah.issues.containsKey(ReceiptExtraction.Field.TOTAL));
        assertItems(rupiah, new String[]{"Lemon Tea", "Caramel"}, 25000, 38000);
    }

    @Test
    public void rupiahSplitPriceKeepsTheDescriptionAndConflictingCashNeedsReview() {
        ReceiptExtraction receipt = parse(Locale.US, "Kopi Pagi", "2026-11-11", "Kopi Susu",
                "Rp.25.000\tRp.25.000", "SUBTTL\t25.000", "TOTAL\tRp.25.000", "TUNAI\t30.000",
                "KEMBALIAN\t4.000");
        assertEquals(Long.valueOf(2_500_000), receipt.totalMinor);
        assertItems(receipt, new String[]{"Kopi Susu"}, 25000);
        assertFalse(receipt.totalCorroborated);
        assertTrue(receipt.issues.containsKey(ReceiptExtraction.Field.TOTAL));
    }

    @Test
    public void categorySuggestionsUseMerchantAndItems() {
        assertEquals("Supermarket", ReceiptCategorizer.suggest("ICA Kvantum Västerås",
                Collections.singletonList(new ReceiptItem("pizza", 30))));
        assertEquals("Health", ReceiptCategorizer.suggest("Apotek Hjärtat", Collections.emptyList()));
        assertEquals("Other", ReceiptCategorizer.suggest("North Corner", Collections.emptyList()));
    }

    static ReceiptExtraction parse(Locale locale, String... rows) {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        for (int row = 0; row < rows.length; row++) {
            String[] columns = rows[row].split("\\t", -1);
            for (int column = 0; column < columns.length; column++) {
                int x = 20 + column * 240;
                for (String word : columns[column].split(" ", -1)) {
                    int width = word.length() * 8;
                    if (!word.isEmpty()) {
                        words.add(new ReceiptLayout.Word(word, x, row * 28 + column * 2,
                                x + width, row * 28 + column * 2 + 18));
                    }
                    x += width + (word.isEmpty() ? 10 : 6);
                }
            }
        }
        // OCR blocks don't necessarily arrive in reading order.
        Collections.reverse(words);
        return ReceiptParser.parse(words, locale);
    }

    private static void assertItems(ReceiptExtraction receipt, String[] names, double... amounts) {
        assertEquals("Items in " + receipt.rawText, names.length, receipt.items.size());
        for (int i = 0; i < names.length; i++) {
            assertEquals(names[i], receipt.items.get(i).name);
            assertEquals(amounts[i], receipt.items.get(i).cost, 0.001);
        }
    }
}

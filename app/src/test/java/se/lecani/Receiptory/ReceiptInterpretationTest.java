package se.lecani.Receiptory;

import org.junit.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class ReceiptInterpretationTest {
    private static final Locale SWEDISH = Locale.forLanguageTag("sv-SE");

    @Test public void bauhausUsesDomainAndSpacedTransactionDate() {
        ReceiptExtraction scan = ReceiptParserTest.parse(Locale.US,
                "8BAUHAUE", "Torp KöPcentrum", "451 76 Uddeval la", "ORG.NR: 550000-0000",
                "BASTUSTEN 20 KG\t149,00", "TOTAL\t149,00", "Bankkort\t149,00",
                "Moms. Moms Brutto", "257.\t29,80\t149,00", "Bet Jänad av: 7000",
                "313 1 459 12 11 26 18:06", "Vi1lkor/garant ler", "WWW.BAUHAUS.se");
        assertEquals("BAUHAUS", scan.merchant);
        assertEquals("bauhaus", scan.merchantId);
        assertEquals("Torp KöPcentrum", scan.branch);
        assertEquals("2026-11-12", scan.date);
        assertEquals(Long.valueOf(14900), scan.totalMinor);
        assertEquals(1, scan.items.size());
        assertEquals("BASTUSTEN 20 KG", scan.items.get(0).name);
        assertNull(scan.items.get(0).quantity);
        assertFalse(scan.itemsNeedReview);
        assertEquals("Hardware", ReceiptCategorizer.suggest(scan.merchantId, scan.merchant, scan.items));
        assertEquals("WWW.BAUHAUS.se", scan.evidence.get(ReceiptExtraction.Field.MERCHANT).text);
        assertTrue(scan.evidence.get(ReceiptExtraction.Field.DATE).text.contains("12 11 26 18:06"));
        assertTrue(scan.rawText.startsWith("8BAUHAUE"));
    }

    @Test public void hemkopSeparatesQuantitiesAndDepositEvenWhenNamesNeedReview() {
        ReceiptExtraction scan = ReceiptParserTest.parse(Locale.US,
                "Hemeöp", "Billdals Stomarknad", "OPPET ALLA DAGA", "ORG. NR: 550000-0000",
                "== Start S Jalvskanning ==",
                "POTATIS SoT\t39,07",
                "GULASCHSOPPA 560G\t25t*52,50\t105,00",
                "MAKRILLI TOMATSAS\t43,50",
                "CR?ME FRAPCHE EKO\t17,95",
                "PEPSI MAX 1.51\t22,95",
                "+PANT ENG PET >1L\t2,00",
                "NOTTER CASHEW R/S\t59,95",
                "WILD CHIPS 40G\t2st*39, 95\t79,90",
                "=E*-nue Slut SJälvskanning", "Totalt 9 varor", "Totalt\t370, 32 SEK",
                "Mottaget Kontokort\t370,32", "KÖP\t370.32 SEK",
                "2026-02-14 09:47:07 TSI: A800",
                "Moms% Moms Netto Brutto", "12,00\t39,67\t330,65\t370,32",
                "Poänggrundande belopp:\t368,32", "Digitala kvitton?",
                "Jww.hemkop.se/kung9Sporten", "Kassa : 11/13 2026-02-14 09:47");
        assertEquals("Hemköp", scan.merchant);
        assertEquals("hemkop", scan.merchantId);
        assertEquals("2026-02-14", scan.date);
        assertEquals(Long.valueOf(37032), scan.totalMinor);
        assertEquals(8, scan.items.size());
        assertEquals(7, count(scan.items, ReceiptItem.Kind.PRODUCT));
        assertEquals(1, count(scan.items, ReceiptItem.Kind.DEPOSIT));
        assertQuantity(scan.items.get(1), "GULASCHSOPPA 560G", "2", 5250, 10500);
        assertQuantity(scan.items.get(7), "WILD CHIPS 40G", "2", 3995, 7990);
        assertEquals("st", scan.items.get(1).quantityUnit);
        assertTrue(scan.items.get(1).rawName.contains("25t*52,50"));
        assertEquals(200, scan.items.get(5).amountMinor);
        assertEquals("NÖTTER CASHEW R/S", scan.items.get(6).name);
        assertTrue(scan.items.get(3).name.contains("CR?ME"));
        assertFalse(scan.items.get(3).reviewReason.isEmpty());
        assertFalse(scan.itemsNeedReview);
        assertTrue(scan.issues.containsKey(ReceiptExtraction.Field.ITEMS));
        assertEquals("Supermarket", ReceiptCategorizer.suggest(scan.merchant, scan.items));
    }

    @Test public void clasOhlsonSeparatesProductMetadataAndAdjustments() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "O Clas Ohlson", "Clas Ohlson", "Torp köpcentrum", "451 76 Uddevalla",
                "BUTIK KA. ANV. KVITTO DATUM", "0000 2 000 000001 20261110 15:34",
                "b 46-1219-2 LED LIST COB IP6\t599.00",
                "d 44-9852 PINGVINSTANG MLNT\t4.90",
                "d 44-9852-2 PINGVIN HAXVRAL\t4.90",
                "d 44-9852-3 PINGVIN JORDGUBBE\t4.90",
                "Pingvins!ang 3 för 12\t-2.70", "ABCD00_0000 Bonus check\t0.00",
                "Medlemsrabat\t-60.00",
                "Antal artiklar: 5", "TOTAL\t551. 00", "MasterCard\t551.00",
                "MOMS% BRUTTO MOMS NETTO", "d 6.0%\t10.56\t0.60\t9.96",
                "Total\t551.00\t108.69\t442.31", "2026-11- 10 15:34",
                "Sista Ly or Öujt kp är 11/10/2027", "Öppet köp upp till 365 dagar.", "på clasohlson.se");
        assertEquals("Clas Ohlson", scan.merchant);
        assertEquals("2026-11-10", scan.date);
        assertEquals(Long.valueOf(55100), scan.totalMinor);
        assertEquals(7, scan.items.size());
        assertEquals(4, count(scan.items, ReceiptItem.Kind.PRODUCT));
        assertEquals(2, count(scan.items, ReceiptItem.Kind.DISCOUNT));
        assertEquals(1, count(scan.items, ReceiptItem.Kind.INFORMATION));
        ReceiptItem led = scan.items.get(0);
        assertEquals("LED LIST COB IP6", led.name);
        assertEquals("46-1219-2", led.sku);
        assertEquals("b", led.taxCode);
        assertEquals(59900, led.amountMinor);
        assertEquals(-270, scan.items.get(4).amountMinor);
        assertEquals(0, scan.items.get(5).amountMinor);
        assertEquals(-6000, scan.items.get(6).amountMinor);
        assertFalse(scan.itemsNeedReview);
        assertEquals("Hardware", ReceiptCategorizer.suggest(scan.merchant, scan.items));
    }

    @Test public void compactDateRequiresAHeadingOrAdjacentTimeAndIgnoresReturnDeadline() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "Butik KA. ANV. KVITTO DATUM",
                "0270 2 T40 494465 20261110 15:34",
                "20250512 Disksvamp\t4,00", "TOTAL\t4,00",
                "Öppet köp till", "20/11/2026");
        assertEquals("2026-11-10", scan.date);
        assertEquals("20250512 Disksvamp", scan.items.get(0).name);
        ReceiptExtraction withoutDate = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "Ref: 20261110 15:34", "Produkt\t4,00", "TOTAL\t4,00");
        assertEquals("", withoutDate.date);
    }

    @Test public void sponsoredDomainAndSimilarUnknownMerchantDoNotForceKnownChain() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Hemköket", "Kvitto", "Datum 2026-11-12", "Gryta\t149,00",
                "TOTAL\t149,00", "Erbjudande från hemkop.se");
        assertEquals("Hemköket", scan.merchant);
        assertEquals("", scan.merchantId);
        ReceiptExtraction suffix = ReceiptParserTest.parse(SWEDISH,
                "Hemeöp", "Kvitto", "Datum 2026-11-12", "Gryta\t149,00",
                "TOTAL\t149,00", "hemkop.se.example.org");
        assertEquals("Hemeöp", suffix.merchant);
        assertTrue(suffix.issues.containsKey(ReceiptExtraction.Field.MERCHANT));
    }

    @Test public void uncorroboratedQuantityRepairLeavesAmountAndFlagsReview() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "2026-11-12", "Soppa 25t*52,50\t104,00", "TOTAL\t104,00");
        ReceiptItem item = scan.items.get(0);
        assertEquals(10400, item.amountMinor);
        assertNull(item.quantity);
        assertFalse(item.reviewReason.isEmpty());
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void includedTaxAndTenderAreNotAddedToTotalsOrItems() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "Datum 2026-11-12", "Batteri\t10,00",
                "Moms% Brutto Moms Netto", "25%\t10,00\t2,00\t8,00",
                "Total\t10,00\t2,00\t8,00", "Kontant\t100,00", "Växel\t90,00");
        assertNull(scan.total);
        assertEquals(1, scan.items.size());
        assertEquals(1000, scan.items.get(0).amountMinor);
    }

    @Test public void repeatedPaymentLabelsAreNotIndependentPurchaseEvidence() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken",
                "Datum 2026-11-12", "Batteri\t10,00", "KÖP\t10,00 SEK", "KÖP\t10,00 SEK");
        assertNull(scan.total);
        assertEquals(1, scan.items.size());
    }

    @Test public void repeatedProductRowsAndFreeProductsArePreserved() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken",
                "Datum 2026-11-12", "Gratis prov\t0,00", "Mat\t10,00", "Mat\t10,00",
                "Återlämnad flaska\t-1,00", "TOTAL\t19,00");
        assertEquals(3, count(scan.items, ReceiptItem.Kind.PRODUCT));
        assertEquals(1, count(scan.items, ReceiptItem.Kind.RETURN));
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void damagedDomainRequiresIndependentNearExactHeader() {
        ReceiptExtraction recovered = ReceiptParserTest.parse(SWEDISH,
                "Hemkö", "Billdals Stormarknad", "Produkt\t4,00",
                "Totalt\t4,00", "www.henkop.se/butik");
        assertEquals("Hemköp", recovered.merchant);
        assertEquals("hemkop", recovered.merchantId);
        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "Produkt\t4,00", "Totalt\t4,00", "www.henkop.se/butik");
        assertEquals("Kvartersbutiken", unrelated.merchant);
        assertEquals("", unrelated.merchantId);
    }

    @Test public void taxInclusiveAndAddedTaxAndFeesHaveDistinctEffects() {
        ReceiptExtraction scan = ReceiptParserTest.parse(Locale.UK,
                "Cafe Helga", "Datum 2026-11-12", "Mat\t20,00", "Subtotal\t20,00",
                "VAT 12% included\t2,14", "VAT added\t1,00", "Service charge\t2,00",
                "Total\t23,00");
        assertEquals(Long.valueOf(2300), scan.totalMinor);
        assertEquals(1, count(scan.items, ReceiptItem.Kind.TAX));
        assertEquals(1, count(scan.items, ReceiptItem.Kind.FEE));
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void numericDescriptionSuffixIsNotAnUnlabelledQuantity() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken",
                "2026-11-12", "LED LIST COB IP\t67\t149,00", "Total\t149,00");
        assertEquals("LED LIST COB IP 67", scan.items.get(0).name);
        assertNull(scan.items.get(0).quantity);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void isolatedLogoOrnamentCanPrecedeAnExactBrand() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "8BAUHAUS", "Torp Köpcentrum", "ORG.NR: 550000-0000",
                "BASTUSTEN 20 KG\t149,00", "TOTAL\t149,00", "12 11 26 18:06");
        assertEquals("BAUHAUS", scan.merchant);
        assertEquals("bauhaus", scan.merchantId);
        assertEquals("2026-11-12", scan.date);
        ReceiptExtraction competing = ReceiptParserTest.parse(SWEDISH,
                "8BAUHAUS", "Clas Ohlson", "Torp Köpcentrum", "ORG.NR: 550000-0000",
                "Batteri\t4,00", "TOTAL\t4,00");
        assertEquals("Clas Ohlson", competing.merchant);
        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH,
                "8BAUHAUSE", "Kvitto", "Batteri\t4,00", "TOTAL\t4,00");
        assertNotEquals("BAUHAUS", unrelated.merchant);
    }

    @Test public void datesRemainReadableWhenOcrSplitsOrDropsTimePunctuation() {
        for (String timestamp : new String[]{
                "2026-11-11  21 52", "2026-11-11  21-52", "2026-11-11 21 52:09",
                "Kassa 5/432  2026-11-11 2152", "Kassa 5/432 2026-11-11 21152",
                "2026 11 11 21:52"}) {
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken",
                    "Kvitto", "Mat\t10,00", "TOTAL\t10,00", timestamp, "Spara kvittot");
            assertEquals(timestamp, "2026-11-11", scan.date);
        }
        for (String timestamp : new String[]{"20/01/2018", "20-01-2018 21 : 53", "20-01-18 13 : 09 A001"}) {
            ReceiptExtraction scan = ReceiptParserTest.parse(Locale.UK, "The Corner Shop",
                    "Tax Invoice", "Coffee\t10.00", "Total\t10.00", timestamp, "7 days with receipt");
            assertEquals(timestamp, "2018-01-20", scan.date);
        }
    }

    @Test public void aPayableTotalCanFollowAnIncludedVatTable() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Kvartersbutiken", "Datum 2026-11-12", "Batteri\t10,00",
                "Moms% Brutto Moms Netto", "25%\t10,00\t2,00\t8,00", "Total\t8,00",
                "ATT BETALA\t10,00", "Kontant\t100,00", "Växel\t90,00");
        assertEquals(Long.valueOf(1000), scan.totalMinor);
        assertEquals(1, scan.items.size());
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void taxInclusiveAndRoundedTotalsAreSeparateFromCashAndTaxSummaries() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        ReceiptExtraction scan = ReceiptParserTest.parse(malaysia, "Example Market",
                "Tax Invoice", "Date 2018-06-07", "Item\t12.32",
                "TOTAL SALES (EXCLUDING GST)\t11.62", "TOTAL GST\t0.70",
                "TOTAL SALES (INCLUSIVE OF GST)\t12.32", "ROUNDING ADJUSTMENT\t-0.02",
                "ROUNDED TOTAL (RM)", "12.30", "CASH\t20.00", "CHANGE DUE\t7.70",
                "GST SUMMARY", "TOTAL\t0.70");
        assertEquals(Long.valueOf(1230), scan.totalMinor);
        assertEquals("MYR", scan.currencyCode);
        ReceiptExtraction rate = ReceiptParserTest.parse(malaysia, "Example Market",
                "Tax Invoice", "Item\t12.32", "TOTAL INCL. GST @ 6%\t12.32",
                "CASH\t20.00", "GST SUMMARY", "TOTAL\t0.70");
        assertEquals(Long.valueOf(1232), rate.totalMinor);
        ReceiptExtraction taxOnly = ReceiptParserTest.parse(malaysia, "Example Market",
                "Tax Invoice", "TOTAL SALES (EXCLUDING GST)\t11.62", "TOTAL GST\t0.70",
                "GST SUMMARY", "TOTAL\t0.70");
        assertNull(taxOnly.totalMinor);
    }

    @Test public void englishTotalsCanPrintCurrencyBeforeTaxOrRoundingNotes() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        ReceiptExtraction inclusive = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                "Item\t12.32", "Total RM Incl. of GST\t12.32", "Total GST\t0.70");
        assertEquals(Long.valueOf(1232), inclusive.totalMinor);
        for (String label : new String[]{"Total Rounded", "Total After Rounding"}) {
            ReceiptExtraction rounded = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                    "Item\t12.32", "Total RM Including GST 6%\t12.32", "Rounding\t-0.02",
                    label + "\t12.30", "GST Summary", "Total\t0.70");
            assertEquals(label, Long.valueOf(1230), rounded.totalMinor);
        }
    }

    @Test public void damagedFinalTotalNeedsCashAndChangeOrOtherSettlementEvidence() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        for (String label : new String[]{"TOTAL (INCL 6ST)", "TOTAL (EST INGL)", "Totai Arnt Payabie"}) {
            ReceiptExtraction good = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                    "Item\t12.32", label + "\t12.32", "Cash Tendered\t-20.00", "Change Due\t7.68");
            assertEquals(label, Long.valueOf(1232), good.totalMinor);
            assertTrue(label, good.totalCorroborated);
            ReceiptExtraction ambiguous = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                    "Item\t12.32", label + "\t12.32", "Cash\t20.00", "Change Due\t7.67");
            assertNull(label, ambiguous.totalMinor);
            ReceiptExtraction split = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                    "Item\t12.32", label + "\t12.32", "Mastercard\t10.00", "Cash\t20.00", "Change Due\t7.68");
            assertNull(label, split.totalMinor);
            ReceiptExtraction unreadCard = ReceiptParserTest.parse(malaysia, "Example Market", "Tax Invoice",
                    "Item\t12.32", label + "\t12.32", "Mastercard", "Cash\t20.00", "Change Due\t7.68");
            assertNull(label, unreadCard.totalMinor);
        }
    }

    @Test public void tallAmountCellsAlignWithTheNearestShortSummaryLabel() {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        words.add(new ReceiptLayout.Word("Corner Shop", 20, 20, 130, 48));
        words.add(new ReceiptLayout.Word("Date: 19/04/2017", 20, 64, 205, 94));
        words.add(new ReceiptLayout.Word("Lunch", 20, 109, 100, 140));
        words.add(new ReceiptLayout.Word("78.50", 450, 109, 530, 140));
        words.add(new ReceiptLayout.Word("NET TOTAL", 20, 202, 168, 234));
        words.add(new ReceiptLayout.Word("78.50", 450, 164, 530, 224));
        words.add(new ReceiptLayout.Word("Cash", 20, 292, 76, 324));
        words.add(new ReceiptLayout.Word("100.00", 434, 251, 530, 315));
        words.add(new ReceiptLayout.Word("Change", 20, 382, 108, 414));
        words.add(new ReceiptLayout.Word("21.50", 450, 344, 530, 404));
        ReceiptExtraction scan = ReceiptParser.parse(words, Locale.UK);
        assertEquals(Long.valueOf(7850), scan.totalMinor);
        assertTrue(scan.totalCorroborated);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void lowConfidenceTotalDigitsAreFlaggedWhenTheyLackSettlement() {
        List<ReceiptLayout.Word> words = new ArrayList<>();
        words.add(new ReceiptLayout.Word("Corner Cafe", 20, 15, 145, 32));
        words.add(new ReceiptLayout.Word("Date: 19/04/2017", 20, 40, 180, 57));
        words.add(new ReceiptLayout.Word("Lunch", 20, 65, 75, 82));
        words.add(new ReceiptLayout.Word("14.85", 200, 65, 250, 82));
        words.add(new ReceiptLayout.Word("NET TOTAL", 20, 90, 128, 107));
        float[] box = {200, 90, 250, 90, 250, 107, 200, 107};
        OcrEvidence.Transform identity = new OcrEvidence.Transform(new float[]{1,0,0,0,1,0,0,0,1}, 300, 200);
        words.add(new ReceiptLayout.Word("4.86", 200, 90, 250, 107,
                new OcrEvidence("4.86", "Original", 1, 1, 1, 1, .31f, box, identity)));
        ReceiptExtraction uncertain = ReceiptParser.parse(words, Locale.UK);
        assertEquals(Long.valueOf(486), uncertain.totalMinor);
        assertTrue(uncertain.issues.containsKey(ReceiptExtraction.Field.TOTAL));
        words.add(new ReceiptLayout.Word("Card payment", 20, 115, 130, 132));
        words.add(new ReceiptLayout.Word("4.86", 200, 115, 250, 132));
        assertFalse(ReceiptParser.parse(words, Locale.UK).issues.containsKey(ReceiptExtraction.Field.TOTAL));
    }

    @Test public void countedRestaurantItemsDoNotTurnSubtotalAndGstIntoProducts() {
        ReceiptExtraction scan = ReceiptParserTest.parse(Locale.forLanguageTag("en-MY"),
                "Corner Cafe", "Date: 19/04/2017", "QTY ITEM AMOUNT", "1 C235\t10.00 SR",
                "  Coffee", "2\t20.00 SR", "  Tea for two", "3 SUB TOTAL\t30.00", "SV CHARGE 5%\t1.50",
                "GST S.RATE 6%\t1.89", "NET TOTAL\t33.39", "Cash\t50.00", "Change\t16.61");
        assertEquals(Long.valueOf(3339), scan.totalMinor);
        assertEquals(4, scan.items.size());
        assertEquals("Coffee", scan.items.get(0).name);
        assertEquals("C235", scan.items.get(0).sku);
        assertEquals("2", scan.items.get(1).quantity.toPlainString());
        assertNull(scan.items.get(1).unitPriceMinor);
        assertEquals(ReceiptItem.Kind.FEE, scan.items.get(2).kind);
        assertEquals(ReceiptItem.Kind.TAX, scan.items.get(3).kind);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void unknownHypermarketNameIsNotAutomaticallyAStoreLocation() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Eksjö Stormarknad", "ORG.NR: 550000-0000", "Batteri\t10,00", "TOTAL\t10,00");
        assertEquals("Eksjö Stormarknad", scan.merchant);
        assertEquals("", scan.merchantId);
    }

    @Test public void sellerEvidenceWinsOverPackagingAndDamagedLogoText() {
        ReceiptExtraction named = ReceiptParserTest.parse(SWEDISH,
                "LARGE", "Example Trail Aktiebolag", "Hill Road 5", "TOTAL\t15,00");
        assertEquals("Example Trail Aktiebolag", named.merchant);
        ReceiptExtraction banner = ReceiptParserTest.parse(SWEDISH, "PLAYER 1", "IA", "nära",
                "*** ICA BRASTAD ***", "Datum 2026-11-11", "Coffee\t15,00", "TOTAL\t15,00");
        assertEquals("ICA Nära Brastad", banner.merchant);
        ReceiptExtraction damaged = ReceiptParserTest.parse(SWEDISH, "Hemö", "Billdals Sto-marknad",
                "ORG.NR 550000-0000", "031-939250", "Coffee\t15,00", "TOTAL\t15,00");
        assertEquals("Hemköp", damaged.merchant);
        assertEquals("hemkop", damaged.merchantId);
        ReceiptExtraction unconfirmed = ReceiptParserTest.parse(SWEDISH, "Hemö", "Billdals Stormarknad",
                "Coffee\t15,00", "TOTAL\t15,00");
        assertEquals("Hemö", unconfirmed.merchant);
    }

    @Test public void splitSkuRowsAndSeparateQuantityLinesKeepTheirChargedAmounts() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Hardware Store", "2026-11-11", "123456 Hose fitting", "1\t9.90\t9.90",
                "123457 Garden spray", "* 19.90\t19.90", "Cleaning cloth\t10.00", "2 st x 5.00",
                "TOTAL\t39.80");
        assertEquals(3, scan.items.size());
        assertEquals("Hose fitting", scan.items.get(0).name);
        assertEquals("123456", scan.items.get(0).sku);
        assertEquals(990L, scan.items.get(0).amountMinor);
        assertEquals("Garden spray", scan.items.get(1).name);
        assertEquals(new BigDecimal("2"), scan.items.get(2).quantity);
        assertEquals(Long.valueOf(500), scan.items.get(2).unitPriceMinor);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void quantityExpressionsKeepWeightedRatesAndExcludeProductDimensions() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Hardware Store", "2026-11-11",
                "Paprika Röd", "0,205kg*59,84Kr/kg\t12,27",
                "Ceros lock", "1 X 390 00\t390,00", "Stockpot 30x22cm\t299,00",
                "1x Extra handle\t15,00", "TOTAL\t716,27");
        assertEquals(4, scan.items.size());
        assertQuantity(scan.items.get(0), "Paprika Röd", "0.205", 5984, 1227);
        assertQuantity(scan.items.get(1), "Ceros lock", "1", 39000, 39000);
        assertEquals("Stockpot 30x22cm", scan.items.get(2).name);
        assertTrue(scan.items.get(2).reviewReason.isEmpty());
        assertEquals("Extra handle", scan.items.get(3).name);
        assertEquals(new BigDecimal("1"), scan.items.get(3).quantity);
        assertNull(scan.items.get(3).unitPriceMinor);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void itemDescriptionCanPrecedeSkuAndVerifiedPriceColumns() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Outdoor Shop", "2026-11-11",
                "Locking carabiner", "A567\t1 X 390 00\t390,00", "TOTAL\t390,00");
        assertEquals(1, scan.items.size());
        assertEquals("A567", scan.items.get(0).sku);
        assertQuantity(scan.items.get(0), "Locking carabiner", "1", 39000, 39000);
    }

    @Test public void discountSummariesAndUnitPricesAreNotChargedTwice() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Market", "2026-11-11",
                "Pasta\t20.00", "4 st x 5.00", "Använt medlemserbjudande\t2.00\t2.00",
                "Summeri ng rabatter detta köp\t2.00", "Bonusgrundande belopp\t18.00",
                "ATT BEALA (4 ARTIKLAR)\t18.00", "KORTKÖP\t18.00");
        assertEquals(Long.valueOf(1800), scan.totalMinor);
        assertEquals(2, scan.items.size());
        assertEquals(ReceiptItem.Kind.DISCOUNT, scan.items.get(1).kind);
        assertEquals(-200, scan.items.get(1).amountMinor);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void printedSavingsCanConfirmOneDamagedDiscountOnAReconciledReceipt() {
        String[] start = {"Market", "2026-11-11", "Goods\t100,00", "Rabatt: goods\t6,32"};
        ReceiptExtraction recovered = ReceiptParserTest.parse(SWEDISH, start[0], start[1], start[2], start[3],
                "TOTAL\t83,68", "Erhållen rabatt:\t16,32", "Kontokort\t83,68");
        assertEquals(2, recovered.items.size());
        assertEquals(-1632, recovered.items.get(1).amountMinor);
        assertFalse(recovered.itemsNeedReview);
        assertEquals("16,32", recovered.items.get(1).evidence.get(2).text);

        ReceiptExtraction unconfirmed = ReceiptParserTest.parse(SWEDISH, start[0], start[1], start[2], start[3],
                "TOTAL\t83,68", "Erhållen rabatt:\t16,32");
        assertEquals(-632, unconfirmed.items.get(1).amountMinor);
        assertTrue(unconfirmed.itemsNeedReview);
        ReceiptExtraction multiple = ReceiptParserTest.parse(SWEDISH, start[0], start[1], start[2], start[3],
                "Rabatt: other\t1,00", "TOTAL\t82,68", "Erhållen rabatt:\t16,32", "Kontokort\t82,68");
        assertTrue(multiple.itemsNeedReview);
        assertEquals(-632, multiple.items.get(1).amountMinor);
    }

    @Test public void invoiceDescriptionContinuesSkuAndTaxFiguresAreExcluded() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Outdoor Store", "2026-11-11",
                "Artikel\tAntal\tPris\tTotalt", "Art.: T2091168\t2\t12.50\t25.00", "Namn: Titanium Spoon",
                "Totalt exkl. mons\t20.00", "Moms", "SE25\t5.00", "Totalt inkl. moms\t25.00");
        assertEquals(1, scan.items.size());
        assertEquals("T2091168", scan.items.get(0).sku);
        assertQuantity(scan.items.get(0), "Titanium Spoon", "2", 1250, 2500);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void signedDepositReturnAndTrailingTaxCodePreservePrintedAmounts() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Market", "2026-11-11",
                "Expedition\t35,00 0", "PANTRETUR\tr5,00", "& + Pant\t2,00", "TOTAL\t32,00");
        assertEquals(3, scan.items.size());
        assertEquals("0", scan.items.get(0).taxCode);
        assertEquals(3500, scan.items.get(0).amountMinor);
        assertEquals(ReceiptItem.Kind.DEPOSIT, scan.items.get(1).kind);
        assertEquals(-500, scan.items.get(1).amountMinor);
        assertEquals(ReceiptItem.Kind.DEPOSIT, scan.items.get(2).kind);
        assertFalse(scan.itemsNeedReview);
    }

    @Test public void prefixedDomainCanRecoverOneSplitHostWithoutTreatingLoyaltyIdsAsMerchants() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH,
                "Hemkö", "Billdals Stormarknad", "Produkt\t4,00",
                "Totalt\t4,00", "wWw.henk oP.se/kungsPor ten");
        assertEquals("Hemköp", scan.merchant);
        assertEquals("hemkop", scan.merchantId);
        ReceiptExtraction footer = ReceiptParserTest.parse(SWEDISH,
                "Medlemsnumner: 123456789", "uww.henkop.se/kungsporten");
        assertEquals("", footer.merchant);
    }

    @Test public void damagedMerchantUsesTheSellerRegistrationOrWebsite() {
        ReceiptExtraction registration = ReceiptParserTest.parse(SWEDISH, "netnet", "Town",
                "Vat.nr: SE556520413701", "Kassakvitto", "Accessory\t19,90", "TOTAL\t19,90");
        assertEquals("NetOnNet", registration.merchant);
        assertEquals("netonnet", registration.merchantId);
        ReceiptExtraction site = ReceiptParserTest.parse(SWEDISH, "netonet",
                "Kassakvitto", "Accessory\t19,90", "TOTAL\t19,90", "ps://www.netonnet.se/support");
        assertEquals("NetOnNet", site.merchant);

        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH, "NETNET",
                "Kundnummer: 5565204137", "Accessory\t19,90", "TOTAL\t19,90",
                "ps://partner.example/www.netonnet.se");
        assertEquals("NETNET", unrelated.merchant);
        assertEquals("", unrelated.merchantId);
    }

    @Test public void splitStoreNameAndBranchContactCorroborateADamagedLogo() {
        ReceiptExtraction split = ReceiptParserTest.parse(SWEDISH, "IA", "KVANTUM", "Kassakvitto",
                "Produce\t19,90", "TOTAL\t19,90", "Se www. ica. Se");
        assertEquals("ICA Kvantum", split.merchant);
        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH, "IA", "KVANTUM", "Kassakvitto",
                "Produce\t19,90", "TOTAL\t19,90");
        assertEquals("", unrelated.merchantId);
        ReceiptExtraction branch = ReceiptParserTest.parse(SWEDISH, "Hemkör", "Munkedal",
                "Telefon: 0524-10221", "Produce\t19,90", "TOTAL\t19,90");
        assertEquals("Hemköp", branch.merchant);
    }

    @Test public void printedCompanyNameCanSpanLinesAndExcludeRegistrationNumber() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        ReceiptExtraction split = ReceiptParserTest.parse(malaysia, "Simplified Tax Invoice",
                "EXAMPLE HARDWARE", "SDN. BHD.", "CO. REG NO: 125203-K", "Item\t12.32", "TOTAL\t12.32");
        assertEquals("EXAMPLE HARDWARE SDN. BHD.", split.merchant);
        ReceiptExtraction registration = ReceiptParserTest.parse(malaysia, "99 EXAMPLE MART S/B (125203-K)",
                "LOT 5", "GST ID: 000123456789", "Item\t12.32", "TOTAL\t12.32");
        assertEquals("99 EXAMPLE MART S/B", registration.merchant);
        ReceiptExtraction noContext = ReceiptParserTest.parse(Locale.UK, "Market", "Customer S/B",
                "Item\t12.32", "TOTAL\t12.32");
        assertEquals("Market", noContext.merchant);
    }

    @Test public void numberedBusinessIsDistinctFromItsStreetAddress() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        ReceiptExtraction shop = ReceiptParserTest.parse(malaysia, "118 Lantern House", "No.7G, Jalan Bunga 11,",
                "Date: 11-06-2018", "Tax Invoice", "Teh\t5.00", "Total\t5.00");
        assertEquals("118 Lantern House", shop.merchant);
        ReceiptExtraction addressOnly = ReceiptParserTest.parse(malaysia, "No.7G, Jalan Bunga 11,", "Jln. Bunga 11",
                "Tax Invoice", "Date: 11-06-2018", "Teh\t5.00", "Total\t5.00");
        assertTrue(addressOnly.merchant.isEmpty());
        ReceiptExtraction swedishAddress = ReceiptParserTest.parse(SWEDISH,
                "Norrängsvägen", "S90 36 Kullåkra", "Kassakvitto", "Te\t5,00", "Total\t5,00");
        assertTrue(swedishAddress.merchant.isEmpty());
    }

    @Test public void decimalWeightWithMissingZeroOrSpaceRequiresAnExactLineAmount() {
        for (String weight : new String[]{"0, 750kg", ",750kg"}) {
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken", "Kassakvitto",
                    "Lösvikt päron", weight + " x 64,00/kg\t48,00", "TOTAL\t48,00");
            assertEquals(1, scan.items.size());
            assertQuantity(scan.items.get(0), "Lösvikt päron", "0.750", 6400, 4800);
            assertEquals("kg", scan.items.get(0).quantityUnit);
            ReceiptExtraction disagrees = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken", "Kassakvitto",
                    "Lösvikt päron", weight + " x 64,00/kg\t49,00", "TOTAL\t49,00");
            assertTrue(disagrees.items.stream().noneMatch(i -> i.quantity != null));
        }
    }

    @Test public void dateLabelCanBeGluedToInvoiceNumberByOcr() {
        ReceiptExtraction scan = ReceiptParserTest.parse(Locale.UK,
                "The Corner Shop", "Coffee\t10.00", "TOTAL\t10.00", "INV NO: CS-0001DATE :\t20/01/2018");
        assertEquals("2018-01-20", scan.date);
        ReceiptExtraction expired = ReceiptParserTest.parse(Locale.UK,
                "The Corner Shop", "Coffee\t10.00", "TOTAL\t10.00", "Expires on 0001DATE : 20/01/2018");
        assertEquals("", expired.date);
    }

    @Test public void damagedTotalRequiresCountAndMatchingCardAmount() {
        for (String amount : new String[]{"309.75", "309. 75"}) {
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "CITY GROSS",
                    "Kvitto", "Mat\t309,75", "Tatalt 5 varor", "Totelt\t" + amount,
                    "Mottagel Kontokort\t309,75", "Moms% Moms Netto Brutto");
            assertEquals(Long.valueOf(30975), scan.totalMinor);
            assertEquals(1, scan.items.size());
            assertFalse(scan.itemsNeedReview);
        }
        ReceiptExtraction cash = ReceiptParserTest.parse(SWEDISH, "CITY GROSS",
                "Kvitto", "Mat\t309,75", "Tatalt 5 varor", "Totelt\t309,75", "Kontant\t309,75");
        assertNull(cash.totalMinor);
        assertEquals(1, cash.items.size());
        ReceiptExtraction purchase = ReceiptParserTest.parse(SWEDISH, "Kvartersbutiken",
                "Kvitto", "Totelt\t4,00", "TOTAL\t4,00", "Kontokort\t4,00");
        assertEquals(1, purchase.items.size());
        assertEquals("Totelt", purchase.items.get(0).name);
    }

    @Test public void shortenedBareFooterDateCannotOverrideCompleteDate() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "CITY GROSS",
                "Kvitto", "Mat\t309,75", "TOTAL\t309,75", "2026-11-11",
                "Du betjänades av en kassör", "2026-11-1");
        assertEquals("2026-11-11", scan.date);
        ReceiptExtraction contextual = ReceiptParserTest.parse(SWEDISH, "CITY GROSS",
                "Kvitto", "Mat\t309,75", "TOTAL\t309,75", "Kassa: 2026-11-1 21:52");
        assertEquals("2026-11-01", contextual.date);
    }

    @Test public void damagedCardLabelOnlySupportsANearbyCountedTotalAndPurchase() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Mat\t309,75", "Tatalt 5 varor", "Totelt\t309. 75 SEK",
                "Motfeset Kontokort\t309.75", "MAS ERCARD", "KÖP\t309 75 SEK");
        assertEquals(Long.valueOf(30975), scan.totalMinor);
        assertTrue(scan.totalCorroborated);
        assertFalse(scan.itemsNeedReview);
        ReceiptExtraction missingPurchase = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Mat\t309,75", "Tatalt 5 varor", "Totelt\t309. 75 SEK",
                "Motfeset Kontokort\t309.75", "MAS ERCARD");
        assertNull(missingPurchase.totalMinor);
        ReceiptExtraction anotherAmount = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Mat\t309,75", "Tatalt 5 varor", "Totelt\t309. 75 SEK",
                "Motfeset Kontokort\t309.75", "MAS ERCARD", "KÖP\t310 75 SEK");
        assertNull(anotherAmount.totalMinor);
    }

    @Test public void splitIcaNaraLogoNeedsTheDecoratedBranchBanner() {
        for (String logo : new String[]{"ICA", "IA"}) {
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "PLAYER 1", logo, "nära",
                    "*** ICA BRÄSTAD **", "Kvitto", "Bröd\t12,20", "Totalt\t12,20");
            assertEquals("ICA Nära Brästad", scan.merchant);
            assertEquals("ica", scan.merchantId);
            assertFalse(scan.issues.containsKey(ReceiptExtraction.Field.MERCHANT));
        }
        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH, "IA", "nära",
                "ICA Bröd", "Kvitto", "Bröd\t12,20", "Totalt\t12,20");
        assertNotEquals("ICA Nära Bröd", unrelated.merchant);
    }

    @Test public void aRepeatedTerminalTotalIsBackedWhenAnEarlierCheckoutAgrees() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Mat\t8,95", "TotaT\t8,95 kr", "Moms% Moms Netto Brutto",
                "Köp\t8,95", "Varav moms\t1,00", "Totalt SEK\t8,95");
        assertEquals(Long.valueOf(895), scan.totalMinor);
        assertTrue(scan.totalCorroborated);
        ReceiptExtraction noCheckout = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Mat\t8,95", "Köp\t8,95", "Varav moms\t1,00", "Totalt SEK\t8,95");
        assertFalse(noCheckout.totalCorroborated);
    }

    @Test public void shortenedCheckoutTimestampNeedsSameMinuteAndPrintedDatePrefix() {
        String[] clocks = {"21:52", "21:53"};
        String[] dates = {"2026-11-11", ""};
        for (int i = 0; i < clocks.length; i++) {
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "CITY GROSS", "Kvitto",
                    "Mat\t309,75", "TOTAL\t309,75", "TVR [redacted] ALD: [redacted]",
                    "2026-11-11 21 52:09 TSE: A800", "Kontaktlös", "Du betjänades av en kassör",
                    "[redacted]", "2026-11-1 " + clocks[i], "Kessa b/437");
            assertEquals(dates[i], scan.date);
        }
    }

    private static void assertQuantity(ReceiptItem item, String name, String quantity,
                                       long unitPrice, long lineAmount) {
        assertEquals(name, item.name);
        assertEquals(new BigDecimal(quantity), item.quantity);
        assertEquals(Long.valueOf(unitPrice), item.unitPriceMinor);
        assertEquals(lineAmount, item.amountMinor);
    }

    private static int count(List<ReceiptItem> items, ReceiptItem.Kind kind) {
        int count = 0;
        for (ReceiptItem item : items) if (item.kind == kind) count++;
        return count;
    }

    @Test public void documentMarkersDoNotTreatAnInvoiceAsUnpaidPaperwork() {
        assertTrue(ReceiptDocument.isNonReceipt("Förlängningserbjudande\nÅrspremie: 500 kr"));
        assertTrue(ReceiptDocument.isNonReceipt("Besiktningsprotokoll\nBesiktningsresultat: godkänt"));
        assertTrue(ReceiptDocument.isNonReceipt("Order: 51073\nArtikel Beskrivning Referens"));
        assertFalse(ReceiptDocument.isNonReceipt("Faktura\nOrder: 51073\nArtikel Beskrivning Referens"));
        assertFalse(ReceiptDocument.isNonReceipt("TAX INVOICE\nVehicle inspection report\nInspection result: passed"));
        assertFalse(ReceiptDocument.isNonReceipt("Market\nOrder: 51073\nThank you for visiting"));
    }

    @Test public void serviceScheduleStopsRecoveryOnlyWithoutEvidenceOfPayment() {
        String work = "Service A (Oljeserviee Plus)\nB=Service B (Underhållsservice)\nTilläggsomfattning:";
        assertTrue(ReceiptDocument.isNonReceipt(work));
        assertTrue(ReceiptDocument.isNonReceipt("Service A\nService B\nTilläggsomfattning:\n155.000 km"));
        assertFalse(ReceiptDocument.isNonReceipt("Service A\nService B\nÖvriga åtgärder"));
        assertFalse(ReceiptDocument.isNonReceipt(work + "\nAtt betala   1 500,00"));
        assertFalse(ReceiptDocument.isNonReceipt(work + "\nKontokort   1 500,00"));
    }

    @Test public void registeredSellerNamesCanWrapAndExcludeLicenseBrandAndCompanyNumber() {
        Locale malaysia = Locale.forLanguageTag("en-MY");
        ReceiptExtraction wrapped = ReceiptParserTest.parse(malaysia, "BRIGHT WOOD", "STATIONERY SDN. BHD.",
                "CO REG NO: 219008-K", "TAX INVOICE", "Paper\t12.30", "TOTAL\t12.30");
        assertEquals("BRIGHT WOOD STATIONERY SDN. BHD.", wrapped.merchant);
        ReceiptExtraction attached = ReceiptParserTest.parse(malaysia, "CONTENT STUDIO (JM0761170-K)",
                "Goods\t12.30", "TOTAL\t12.30");
        assertEquals("CONTENT STUDIO", attached.merchant);
        ReceiptExtraction license = ReceiptParserTest.parse(malaysia, "EXAMPLE FOODS SDN BHD(123456-K)",
                "LICENSEE OF MCDONALD'S", "MCDONALD'S Example Branch", "GST ID: 000123456789",
                "Goods\t12.30", "TOTAL\t12.30");
        assertEquals("EXAMPLE FOODS SDN BHD", license.merchant);
        ReceiptExtraction logo = ReceiptParserTest.parse(malaysia, "WELCOME TO OUR STORE",
                "STATIONERY SDN. BHD.", "CO REG NO: 219008-K", "Paper\t12.30", "TOTAL\t12.30");
        assertEquals("STATIONERY SDN. BHD.", logo.merchant);
    }

    @Test public void recoversANamedBarcodeItemWithAMissingCountBeforeTheMultiplySign() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Book Store", "Kvitto",
                "Klättring i Bohuslän", "9780123456789\tX\t400,00\t800,00", "Att betala\t800,00");
        assertEquals(1, scan.items.size());
        assertQuantity(scan.items.get(0), "Klättring i Bohuslän", "2", 40000, 80000);
        assertEquals("9780123456789", scan.items.get(0).sku);
        ReceiptExtraction ambiguous = ReceiptParserTest.parse(SWEDISH, "Book Store", "Kvitto",
                "Klättring i Bohuslän", "9780123456789\tX\t400,00\t800,05", "Att betala\t800,05");
        assertNull(ambiguous.items.get(0).quantity);
        ReceiptExtraction single = ReceiptParserTest.parse(SWEDISH, "Book Store", "Kvitto",
                "9780123456789\tX\t400,00\t800,00", "Att betala\t800,00");
        assertNull(single.items.get(0).quantity);
    }

    @Test public void onlyOneAlignedMissingDecimalCanBeRecoveredFromAnExactCardTotal() {
        String[] prefix = {"Example Market", "Kvitto", "Apples\t15,99", "Tortilla chips 500G\t2646",
                "Pasta\t23,62", "Bread\t18,00"};
        for (boolean corroborated : new boolean[]{true, false}) {
            String[] rows = Arrays.copyOf(prefix, prefix.length + (corroborated ? 2 : 1));
            rows[prefix.length] = "Totalt\t84,07";
            if (corroborated) rows[prefix.length + 1] = "Kontokort\t84,07";
            ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, rows);
            assertEquals(corroborated ? 4 : 3, scan.items.size());
            assertEquals(!corroborated, scan.itemsNeedReview);
            if (corroborated) {
                assertEquals(2646, scan.items.get(1).amountMinor);
                assertEquals("Tortilla chips 500G", scan.items.get(1).name);
            }
        }
        ReceiptExtraction code = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Apples\t15,99", "Adapter 2646", "Pasta\t23,62", "Bread\t18,00",
                "Totalt\t84,07", "Kontokort\t84,07");
        assertTrue(code.itemsNeedReview);
        assertEquals(3, code.items.size());
    }

    @Test public void damagedPerKiloSuffixNeedsAnExactPrintedLineAmount() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Paprika röd", "\t0,158kg*29,95kr/k9\t4,73", "Rabatti Paprika\t-0,01",
                "Totalt\t4,72", "Kontokort\t4,72");
        assertQuantity(scan.items.get(0), "Paprika röd", "0.158", 2995, 473);
        assertEquals(ReceiptItem.Kind.DISCOUNT, scan.items.get(1).kind);
        ReceiptExtraction mismatch = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Paprika röd", "\t0,158kg*29,95kr/k9\t4,75", "Totalt\t4,75");
        assertNull(mismatch.items.get(0).quantity);
    }

    @Test public void matchingDiscountCanExplainAPerKiloRateOnTheGrossLine() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Paprika röd", "\t0,158kg*29,95kr/k9\t4,74", "Rabatt: PAPRIKA 29,95/KG\t-0,01",
                "Totalt\t4,73", "Kontokort\t4,73");
        assertQuantity(scan.items.get(0), "Paprika röd", "0.158", 2995, 474);
        assertEquals(-1, scan.items.get(1).amountMinor);
        ReceiptExtraction unrelated = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Paprika röd", "\t0,158kg*29,95kr/k9\t4,74", "Rabatt: BROCCOLI 29,95/KG\t-0,01",
                "Totalt\t4,73", "Kontokort\t4,73");
        assertNull(unrelated.items.get(0).quantity);
    }

    @Test public void aProductSizeDoesNotHideAnExplicitQuantityAndRate() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Hardware", "Kvitto",
                "TRÄSKRUV 3 X 15. 200 ST.", "\t1*\t39.90\t39.90",
                "FOLIE 0.6 X 7.5 M\t2 * 149.00\t298.00",
                "Total\t337.90");
        assertEquals(2, scan.items.size());
        assertQuantity(scan.items.get(0), "TRÄSKRUV 3 X 15. 200 ST.", "1", 3990, 3990);
        assertQuantity(scan.items.get(1), "FOLIE 0.6 X 7.5 M", "2", 14900, 29800);
        ReceiptExtraction sizeOnly = ReceiptParserTest.parse(SWEDISH, "Example Hardware", "Kvitto",
                "FOLIE 0.6 X 7.5 M\t149.00", "Total\t149.00");
        assertNull(sizeOnly.items.get(0).quantity);
    }

    @Test public void aMatchingOfferCanSitBetweenTheNameAndSeparateQuantityRows() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Läsk Pepsi Max 20x33 cl", "Fr An 154,00 till\t129,90",
                "4 artiklar á", "\t129,9o\t519,60", "Totalt\t519,60");
        assertEquals(1, scan.items.size());
        assertQuantity(scan.items.get(0), "Läsk Pepsi Max 20x33 cl", "4", 12990, 51960);
        ReceiptExtraction conflict = ReceiptParserTest.parse(SWEDISH, "Example Market", "Kvitto",
                "Läsk Pepsi Max 20x33 cl", "Från 154,00 till\t128,90",
                "4 artiklar á", "\t129,9o\t519,60", "Totalt\t519,60");
        assertTrue(conflict.items.isEmpty() || conflict.items.get(0).quantity == null);
    }

    @Test public void aSeparateVariantLineCanCompleteTheNameAboveAnArticlePrice() {
        ReceiptExtraction scan = ReceiptParserTest.parse(SWEDISH, "Climbing Shop", "Kvitto",
                "Carabiner 18 cm", "6-pack", "356118\t1 X\t129,00\t129,00",
                "Mountain Gloves ||", "Large |", "GLOVE-MNT-L\t2 X\t249,00\t498,00",
                "Totalt\t627,00");
        assertEquals(2, scan.items.size());
        assertQuantity(scan.items.get(0), "Carabiner 18 cm 6-pack", "1", 12900, 12900);
        assertEquals("356118", scan.items.get(0).sku);
        assertQuantity(scan.items.get(1), "Mountain Gloves Large", "2", 24900, 49800);
        assertEquals("GLOVE-MNT-L", scan.items.get(1).sku);
        ReceiptExtraction separate = ReceiptParserTest.parse(SWEDISH, "Climbing Shop", "Kvitto",
                "Mountain Gloves\t249,00", "6-pack", "356118\t1 X\t129,00\t129,00",
                "Totalt\t378,00");
        assertEquals("6-pack", separate.items.get(1).name);
    }
}

package se.lecani.Receiptory;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/** Small bundled directory; no network lookup is needed to resolve an alias. */
final class MerchantDirectory {
    private MerchantDirectory() {}

    static final List<Merchant> ENTRIES = Collections.unmodifiableList(Arrays.asList(
            entry("bauhaus", "BAUHAUS", "Hardware", "bauhaus.se|bauhaus.com", "bauhaus"),
            entry("hemkop", "Hemköp", "Supermarket", "hemkop.se", "hemkop"),
            entry("clas-ohlson", "Clas Ohlson", "Hardware", "clasohlson.se|clasohlson.com", "clas ohlson"),
            entry("city-gross", "CITY GROSS", "Supermarket", "citygross.se", "city gross"),
            entry("willys", "Willys", "Supermarket", "willys.se", "willys"),
            entry("ica", "ICA", "Supermarket", "ica.se", "ica kvantum|ica supermarket|ica nara|maxi ica|ica"),
            entry("coop", "Coop", "Supermarket", "coop.se", "stora coop|coop"),
            entry("lidl", "Lidl", "Supermarket", "lidl.se", "lidl"),
            entry("pressbyran", "Pressbyrån", "Supermarket", "pressbyran.se", "pressbyran"),
            entry("systembolaget", "Systembolaget", "", "systembolaget.se", "systembolaget"),
            entry("apoteket", "Apoteket", "Health", "apoteket.se", "apoteket"),
            entry("apotek-hjartat", "Apotek Hjärtat", "Health", "apotekhjartat.se", "apotek hjartat"),
            entry("ikea", "IKEA", "Hardware", "ikea.com", "ikea"),
            entry("biltema", "Biltema", "Hardware", "biltema.se|biltema.no|biltema.com", "biltema|bil tema"),
            entry("netonnet", "NetOnNet", "Hardware", "netonnet.se|netonnet.no", "netonnet|net on net"),
            entry("kronans-apotek", "Kronans Apotek", "Health", "kronansapotek.se", "kronans apotek"),
            entry("naturkompaniet", "Naturkompaniet", "", "naturkompaniet.se", "naturkompaniet"),
            entry("rusta", "Rusta", "Hardware", "rusta.com", "rusta"),
            entry("byggmax", "Byggmax", "Hardware", "byggmax.se", "byggmax"),
            entry("hornbach", "Hornbach", "Hardware", "hornbach.se", "hornbach"),
            entry("walmart", "Walmart", "Supermarket", "walmart.com", "walmart"),
            entry("target", "Target", "", "target.com", "target"),
            entry("costco", "Costco", "Supermarket", "costco.com", "costco"),
            entry("kroger", "Kroger", "Supermarket", "kroger.com", "kroger"),
            entry("whole-foods", "Whole Foods", "Supermarket", "wholefoodsmarket.com", "whole foods"),
            entry("trader-joes", "Trader Joe's", "Supermarket", "traderjoes.com", "trader joe's|trader joes"),
            entry("aldi", "ALDI", "Supermarket", "aldi.us|aldi.co.uk", "aldi"),
            entry("tesco", "Tesco", "Supermarket", "tesco.com", "tesco"),
            entry("sainsburys", "Sainsbury's", "Supermarket", "sainsburys.co.uk", "sainsbury's|sainsburys"),
            entry("mcdonalds", "McDonald's", "Restaurant", "mcdonalds.com", "mcdonald's|mcdonalds"),
            entry("starbucks", "Starbucks", "Restaurant", "starbucks.com", "starbucks")
    ));

    static Merchant exact(String header) {
        for (Merchant merchant : ENTRIES) {
            if (merchant.exactPrefix(header) != null) return merchant;
        }
        return null;
    }

    private static Merchant entry(String id, String name, String category, String domains, String aliases) {
        return new Merchant(id, name, category, domains.split("\\|"), aliases.split("\\|"));
    }

    static final class Merchant {
        final String id;
        final String name;
        final String category;
        final String[] aliases;
        final String[] domains;
        final Pattern domain;

        private Merchant(String id, String name, String category, String[] domains, String[] aliases) {
            this.id = id;
            this.name = name;
            this.category = category;
            this.aliases = aliases;
            this.domains = domains;
            StringBuilder hosts = new StringBuilder();
            for (String host : domains) {
                if (hosts.length() > 0) hosts.append('|');
                hosts.append(Pattern.quote(host));
            }
            // Match the actual host, including OCR-damaged www prefixes, never a URL path
            // or a deceptive suffix such as hemkop.se.example.org.
            domain = Pattern.compile("(?<![a-z0-9._/@-])(?:(?:https?|t{1,2}ps?|ps?)://)?(?:[a-z]{2,3}\\.)?(?:"
                    + hosts + ")(?![a-z0-9.-])(?=$|[/\\s),:;])");
        }

        String exactPrefix(String header) {
            for (String alias : aliases) {
                if (header.equals(alias) || header.startsWith(alias + " ")) return alias;
            }
            return null;
        }
    }
}

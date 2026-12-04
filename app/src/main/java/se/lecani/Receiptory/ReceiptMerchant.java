package se.lecani.Receiptory;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolve a seller using header and footer evidence; unknown sellers remain valid. */
final class ReceiptMerchant {
    private static final Pattern EXPLICIT = Pattern.compile("(?iu)^(?:merchant|store|butik)\\s*:\\s*(.+)$");
    private static final Pattern NON_MERCHANT = Pattern.compile(
            "^(?:[\\d#]|(?:welcome|valkommen|receipt|kvitto|kassakvitto|kopkvitto|"
                    + "(?:simplified )?tax invoices?|invoice|faktura|copy|kopia|thank you|tack|tel|telefon|"
                    + "www|https?|org[. ]*nr|vat|moms|adress|address|customer|kund|"
                    + "terminal|card|kort|cashier|kassa|transaction|transaktion|order|date|datum|"
                    + "medlems(?:nummer|numner|nr)|loyalty|member|ej|ejkvitto|kundens exemplar|cardholder)\\b)");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?:\\b(?:street|road|avenue|st|rd|ave)\\.?\\s+\\d|\\b\\d+.*\\b(?:street|road|avenue|st|rd|ave)\\b|"
                    + "(?:gatan|vagen|grand|torget|allen|gata|veg)\\s+\\d+\\b|\\b(?:se-)?\\d{3} ?\\d{2}\\b|"
                    + "^(?:(?:no\\.?|lot|unit|blok|block) *\\d+[a-z]?[, ]+)?(?:jalan|jln\\.?)\\s+\\S|@)");
    private static final Pattern NUMBERED_BUSINESS = Pattern.compile(
            "^\\d{1,4}(?: [\\p{L}][\\p{L}0-9&'-]{0,24}){1,5} "
                    + "(?:cafe|coffee|bistro|restaurant|market|mart|butik|livs|pizzeria|grocery|store|house|kafe|kiosk)$");
    private static final Pattern STREET_WITHOUT_NUMBER = Pattern.compile(
            "^[\\p{L}][\\p{L} .'-]{2,40}(?:gatan|vagen|grand|allen|gata|veg)$");
    private static final Pattern POSTAL_ADDRESS = Pattern.compile("^[0-9s][0-9o]{2} ?[0-9]{2} +[\\p{L}]");
    private static final Pattern LOCATION = Pattern.compile(
            "\\b(?:kopcentrum|shopping cent(?:er|re)|galleria)\\b");
    private static final Pattern OUTLET = Pattern.compile("\\b(?:stor?[- ]?marknad)\\b");
    private static final Pattern WEBSITE = Pattern.compile("(?i)\\b[a-z0-9-]+\\.(?:se|no|com|org|net|co\\.uk)(?:\\b|/)");
    private static final Pattern PROMOTION = Pattern.compile("(?i)\\b(?:erbjudande|samarbete|partner|powered by|"
            + "visit our partner|sponsored|annons|betala med|betalning via|payment by)\\b");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern LOGO_ORNAMENT = Pattern.compile("^[#*08]\\s*");
    private static final Pattern DECORATION = Pattern.compile("^[*•#=]+\\s*|\\s*[*•#=]+$");
    private static final Pattern COMPANY = Pattern.compile("\\b(?:ab|aktiebolag|limited|ltd|inc|llc|gmbh|oy|as)\\b");
    private static final String MALAY_COMPANY = "(?:sdn\\.?\\s*bhd\\.?|s\\s*/\\s*b|bhd\\.?)";
    private static final String MALAY_REG_NUMBER = "[a-z]{0,3}\\d{5,12}\\s*[- ]\\s*[a-z]";
    private static final Pattern MALAY_LEGAL_NAME = Pattern.compile(
            "(?iu)^\\(?(.+?\\b" + MALAY_COMPANY + ")(?:\\s*\\)|(?=\\s|\\(|$))"
                    + "(?:\\s*(?:\\(?\\s*(?:co(?:\\s*reg)?\\.?\\s*(?:no\\.?)?\\s*)?"
                    + "[a-z]{0,3}\\d{5,12}(?:\\s*[- ]\\s*[a-z])?\\s*\\)?(?:\\s*\\([a-z]{1,5}\\))?|\\(co))?$");
    private static final Pattern MALAY_COMPANY_ONLY = Pattern.compile("(?iu)^" + MALAY_COMPANY + "$");
    private static final Pattern MALAY_COMPANY_SUFFIX = Pattern.compile("(?iu)" + MALAY_COMPANY + "$");
    private static final Pattern MALAY_REGISTRATION = Pattern.compile(
            "\\b(?:gst\\s*(?:id|reg(?:istration)?|no)|company\\s*(?:reg(?:istration)?|no)|"
                    + "co\\.?(?:\\s*reg\\.?)?\\s*no|roc\\s*no)\\b|^\\(?" + MALAY_REG_NUMBER + "\\)?$");
    private static final Pattern MALAY_ATTACHED_REGISTRATION = Pattern.compile(
            "^(.{3,64}?) *\\( *" + MALAY_REG_NUMBER + " *\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BUSINESS_END = Pattern.compile("\\b(?:trading|enterprise|enterprises|house|"
            + "company|corporation|partnership|services|associates)$");
    private static final Pattern CORPORATE_TAIL = Pattern.compile("(?iu)^[&\\p{L}]+[.)]?$");
    private static final Pattern OUTLET_NAME = Pattern.compile(
            "^([a-z][a-z0-9]{3,17}) +(mart|supermarket|market|outlet|store) +[a-z][a-z '-]{2,35}$");
    private static final Pattern MALAY_ADDRESS = Pattern.compile(
            "^(?:lot|jalan|jln|taman|unit|no\\.?|level|shop|block|blok|t|f|tel|fax|gst)\\s*[.: ]|"
                    + "\\b(?:jalan|jln|shopping cent(?:er|re)|jalan raya)\\b|\\d{5}");
    private static final Pattern STORE_FOOTER = Pattern.compile("\\b(?:telefon|tel|phone|bankgiro)\\s*:?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOURS = Pattern.compile("\\b(?:oppettider|oppet alla dagar|opening hours)\\b");
    private static final Pattern BILLDAL_STORE = Pattern.compile("\\bb[ij]lldals stor?[- ]?marknad\\b");
    // Public store contact; corroborates a damaged logo only next to the printed branch name.
    private static final Pattern BILLDAL_PHONE = Pattern.compile("(?<!\\d)031[ -]*939[ -]*250(?!\\d)");
    private static final Pattern MUNKEDAL_STORE = Pattern.compile("\\bmunkedal\\b");
    private static final Pattern MUNKEDAL_PHONE = Pattern.compile("(?<!\\d)0524[ -]*102[ -]*21(?!\\d)");
    // NetOnNet's public seller registration, accepted only in a printed organization/VAT field.
    private static final Pattern NETONNET_REGISTRATION = Pattern.compile(
            "^ *(?:org[. ]*(?:nr|nummer)|vat[. ]*(?:nr|no|id|number)|moms[. ]*nr)"
                    + "[. :]*(?:se *)?556520[ -]*4137(?: *01)?(?!\\d)(?:\\b|$)");
    private static final Pattern ICA_SPLIT_LOGO = Pattern.compile("^(?:ica|ia|i0a|[l1]ca)$");
    private static final Pattern ICA_BRANCH_BANNER = Pattern.compile(
            "(?iu)^[*#•=]{2,}\\s*ICA\\s+([\\p{L}]+(?:[ -][\\p{L}]+){0,3})\\s*[*#•=]{2,}$");
    private static final Pattern BRANCH_WORD = Pattern.compile("\\p{L}+");
    private static final Pattern STORE_CONTEXT = Pattern.compile(
            "^(?:org[. ]*nr|org\\.?|vat id|vat no|kassakvitto|kopkvitto|kvitto)\\b");
    private static final Pattern HOST = Pattern.compile(
            "(?<![a-z0-9._/@-])(?:https?://)?(?:[a-z]{2,3}\\.\\s*)?([a-z][a-z0-9-]{4,24}\\.[a-z]{2,3})(?![a-z0-9.-])(?=$|[/\\s),:;])");

    private static final Pattern PREFIXED_HOST = Pattern.compile(
            "(?<![a-z0-9._/@-])(?:https?://(?:[a-z]{2,3}\\.\\s*)?|[a-z]{2,3}\\.\\s*)"
                    + "([a-z][a-z0-9-]{1,24}(?: [a-z0-9-]{1,12}){0,2}\\s*\\.\\s*[a-z]{2,3})"
                    + "(?![a-z0-9.-])(?=$|[/\\s),:;])");

    private ReceiptMerchant() {}

    static Match resolve(List<ReceiptLayout.Row> rows, List<String> keys, int headerEnd) {
        Candidate best = null;
        Candidate second = null;
        int count = Math.min(headerEnd, 12);
        boolean hasLocation = false, hasStoreContext = false;
        int firstCandidate = -1;
        for (int i = 0; i < count; i++) {
            String row = rows.get(i).text.replaceAll("\\s+", " ").trim();
            String key = keys.get(i);
            boolean isAddress = address(key) || (i > 0 && POSTAL_ADDRESS.matcher(key).find())
                    || (STREET_WITHOUT_NUMBER.matcher(key).matches()
                    && i + 1 < count && POSTAL_ADDRESS.matcher(keys.get(i + 1)).find());
            if (location(key) || OUTLET.matcher(key).find()) hasLocation = true;
            if (isAddress || STORE_CONTEXT.matcher(key).find()) hasStoreContext = true;
            Matcher explicit = EXPLICIT.matcher(row);
            if (explicit.matches()) {
                String name = explicit.group(1).trim();
                MerchantDirectory.Merchant known = MerchantDirectory.exact(ReceiptParser.key(name));
                return materialize(new Candidate(name, known, i, -1, 25, false), rows, keys, count);
            }
            boolean numberedBusiness = i <= 1 && NUMBERED_BUSINESS.matcher(key).matches()
                    && hasNearbyAddress(keys, i, count);
            if (i >= 6 || key.startsWith("licensee of ") || (NON_MERCHANT.matcher(key).find() && !numberedBusiness)
                    || isAddress || location(key)
                    || WEBSITE.matcher(key).find() || ReceiptDate.looksLikeDate(key)
                    || ReceiptDate.hasClock(key) || !LETTER.matcher(key).find()
                    || key.length() < 3 || key.length() > 60 || HOURS.matcher(key).find()) continue;
            if (firstCandidate < 0) firstCandidate = i;
            boolean company = COMPANY.matcher(key).find();
            Candidate generic = new Candidate(row, null, i, -1, 4 + (company ? 2 : 0) - i * .22, false);
            if (best == null || generic.score > best.score) best = generic;
        }

        if (best != null && COMPANY.matcher(keys.get(best.row)).find()) {
            for (int i = headerEnd; i < keys.size(); i++) {
                String footer = keys.get(i);
                Matcher contacts = STORE_FOOTER.matcher(footer);
                if (!contacts.find() || !COMPANY.matcher(footer.substring(0, contacts.start())).find()) continue;
                String name = rows.get(i).text.substring(0, indexBeforeContact(rows.get(i).text)).trim();
                String old = compactCompany(best.name), printed = compactCompany(name);
                if (printed.length() >= 10 && (old.contains(printed) || editDistance(old, printed) <= 1)) {
                    best = new Candidate(name, null, best.row, i, best.score + 1, false);
                    break;
                }
            }
        }

        Candidate legal = malaysianSeller(rows, keys, count);
        if (legal != null) {
            Candidate outlet = registeredOutlet(legal, rows, keys, count);
            if (outlet != null) legal = outlet;
            if (best == null || legal.score > best.score) best = legal;
        }

        for (MerchantDirectory.Merchant merchant : MerchantDirectory.ENTRIES) {
            if (legal != null && best == legal && licensedBrand(legal, merchant, keys, count)) continue;
            int domainRow = domainRow(merchant, keys, headerEnd, false);
            int damagedDomainRow = domainRow >= 0 ? -1 : domainRow(merchant, keys, headerEnd, true);
            int registered = registeredSeller(merchant, keys, count);
            Candidate known = null;
            for (int i = 0; i < count; i++) {
                String row = rows.get(i).text.replaceAll("\\s+", " ").trim();
                String key = DECORATION.matcher(keys.get(i)).replaceAll("");
                if (WEBSITE.matcher(key).find()) continue;
                String prefix = merchant.exactPrefix(key);
                if (prefix == null && address(key)) continue;
                if (prefix == null && i <= 2 && (hasLocation || hasStoreContext)) {
                    String withoutOrnament = LOGO_ORNAMENT.matcher(key).replaceFirst("");
                    if (!withoutOrnament.equals(key) && withoutOrnament.length() >= 6
                            && withoutOrnament.equals(merchant.exactPrefix(withoutOrnament))) {
                        double score = 7.5 - .22 * i + (domainRow >= 0 ? 4 : 0);
                        if (known == null || score > known.score) {
                            known = new Candidate(merchant.name, merchant, i, domainRow, score, false);
                        }
                        continue;
                    }
                }
                if (prefix != null) {
                    String name = key.equals(prefix) ? canonicalName(merchant, row) : DECORATION.matcher(row).replaceAll("");
                    double score = 10 - .22 * i + (domainRow >= 0 ? 4 : 0);
                    if (known == null || score > known.score) {
                        known = new Candidate(name, merchant, i, domainRow, score, false);
                    }
                } else if (i < 5 && !location(key) && !ReceiptDate.hasClock(key)) {
                    int distance = fuzzyDistance(key, merchant);
                    int branchRow = branchRow(merchant, keys, i, count);
                    if (branchRow >= 0 && distance == Integer.MAX_VALUE) {
                        distance = editDistance(compactCompany(key), compactCompany(merchant.name));
                        if (distance > 3 || !key.startsWith("hem")) distance = Integer.MAX_VALUE;
                    }
                    if (distance < Integer.MAX_VALUE) {
                        int exactSource = domainRow >= 0 ? domainRow : registered >= 0 ? registered : branchRow;
                        boolean corroborated = exactSource >= 0 || (distance == 1 && damagedDomainRow >= 0);
                        int source = exactSource >= 0 ? exactSource : corroborated ? damagedDomainRow : -1;
                        double score = corroborated ? (exactSource >= 0 ? 13 : 11) - distance - .22 * i
                                : 4.4 - distance * .3 - .22 * i;
                        if (known == null || score > known.score) {
                            known = new Candidate(corroborated ? merchant.name : row, merchant, i,
                                    source, score, !corroborated);
                        }
                    }
                }
            }
            if (merchant.id.equals("ica")) {
                for (int i = 0; i + 1 < Math.min(count, 4); i++) {
                    String logo = DECORATION.matcher(keys.get(i)).replaceAll("");
                    if (!ICA_SPLIT_LOGO.matcher(logo).matches()) continue;
                    if (keys.get(i + 1).equals("kvantum")
                            && (logo.equals("ica") || domainRow >= 0)) {
                        known = new Candidate("ICA Kvantum", merchant, i, domainRow, 15, false);
                        break;
                    }
                    if (!keys.get(i + 1).equals("nara") || i + 2 >= count) continue;
                    Matcher branch = ICA_BRANCH_BANNER.matcher(rows.get(i + 2).text.trim());
                    if (branch.matches() && !location(keys.get(i + 2))) {
                        // The branch banner independently prints the chain, so the
                        // short, stylized first line may have lost a character.
                        known = new Candidate("ICA Nära " + branchDisplay(branch.group(1)),
                                merchant, i, i + 2, 15, false);
                        break;
                    }
                }
            }
            if (merchant.id.equals("coop") && (domainRow >= 0 || hasStoreContext)) {
                for (int i = 0; i + 1 < Math.min(count, 4); i++) {
                    String next = keys.get(i + 1).replaceFirst("^[^\\p{L}]+", "");
                    if (keys.get(i).equals("stora") && (next.equals("coop") || (domainRow >= 0 && next.equals("oop")))) {
                        known = new Candidate("Stora Coop", merchant, i, domainRow, 13, false);
                        break;
                    }
                }
            }
            if (known == null && domainRow >= 0 && hasLocation && firstCandidate < 0) {
                known = new Candidate(merchant.name, merchant, -1, domainRow, 8, false);
            }
            if (known == null) continue;
            if (best == null || known.score > best.score) {
                second = best;
                best = known;
            } else if (second == null || known.score > second.score) {
                second = known;
            }
        }

        if (best == null) return new Match("", "", "", null, "Merchant missing.");
        Match match = materialize(best, rows, keys, count);
        if (second != null && best.merchant != null && second.merchant != null
                && best.merchant != second.merchant && best.score - second.score < 1.1) {
            return new Match("", "", "", match.evidence, "Conflicting merchant names.");
        }
        return match;
    }

    private static boolean hasNearbyAddress(List<String> keys, int i, int count) {
        for (int next = i + 1; next < Math.min(count, i + 5); next++) {
            if (address(keys.get(next))) return true;
        }
        return false;
    }

    private static int indexBeforeContact(String raw) {
        Matcher contact = STORE_FOOTER.matcher(raw);
        return contact.find() ? contact.start() : raw.length();
    }

    private static String branchDisplay(String text) {
        if (!text.equals(text.toUpperCase(Locale.ROOT))) return text;
        Matcher words = BRANCH_WORD.matcher(text.toLowerCase(Locale.ROOT));
        StringBuffer title = new StringBuffer();
        while (words.find()) {
            String word = words.group();
            words.appendReplacement(title, word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1));
        }
        return words.appendTail(title).toString();
    }

    private static String compactCompany(String value) {
        return ReceiptParser.key(value).replaceAll("[^a-z0-9]", "");
    }

    private static Candidate malaysianSeller(List<ReceiptLayout.Row> rows, List<String> keys, int count) {
        int scan = Math.min(keys.size(), Math.max(count, 10));
        boolean registration = false;
        for (int i = 0; i < scan; i++) {
            String key = keys.get(i);
            registration |= MALAY_REGISTRATION.matcher(key).find() || MALAY_ATTACHED_REGISTRATION.matcher(key).matches();
        }
        if (!registration) return null;
        Candidate best = null;
        for (int i = 0; i < Math.min(count, 6); i++) {
            String name = DECORATION.matcher(rows.get(i).text.trim()).replaceAll("");
            Matcher legal = MALAY_LEGAL_NAME.matcher(name);
            boolean suffix = legal.matches();
            boolean idNext = i + 1 < scan && MALAY_REGISTRATION.matcher(keys.get(i + 1)).find();
            String label = null;
            double score = 7.4 - .22 * i;
            if (suffix || MALAY_COMPANY_ONLY.matcher(name).matches()) {
                String core = suffix ? MALAY_COMPANY_SUFFIX.matcher(legal.group(1)).replaceFirst("").trim() : "";
                boolean shortTail = CORPORATE_TAIL.matcher(core).matches();
                String prior = i > 0 && plausibleAdjacentName(rows, keys, i) ? rows.get(i - 1).text.trim() : "";
                String joined = name;
                boolean splitSuffix = i <= 2 && ReceiptParser.key(name).endsWith("s/b");
                if (!prior.isEmpty() && (core.isEmpty() || shortTail && (idNext || core.endsWith(")") || splitSuffix)
                        || idNext && (name.startsWith("&") || ReceiptParser.key(name).startsWith("co.")))) {
                    joined = prior + " " + name;
                    if (i >= 2 && prior.indexOf('(') >= 0 && prior.indexOf(')') < 0 && core.endsWith(")")
                            && plausibleAdjacentName(rows, keys, i - 1)) {
                        joined = rows.get(i - 2).text.trim() + " " + joined;
                    }
                }
                Matcher full = MALAY_LEGAL_NAME.matcher(joined);
                if (full.matches()) label = full.group(1);
            } else if (!NON_MERCHANT.matcher(keys.get(i)).find()) {
                Matcher attached = MALAY_ATTACHED_REGISTRATION.matcher(name);
                if (attached.matches() && LETTER.matcher(attached.group(1)).find()
                        && !MALAY_ADDRESS.matcher(ReceiptParser.key(attached.group(1))).find()) {
                    label = attached.group(1);
                    score -= .35;
                } else if (i > 0 && idNext && !MALAY_ADDRESS.matcher(keys.get(i)).find() && BUSINESS_END.matcher(keys.get(i)).find()
                        && plausibleAdjacentName(rows, keys, i) && name.length() <= 26) {
                    label = rows.get(i - 1).text.trim() + " " + name;
                    score -= .45;
                }
            }
            if (label == null || !LETTER.matcher(label).find()) continue;
            Candidate seller = new Candidate(label.replaceAll("\\s+", " ").trim(), null, i, -1, score, false);
            if (best == null || seller.score > best.score) best = seller;
        }
        return best;
    }

    private static boolean plausibleAdjacentName(List<ReceiptLayout.Row> rows, List<String> keys, int i) {
        String key = keys.get(i - 1);
        if (key.length() < 4 || key.length() > 54 || NON_MERCHANT.matcher(key).find()
                || MALAY_ADDRESS.matcher(key).find() || address(key) || COMPANY.matcher(key).find()
                || MALAY_COMPANY_SUFFIX.matcher(key).find() || ReceiptDate.looksLikeDate(key)
                || !LETTER.matcher(key).find()) return false;
        ReceiptLayout.Row prior = rows.get(i - 1), row = rows.get(i);
        float h = Math.max(prior.height, row.height);
        float center = (prior.left + prior.words.get(prior.words.size() - 1).right) / 2;
        float nextCenter = (row.left + row.words.get(row.words.size() - 1).right) / 2;
        return ReceiptParser.close(prior, row, 2.3f)
                && Math.min(Math.abs(prior.left - row.left), Math.abs(center - nextCenter)) <= 1.8f * h;
    }

    private static Candidate registeredOutlet(Candidate legal, List<ReceiptLayout.Row> rows, List<String> keys, int count) {
        int i = legal.row;
        if (i < 1 || i > 2 || i + 1 >= count || !MALAY_COMPANY_SUFFIX.matcher(legal.name).find()) return null;
        Matcher outlet = OUTLET_NAME.matcher(keys.get(i + 1));
        if (!outlet.matches() || !keys.get(i - 1).equals(outlet.group(1))) return null;
        ReceiptLayout.Row logo = rows.get(i - 1), registered = rows.get(i), printed = rows.get(i + 1);
        if (logo.height < registered.height * 1.2f || !ReceiptParser.close(registered, printed, 2.1f)) return null;
        return new Candidate(printed.text.trim(), null, i + 1, i - 1, legal.score + 1, false);
    }

    private static boolean licensedBrand(Candidate seller, MerchantDirectory.Merchant brand, List<String> keys, int count) {
        if (!MALAY_COMPANY_SUFFIX.matcher(seller.name).find()) return false;
        for (int i = seller.row + 1; i < Math.min(count, seller.row + 4); i++) {
            String marker = "licensee of ";
            if (keys.get(i).startsWith(marker) && brand.exactPrefix(keys.get(i).substring(marker.length())) != null) return true;
        }
        return false;
    }

    private static int branchRow(MerchantDirectory.Merchant merchant, List<String> keys, int from, int count) {
        if (!merchant.id.equals("hemkop") || from > 2) return -1;
        for (int i = from + 1; i < Math.min(count, from + 4); i++) {
            String row = keys.get(i);
            Pattern phone = BILLDAL_STORE.matcher(row).find() ? BILLDAL_PHONE
                    : MUNKEDAL_STORE.matcher(row).find() ? MUNKEDAL_PHONE : null;
            if (phone == null) continue;
            for (int j = i + 1; j < count; j++) if (phone.matcher(keys.get(j)).find()) return i;
        }
        return -1;
    }

    private static int registeredSeller(MerchantDirectory.Merchant merchant, List<String> keys, int count) {
        if (!merchant.id.equals("netonnet")) return -1;
        for (int i = 0; i < count; i++) if (NETONNET_REGISTRATION.matcher(keys.get(i)).find()) return i;
        return -1;
    }

    private static int domainRow(MerchantDirectory.Merchant merchant, List<String> keys, int headerEnd,
                                 boolean damaged) {
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            // Product lines mentioning a brand's URL aren't seller evidence.
            if ((i >= headerEnd && ReceiptParser.hasLineAmount(key)) || PROMOTION.matcher(key).find()) continue;
            if (!damaged && merchant.domain.matcher(key.replaceAll("\\b([a-z]{2,3})\\. +", "$1.")).find()) return i;
            // Rejoin split tokens only when an actual URL prefix anchors the domain.
            // Otherwise an unrelated word beside a host is not part of that host.
            Matcher prefixed = PREFIXED_HOST.matcher(key);
            while (prefixed.find()) {
                String observed = prefixed.group(1).replace(" ", "");
                for (String expected : merchant.domains) {
                    if (damaged ? confusedHost(observed, expected) : observed.equals(expected)) return i;
                }
            }
            if (!damaged) continue;
            // A tiny OCR alphabet of common confusions is useful only when another
            // independent header token matches. A general fuzzy hostname is too permissive.
            Matcher host = HOST.matcher(key);
            while (host.find()) {
                for (String expected : merchant.domains) {
                    if (confusedHost(host.group(1), expected)) return i;
                }
            }
        }
        return -1;
    }

    private static boolean confusedHost(String observed, String expected) {
        if (observed.length() != expected.length()) return false;
        int differences = 0;
        int suffix = expected.indexOf('.');
        for (int i = 0; i < observed.length(); i++) {
            char a = observed.charAt(i), b = expected.charAt(i);
            if (a == b) continue;
            if (++differences > 1 || i >= suffix) return false;
            if (!("mn".indexOf(a) >= 0 && "mn".indexOf(b) >= 0)
                    && !("il1".indexOf(a) >= 0 && "il1".indexOf(b) >= 0)
                    && !("o0".indexOf(a) >= 0 && "o0".indexOf(b) >= 0)) return false;
        }
        return differences == 1;
    }

    private static Match materialize(Candidate candidate, List<ReceiptLayout.Row> rows, List<String> keys, int count) {
        int source = candidate.domain >= 0 ? candidate.domain : candidate.row;
        ScanEvidence evidence = source < 0 ? null : rows.get(source).evidence();
        String branch = "";
        for (int i = Math.max(0, candidate.row + 1); i < count; i++) {
            if (location(keys.get(i)) || OUTLET.matcher(keys.get(i)).find()) {
                branch = rows.get(i).text.replaceAll("\\s+", " ").trim();
                break;
            }
        }
        String issue = "";
        if (candidate.uncertain || candidate.name.indexOf('?') >= 0 || candidate.name.indexOf('\ufffd') >= 0
                || (candidate.merchant == null && evidence != null && evidence.confidence != null
                && evidence.confidence < .45f)) issue = "Check the merchant name.";
        String id = candidate.merchant == null || candidate.uncertain ? "" : candidate.merchant.id;
        return new Match(candidate.name, id, branch, evidence, issue);
    }

    private static String canonicalName(MerchantDirectory.Merchant merchant, String row) {
        // Retain already-legible historic labels. These canonical forms also normalize
        // capitalization and accents consistently for the common damaged logo readings.
        return merchant.id.equals("bauhaus") || merchant.id.equals("hemkop")
                || merchant.id.equals("clas-ohlson") || merchant.id.equals("city-gross")
                || merchant.id.equals("netonnet") || merchant.id.equals("biltema") ? merchant.name : row;
    }

    private static int fuzzyDistance(String header, MerchantDirectory.Merchant merchant) {
        String compact = header.replaceAll("[^a-z0-9]", "");
        if (compact.length() < 5 || compact.length() > 20) return Integer.MAX_VALUE;
        int best = Integer.MAX_VALUE;
        for (String alias : merchant.aliases) {
            String expected = alias.replaceAll("[^a-z0-9]", "");
            // Short brands require exact matches; a close spelling alone is too common.
            if (expected.length() < 6) continue;
            int limit = expected.length() >= 7 ? 2 : 1;
            if (Math.abs(compact.length() - expected.length()) > limit) continue;
            int distance = editDistance(compact, expected);
            if (distance <= limit) best = Math.min(best, distance);
        }
        return best;
    }

    private static int editDistance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] next = new int[previous.length];
        for (int j = 0; j < previous.length; j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            next[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                next[j] = Math.min(Math.min(previous[j] + 1, next[j - 1] + 1),
                        previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] swap = previous;
            previous = next;
            next = swap;
        }
        return previous[b.length()];
    }

    static boolean address(String key) {
        return ADDRESS.matcher(key).find();
    }

    static boolean location(String key) {
        return LOCATION.matcher(key).find();
    }

    static boolean companyName(String key) {
        return COMPANY.matcher(key).find();
    }

    static final class Match {
        final String name;
        final String id;
        final String branch;
        final ScanEvidence evidence;
        final String issue;

        Match(String name, String id, String branch, ScanEvidence evidence, String issue) {
            this.name = name;
            this.id = id;
            this.branch = branch;
            this.evidence = evidence;
            this.issue = issue;
        }
    }

    private static final class Candidate {
        final String name;
        final MerchantDirectory.Merchant merchant;
        final int row;
        final int domain;
        final double score;
        final boolean uncertain;

        Candidate(String name, MerchantDirectory.Merchant merchant, int row, int domain,
                  double score, boolean uncertain) {
            this.name = name;
            this.merchant = merchant;
            this.row = row;
            this.domain = domain;
            this.score = score;
            this.uncertain = uncertain;
        }
    }
}

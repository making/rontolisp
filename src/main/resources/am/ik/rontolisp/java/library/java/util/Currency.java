// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;

// The currencies of ISO 4217 a JDK 25 answers getAvailableCurrencies with (233, probed): for
// each the code, the three digits of its number and its default fraction digits ('-' for -1),
// one instance a code. A refused code is refused in a JDK 25's words: its length, then its
// first two characters (not two letters A to Z), then the table. What depends on a locale
// (getInstance(Locale), getSymbol, getDisplayName) is not here.
public final class Currency implements Serializable {

    private static final String CURRENCIES = ""
            + "ADP0200AED7842AFA0042AFN9712ALL0082AMD0512ANG5322AOA9732ARS0322ATS0402AUD0362AWG5332AYM9452"
            + "AZM0312AZN9442BAM9772BBD0522BDT0502BEF0560BGL1002BGN9752BHD0483BIF1080BMD0602BND0962BOB0682"
            + "BOV9842BRL9862BSD0442BTN0642BWP0722BYB1120BYN9332BYR9740BZD0842CAD1242CDF9762CHE9472CHF7562"
            + "CHW9482CLF9904CLP1520CNY1562COP1702COU9702CRC1882CSD8912CUC9312CUP1922CVE1322CYP1962CZK2032"
            + "DEM2762DJF2620DKK2082DOP2142DZD0122EEK2332EGP8182ERN2322ESP7240ETB2302EUR9782FIM2462FJD2422"
            + "FKP2382FRF2502GBP8262GEL9812GHC2882GHS9362GIP2922GMD2702GNF3240GRD3000GTQ3202GWP6242GYD3282"
            + "HKD3442HNL3402HRK1912HTG3322HUF3482IDR3602IEP3722ILS3762INR3562IQD3683IRR3642ISK3520ITL3800"
            + "JMD3882JOD4003JPY3920KES4042KGS4172KHR1162KMF1740KPW4082KRW4100KWD4143KYD1362KZT3982LAK4182"
            + "LBP4222LKR1442LRD4302LSL4262LTL4402LUF4420LVL4282LYD4343MAD5042MDL4982MGA9692MGF4500MKD8072"
            + "MMK1042MNT4962MOP4462MRO4782MRU9292MTL4702MUR4802MVR4622MWK4542MXN4842MXV9792MYR4582MZM5082"
            + "MZN9432NAD5162NGN5662NIO5582NLG5282NOK5782NPR5242NZD5542OMR5123PAB5902PEN6042PGK5982PHP6082"
            + "PKR5862PLN9852PTE6200PYG6000QAR6342ROL6420RON9462RSD9412RUB6432RUR8102RWF6460SAR6822SBD0902"
            + "SCR6902SDD7362SDG9382SEK7522SGD7022SHP6542SIT7052SKK7032SLE9252SLL6942SOS7062SRD9682SRG7402"
            + "SSP7282STD6782STN9302SVC2222SYP7602SZL7482THB7642TJS9722TMM7952TMT9342TND7883TOP7762TPE6260"
            + "TRL7920TRY9492TTD7802TWD9012TZS8342UAH9802UGX8000USD8402USN9972USS9982UYI9400UYU8582UZS8602"
            + "VEB8622VED9262VEF9372VES9282VND7040VUV5480WST8822XAD3962XAF9500XAG961-XAU959-XBA955-XBB956-"
            + "XBC957-XBD958-XCD9512XCG5322XDR960-XFO000-XFU000-XOF9520XPD964-XPF9530XPT962-XSU994-XTS963-"
            + "XUA965-XXX999-YER8862YUM8912ZAR7102ZMK8942ZMW9672ZWD7162ZWG9242ZWL9322ZWN9422ZWR9352";

    private static HashMap<String, Currency> instances;

    private final String currencyCode;

    private final int numericCode;

    private final int defaultFractionDigits;

    private Currency(String currencyCode, int numericCode, int defaultFractionDigits) {
        this.currencyCode = currencyCode;
        this.numericCode = numericCode;
        this.defaultFractionDigits = defaultFractionDigits;
    }

    public static Currency getInstance(String currencyCode) {
        if (currencyCode == null) {
            throw new NullPointerException();
        }
        if (currencyCode.length() != 3) {
            throw new IllegalArgumentException(
                    "The input currency code: \"" + currencyCode + "\" must have a length of 3 characters");
        }
        char first = currencyCode.charAt(0);
        char second = currencyCode.charAt(1);
        if (first < 'A' || first > 'Z' || second < 'A' || second > 'Z') {
            throw new IllegalArgumentException(
                    "The country code: \"" + currencyCode.substring(0, 2) + "\" is not a valid ISO 3166 code");
        }
        synchronized (Currency.class) {
            if (instances == null) {
                instances = new HashMap<>();
            }
            Currency known = instances.get(currencyCode);
            if (known != null) {
                return known;
            }
            for (int at = 0; at < CURRENCIES.length(); at += 7) {
                if (CURRENCIES.startsWith(currencyCode, at)) {
                    Currency made = made(at);
                    instances.put(currencyCode, made);
                    return made;
                }
            }
        }
        throw new IllegalArgumentException(
                "The input currency code: \"" + currencyCode + "\" is not a valid ISO 4217 code");
    }

    private static Currency made(int at) {
        char digits = CURRENCIES.charAt(at + 6);
        return new Currency(CURRENCIES.substring(at, at + 3), Integer.parseInt(CURRENCIES.substring(at + 3, at + 6)),
                digits == '-' ? -1 : digits - '0');
    }

    public static Set<Currency> getAvailableCurrencies() {
        Set<Currency> all = new HashSet<>();
        for (int at = 0; at < CURRENCIES.length(); at += 7) {
            all.add(getInstance(CURRENCIES.substring(at, at + 3)));
        }
        return all;
    }

    public String getCurrencyCode() {
        return currencyCode;
    }

    public int getDefaultFractionDigits() {
        return defaultFractionDigits;
    }

    public int getNumericCode() {
        return numericCode;
    }

    public String getNumericCodeAsString() {
        String digits = Integer.toString(numericCode);
        return "000".substring(digits.length()) + digits;
    }

    public String toString() {
        return currencyCode;
    }
}

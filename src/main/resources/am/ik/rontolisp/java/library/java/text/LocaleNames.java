// Written for rontolisp's experimental Java subset; nothing here is copied or translated
// from a JDK (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The name in English words of a format's locale, as a DecimalFormat's and a
// MessageFormat's toString write it: the language's (an unknown one's code), and the
// region's in parentheses. A class of no fields, so that a format naming it holds nothing
// else of another's.
// Third-party: the names of the languages and regions are Unicode CLDR data
// (Unicode-3.0), as a running JDK 25 answers them, Copyright (c) 1991-2026 Unicode, Inc.
// Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.util.Locale;
import rontolisp.internal.Cold;

@Cold
final class LocaleNames {

    private LocaleNames() {
    }

    static String of(Locale locale) {
        String language = locale.getLanguage();
        String country = locale.getCountry();
        String name = language.equals("en") ? "English" : language;
        String region = country.equals("US") ? "United States"
                : country.equals("GB") ? "United Kingdom" : country.equals("CA") ? "Canada" : null;
        if (rontolisp.internal.Locales.foreign() && (region == null && !country.isEmpty()
                || !locale.getScript().isEmpty() || !locale.getVariant().isEmpty())) {
            throw rontolisp.internal.Locales.refused("the name of a locale", locale);
        }
        return country.isEmpty() ? name : name.isEmpty() ? region : name + " (" + region + ")";
    }
}

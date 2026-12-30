package com.example.armineordermodule;

import java.util.Locale;

/**
 * Offline musteri aramasi icin metin sadelestirme. SQLite Turkce harflerde buyuk/kucuk
 * esitlemesi yapmaz; hem kayit hem aranan metin ayni kalibin icinden gecirilir
 * ("ŞAL IŞIK" = "sal isik").
 */
final class OfflineSearchText {

    private OfflineSearchText() {
    }

    static String fold(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case 'ı': case 'I': case 'İ': out.append('i'); break;
                case 'ş': case 'Ş': out.append('s'); break;
                case 'ğ': case 'Ğ': out.append('g'); break;
                case 'ü': case 'Ü': out.append('u'); break;
                case 'ö': case 'Ö': out.append('o'); break;
                case 'ç': case 'Ç': out.append('c'); break;
                default: out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /**
     * Aranan metni en fazla uc LIKE kalibina ayirir; hepsi eslesmelidir. "yilmaz ist" gibi
     * parcali arama boyle calisir. Kullanilmayan kaliplar "%" kalir.
     */
    static String[] likePatterns(String query) {
        String[] patterns = {"%", "%", "%"};
        String folded = fold(query).trim();
        if (folded.isEmpty()) {
            return patterns;
        }
        String[] words = folded.split("\\s+", 3);
        for (int i = 0; i < words.length; i++) {
            patterns[i] = "%" + words[i].replace("\\", "\\\\")
                    .replace("%", "\\%").replace("_", "\\_") + "%";
        }
        return patterns;
    }
}

package com.bookinsight.catalog.model;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

public final class Isbn {
    private static final Pattern TOKEN = Pattern.compile("(?<![0-9A-Z-])(?:[0-9][ -]?){12}[0-9](?![0-9A-Z-])"
            + "|(?<![0-9A-Z-])(?:[0-9][ -]?){9}[0-9Xx](?![0-9A-Z-])");

    private Isbn() {
    }

    public static String singleEdition(String raw) {
        Set<String> editions = new LinkedHashSet<>();
        var matches = TOKEN.matcher(raw);
        while (matches.find()) {
            String token = matches.group().replaceAll("[ -]", "");
            if (token.length() == 13 && isValid(token)) {
                editions.add(token);
            } else if (token.length() == 10 && validIsbn10(token)) {
                String base = "978" + token.substring(0, 9);
                editions.add(base + checkDigit(base));
            }
        }
        return editions.size() == 1 ? editions.iterator().next() : null;
    }

    public static boolean isValid(String value) {
        return value != null && value.matches("97[89][0-9]{10}")
                && checkDigit(value.substring(0, 12)) == value.charAt(12) - '0';
    }

    private static boolean validIsbn10(String value) {
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (value.charAt(i) - '0') * (10 - i);
        }
        char check = Character.toUpperCase(value.charAt(9));
        return (sum + (check == 'X' ? 10 : check - '0')) % 11 == 0;
    }

    private static int checkDigit(String base) {
        int sum = 0;
        for (int i = 0; i < base.length(); i++) {
            sum += (base.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return (10 - sum % 10) % 10;
    }
}

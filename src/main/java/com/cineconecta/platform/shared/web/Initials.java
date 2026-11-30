package com.cineconecta.platform.shared.web;

import java.util.Locale;

/**
 * Iniciales de un nombre para el avatar de la barra de navegación (se usa desde las plantillas:
 * {@code T(com.cineconecta.platform.shared.web.Initials).of(nombre)}).
 *
 * <p>Con dos o más palabras usa la primera letra de la primera y de la última ("Ana María Pérez" → "AP");
 * con una sola, su primera letra ("Ana" → "A"). Sin nombre devuelve "?".</p>
 */
public final class Initials {

    private Initials() {
    }

    public static String of(String name) {
        if (name == null || name.isBlank()) {
            return "?";
        }
        String[] words = name.trim().split("\\s+");
        String first = firstLetter(words[0]);
        if (words.length == 1) {
            return first;
        }
        return first + firstLetter(words[words.length - 1]);
    }

    private static String firstLetter(String word) {
        int codePoint = word.codePointAt(0);
        return new String(Character.toChars(codePoint)).toUpperCase(Locale.ROOT);
    }
}

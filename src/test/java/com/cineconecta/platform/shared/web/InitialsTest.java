package com.cineconecta.platform.shared.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InitialsTest {

    @Test
    void usesFirstAndLastWord() {
        assertEquals("AP", Initials.of("Ana María Pérez"));
        assertEquals("JW", Initials.of("  jhostin   wiesner "));
    }

    @Test
    void singleWordGivesOneLetter() {
        assertEquals("A", Initials.of("Ana"));
        assertEquals("Á", Initials.of("álvaro"));
    }

    @Test
    void missingNameGivesPlaceholder() {
        assertEquals("?", Initials.of(null));
        assertEquals("?", Initials.of("   "));
    }
}

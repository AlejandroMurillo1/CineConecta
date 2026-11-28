package com.cineconecta.platform.catalog;

public enum ContentStatus {
    DRAFT("Borrador"), PUBLISHED("Publicado"), RETIRED("Retirado");

    private final String label;

    ContentStatus(String label) {
        this.label = label;
    }

    /** Nombre para mostrar en pantalla (el nombre del enum es técnico y está en inglés). */
    public String label() {
        return label;
    }
}
